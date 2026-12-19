package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.hostbridge.HostKitAttachResult
import com.hereliesaz.geministrator.providers.cli.KitFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Runs one read-only git command in [dir] with no prompt and no lock; null when git is missing, hangs or fails to start. Output is cut at [maxChars]. */
internal fun runGit(dir: File, args: List<String>, maxChars: Int = 20_000): Pair<Int, String>? = try {
    val builder = ProcessBuilder(listOf("git") + args).directory(dir).redirectErrorStream(true)
    builder.environment()["GIT_OPTIONAL_LOCKS"] = "0"
    builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
    val process = builder.start()
    val out = String(process.inputStream.readNBytes(maxChars), Charsets.UTF_8)
    if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); null } else process.exitValue() to out
} catch (_: Exception) {
    null
}

/**
 * The opt-in, per-use attach of a role kit into the person's own checkout (docs/Host-Plugins.md, "Two-way tie-in"). It uses
 * [RoleKitWorktree]'s safety rules with `createOnly`: it only creates files that are not there, never overwrites one and never adds a
 * block to a file the project already has. The files it makes are kept out of commits (a delimited block in the checkout's own
 * `info/exclude`), recorded in [manifest], and taken out again by [detach] (the session left, was removed or went quiet) or, after a
 * crash, by [sweepLeftovers] at the next start. A file the person edited since is left as it is and said so.
 */
internal class HostKitAttachments(private val manifest: File) {
    @Serializable
    private data class Record(val sessionId: String, val excludeFile: String, val files: Map<String, String>, val dirs: List<String>)

    private val live = HashMap<String, Record>()
    private val json = Json { ignoreUnknownKeys = true }

    /** The folder as a canonical directory that is the top of a git checkout, or an [IllegalArgumentException] in plain words. */
    fun checkout(path: String): File {
        val dir = runCatching { File(path).canonicalFile }.getOrNull()
        require(dir != null && dir.isDirectory) { "That folder does not exist on this computer" }
        val top = runGit(dir, listOf("rev-parse", "--show-toplevel"))
        require(top != null && top.first == 0) { "That folder is not a git checkout (or git is not installed)" }
        val topDir = runCatching { File(top.second.trim()).canonicalFile }.getOrNull()
        require(topDir == dir) { "That must be the top folder of the checkout, not a folder inside it" }
        return dir
    }

    fun preview(path: String, files: List<KitFile>): List<String> {
        val dir = try { checkout(path) } catch (e: IllegalArgumentException) { return listOf(e.message ?: "That folder cannot be used") }
        return RoleKitWorktree.preview(dir, files, createOnly = true)
    }

    fun attach(sessionId: String, path: String, slug: String, files: List<KitFile>): HostKitAttachResult {
        val dir = checkout(path)
        check(sessionId !in live) { "A kit is already attached for this session" }
        val exclude = excludeFile(dir)
        val kit = RoleKitWorktree.install(dir, slug, files, createOnly = true)
        if (kit.written.isEmpty()) return HostKitAttachResult(emptyList(), kit.skipped)
        return try {
            val marker = marker(sessionId)
            exclude.parentFile?.mkdirs()
            val before = if (exclude.exists()) exclude.readText() else ""
            val block = buildString {
                append("# aive-host-kit begin $marker\n")
                kit.written.forEach { append('/').append(it).append('\n') }
                append("# aive-host-kit end $marker\n")
            }
            exclude.writeText(before + (if (before.isEmpty() || before.endsWith("\n")) "" else "\n") + block)
            val record = Record(
                sessionId, exclude.path,
                kit.createdPaths.associateWith { sha256(File(it)) },
                kit.createdDirectoryPaths,
            )
            live[sessionId] = record
            save()
            HostKitAttachResult(kit.written, kit.skipped)
        } catch (e: Exception) {
            // Kept out of commits or not at all: if the exclusion could not be written, the files go again.
            kit.remove()
            throw IllegalStateException("The kit could not be kept out of commits, so nothing was written", e)
        }
    }

    /** Takes the kit out. Returns plain words, or null when none was attached. */
    fun detach(sessionId: String): String? {
        val record = live.remove(sessionId) ?: return null
        val said = undo(record)
        save()
        return said
    }

    /** At start: removes what an earlier run of the app left behind. Returns how many sessions' kits were taken out. */
    fun sweepLeftovers(): Int {
        val records = runCatching { json.decodeFromString(ListSerializer(Record.serializer()), manifest.takeIf { it.isFile }?.readText().orEmpty().ifBlank { "[]" }) }.getOrDefault(emptyList())
        records.forEach { undo(it) }
        live.clear()
        save()
        return records.size
    }

    private fun undo(record: Record): String {
        val kept = mutableListOf<String>()
        record.files.forEach { (path, hash) ->
            val f = File(path)
            if (!f.exists()) return@forEach
            if (sha256(f) == hash) f.delete() else kept += f.name
        }
        record.dirs.sortedByDescending { it.length }.forEach { d -> runCatching { File(d).takeIf { it.isDirectory && it.list()?.isEmpty() == true }?.delete() } }
        runCatching {
            val ex = File(record.excludeFile)
            if (ex.isFile) {
                val begin = "# aive-host-kit begin ${marker(record.sessionId)}"
                val end = "# aive-host-kit end ${marker(record.sessionId)}"
                val lines = ex.readLines()
                val from = lines.indexOf(begin)
                val to = lines.indexOf(end)
                if (from >= 0 && to > from) ex.writeText((lines.take(from) + lines.drop(to + 1)).joinToString("\n").let { if (it.isEmpty()) it else it + "\n" })
            }
        }
        return if (kept.isEmpty()) "The role kit was taken out of your checkout." else "The role kit was taken out, except ${kept.joinToString(", ")}, which you changed and were left as they are."
    }

    private fun excludeFile(dir: File): File {
        val out = runGit(dir, listOf("rev-parse", "--git-path", "info/exclude"))
        require(out != null && out.first == 0 && out.second.isNotBlank()) { "git would not say where this checkout keeps its local exclusions, so nothing was written" }
        val f = File(out.second.trim())
        return if (f.isAbsolute) f else File(dir, f.path)
    }

    private fun save() {
        runCatching {
            manifest.parentFile?.mkdirs()
            manifest.writeText(json.encodeToString(ListSerializer(Record.serializer()), live.values.toList()))
        }
    }

    private fun marker(sessionId: String) = sessionId.filter { it.isLetterOrDigit() || it in "._-" }.take(64)

    private fun sha256(f: File): String =
        runCatching { MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') } }.getOrDefault("")
}

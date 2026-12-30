package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.PluginFile
import com.hereliesaz.geministrator.providers.cli.PluginTree
import com.hereliesaz.geministrator.providers.cli.isKitText
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A throwaway git repository to look at one commit in. Nothing is checked out: the objects are fetched with hooks, filters, symbolic links and
 * submodules out of reach and every protocol but the one asked for refused, and are read by `git cat-file blob` (no filter is applied).
 */
interface PluginRepository {
    /** Fetches [commit] of [url] and returns `git ls-tree -r -z --long` of it. The text of what went wrong is thrown. */
    suspend fun listing(url: String, commit: String): String

    /** The bytes of each blob in [ids] that could be read, by its id. */
    suspend fun blobs(ids: List<String>): Map<String, ByteArray>

    /** Deletes it. */
    fun close()

    companion object {
        /** What git is told on every call, after `git`; [noHooks] is an empty folder. */
        fun options(noHooks: String, schemes: Set<String>): List<String> =
            listOf("-c", "core.hooksPath=$noHooks", "-c", "core.fsmonitor=false", "-c", "core.symlinks=false", "-c", "protocol.allow=never") +
                schemes.flatMap { listOf("-c", "protocol.$it.allow=always") }

        fun fetch(url: String, commit: String): List<String> =
            listOf("fetch", "-q", "--depth", "1", "--no-tags", "--no-recurse-submodules", "--no-write-fetch-head", url, commit)

        val ENVIRONMENT: Map<String, String> = mapOf("GIT_TERMINAL_PROMPT" to "0", "GIT_CONFIG_NOSYSTEM" to "1")
    }
}

/**
 * Fetches one commit of a git repository read-only, to look inside a plugin (docs/Local-CLI-Agents.md, "Role kits"). The commit must be
 * named by its full 40-character id (pinned: a branch name is refused), the address must be https with no user name or password, and
 * only plain files of at most 1 MB, 300 of them and 8 MB together, are read, out of a [PluginRepository]. A link, a repository inside it and a
 * name that could lead out of a folder are left out, with the reason. Nothing in it is run.
 */
class PluginFetch(private val schemes: Set<String> = setOf("https"), private val repositories: (schemes: Set<String>) -> PluginRepository) {
    suspend fun fetch(url: String, commit: String, folder: String): PluginTree = read(url, commit, folder, null)

    /** Reads only the files at [paths] of [commit], such as a marketplace's list. */
    suspend fun fetchOnly(url: String, commit: String, paths: Set<String>): PluginTree = read(url, commit, "", paths)

    private class Entry(val path: String, val mode: String, val id: String, val size: Long)

    private suspend fun read(url: String, commit: String, folder: String, only: Set<String>?): PluginTree {
        val uri = runCatching { URI(url.trim()) }.getOrNull()
        require(uri != null && uri.scheme?.lowercase() in schemes) { "The address must start with ${schemes.joinToString(" or ") { "$it://" }}." }
        require(uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null) { "The address may not hold a user name, password or query." }
        require(uri.scheme.lowercase() == "file" || !uri.host.isNullOrBlank()) { "The address has no host." }
        require(Regex("[0-9a-f]{40}").matches(commit.trim())) { "Pin it to a full 40-character commit id; a branch or tag name is not accepted." }
        val prefix = folder.trim().trim('/')
        require(prefix.isEmpty() || prefix.split('/').all { it.isNotEmpty() && it != "." && it != ".." && Regex("[A-Za-z0-9._-]+").matches(it) }) { "The folder is not a plain path inside the repository." }
        val sha = commit.trim()
        return withContext(Dispatchers.IO) {
            val repository = repositories(schemes)
            try {
                val chosen = linkedMapOf<String, Entry>()
                val leftOut = linkedMapOf<String, String>()
                var bytes = 0L
                var tooLarge = false
                // A plugin's own parts come first, so other files never crowd them out.
                for (entry in entries(repository.listing(url.trim(), sha), prefix).filter { only == null || it.path in only }.sortedByDescending { isKitText(it.path) }) {
                    val why = refusal(entry)
                    when {
                        why != null -> leftOut[entry.path] = why
                        chosen.size >= MAX_FILES || bytes + entry.size > MAX_TOTAL -> {
                            tooLarge = true
                            leftOut[entry.path] = "the plugin has more than $MAX_FILES files or ${MAX_TOTAL / MEGABYTE} MB"
                        }
                        else -> { chosen[entry.path] = entry; bytes += entry.size }
                    }
                }
                val blobs = repository.blobs(chosen.values.map { it.id }.distinct())
                chosen.values.filter { it.id !in blobs }.forEach { leftOut[it.path] = "git could not read it" }
                PluginTree(
                    files = chosen.filterValues { it.id in blobs }.mapValues { (_, entry) -> PluginFile(blobs.getValue(entry.id), executable = entry.mode == "100755") },
                    leftOut = leftOut, tooLarge = tooLarge,
                )
            } finally {
                runCatching { repository.close() }
            }
        }
    }

    /** What `git ls-tree -r -z --long` printed, for the files under [prefix], each by its path from there. */
    private fun entries(listing: String, prefix: String): List<Entry> = listing.split('\u0000').filter { it.isNotBlank() }.mapNotNull { line ->
        val meta = line.substringBefore('\t').trim().split(Regex("\\s+"))
        val path = line.substringAfter('\t')
        if (meta.size < 4 || (prefix.isNotEmpty() && !path.startsWith("$prefix/"))) null
        else Entry(if (prefix.isEmpty()) path else path.removePrefix("$prefix/"), meta[0], meta[2], meta[3].toLongOrNull() ?: Long.MAX_VALUE)
    }

    /** Why a file is not read, or null. Its name must mean the same place on every system the app writes to. */
    private fun refusal(entry: Entry): String? = when {
        entry.mode == "120000" -> "it is a link, which can lead out of the plugin"
        entry.mode != "100644" && entry.mode != "100755" -> "it is another repository, or no plain file"
        ".." in entry.path || entry.path.split('/').any { part ->
            part.isBlank() || part == "." || part.endsWith('.') || part.endsWith(' ') || part.equals(".git", ignoreCase = true) || deviceName.matches(part) ||
                part.any { it.isISOControl() || it in "\\:*?\"<>|" }
        } -> "its name could lead somewhere else"
        entry.size > MAX_BLOB -> "it is larger than ${MAX_BLOB / MEGABYTE} MB"
        else -> null
    }

    private companion object {
        const val MEGABYTE = 1024 * 1024L
        const val MAX_BLOB = MEGABYTE
        const val MAX_TOTAL = 8 * MEGABYTE
        const val MAX_FILES = 300

        /** Names Windows gives to devices, whatever follows the dot. */
        val deviceName = Regex("""(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\..*)?""")
    }
}

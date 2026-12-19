package com.hereliesaz.geministrator.memoryserver

import java.io.File
import java.security.MessageDigest

/**
 * Settings of `aive-memory`: a plain `key=value` file at `<home>/aive-memory.properties` (no secrets, nothing but switches and
 * limits) and environment variables, which win. [home] defaults to `~/.aive/memory` (or `AIVE_MEMORY_HOME`).
 *
 * Switches (docs/Memory-Plugin.md): `enabled`, `auto.recall`, `auto.save`, `app.bank`, `host.<name>`, `bank.<file stem>`.
 * Unknown keys are ignored when read and refused when written.
 */
class MemoryConfig(
    val home: File,
    private val file: Map<String, String>,
    private val env: Map<String, String>,
) {
    companion object {
        const val ON = "on"
        const val OFF = "off"
        val HOSTS = setOf("claude", "codex", "gemini", "antigravity", "other")
        private val knownKeys = setOf("enabled", "auto.recall", "auto.save", "app.bank", "hook.timeout.ms", "hook.max.context.chars", "hook.max.memories", "hook.save.max.chars")

        fun defaultHome(env: Map<String, String> = System.getenv()): File =
            env["AIVE_MEMORY_HOME"]?.takeIf(String::isNotBlank)?.let(::File) ?: File(System.getProperty("user.home"), ".aive/memory")

        fun load(env: Map<String, String> = System.getenv(), home: File = defaultHome(env)): MemoryConfig =
            MemoryConfig(home, parse(runCatching { File(home, "aive-memory.properties").readText() }.getOrDefault("")), env)

        private fun fileStamp(home: File): Pair<Long, Long> = File(home, "aive-memory.properties").let { it.lastModified() to it.length() }

        fun parse(text: String): Map<String, String> = text.lineSequence().map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

        /** True for a key this file may hold. */
        fun writable(key: String): Boolean = key in knownKeys || key.startsWith("host.") || key.startsWith("bank.")

        /** Creates [dir] readable by its owner only (0700) and tightens it when it already exists. Where there is no POSIX permission set (Windows) the user-profile ACL applies. */
        fun privateDir(dir: File) {
            runCatching { java.nio.file.Files.createDirectories(dir.toPath(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))) }
                .onFailure { dir.mkdirs() }
            tighten(dir)
        }

        /** Writes [text] to [file], which is created 0600 before any content goes in; an existing file is tightened first. */
        fun privateWrite(file: File, text: String) {
            // Written whole to an owner-only temporary file beside it, then moved over it in one step: a reader sees the old file or the new one, never half.
            val tmp = File(file.parentFile, file.name + ".tmp-" + ProcessHandle.current().pid() + "-" + System.nanoTime())
            runCatching { java.nio.file.Files.createFile(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))) }
            tmp.writeText(text)
            tighten(tmp)
            try { java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            catch (e: java.io.IOException) { tmp.delete(); throw e }
        }

        /** Appends [text] to [file], created 0600 first; an existing file is tightened. */
        fun privateAppend(file: File, text: String) {
            if (!file.exists()) runCatching { java.nio.file.Files.createFile(file.toPath(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))) }
            tighten(file)
            java.nio.file.Files.write(file.toPath(), text.toByteArray(Charsets.UTF_8), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
        }

        /** Owner-only access for [f] (0700 for a directory, 0600 for a file); a no-op where POSIX permissions do not exist. */
        fun tighten(f: File) {
            runCatching { java.nio.file.Files.setPosixFilePermissions(f.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString(if (f.isDirectory) "rwx------" else "rw-------")) }
        }

        /** A bank file stem (`w-<hash>-<readable>`, from `memoryBankFileStem`): letters, digits and hyphens only, so it can never name another path. */
        fun validBankId(id: String) = Regex("[a-z0-9][a-z0-9-]{0,80}").matches(id)
        /** A host session id: what a host gives as `session_id` (a UUID or a short token). Anything else is refused, not repaired. */
        fun validSessionId(id: String) = Regex("[A-Za-z0-9_-]{1,64}").matches(id)
    }

    private val stamp: Pair<Long, Long> = fileStamp(home)

    /** This config, or a fresh read of the file when another process (`aive-memory switch`) has changed it since. */
    fun refreshed(): MemoryConfig =
        if (fileStamp(home) == stamp) this else MemoryConfig(home, parse(runCatching { File(home, "aive-memory.properties").readText() }.getOrDefault("")), env)

    val banksDir: File get() = File(home, "banks")

    private fun envKey(prefix: String, name: String) = prefix + name.uppercase().replace('-', '_').replace('.', '_')

    private fun switch(key: String, envName: String?, default: Boolean): Boolean {
        val raw = (envName?.let { env[it] } ?: file[key])?.trim()?.lowercase()
        return when (raw) {
            ON, "1", "true", "yes" -> true
            OFF, "0", "false", "no" -> false
            else -> default
        }
    }

    /** The master switch. Off stops every tool that writes and every hook. */
    val enabled: Boolean get() = switch("enabled", "AIVE_MEMORY", true)
    val autoRecall: Boolean get() = switch("auto.recall", "AIVE_MEMORY_AUTO_RECALL", true)
    val autoSave: Boolean get() = switch("auto.save", "AIVE_MEMORY_AUTO_SAVE", true)

    /** The Aive app's own memory as a second bank (reads; writes become proposals). Off unless the keeper switches it on. */
    val appBank: Boolean get() = switch("app.bank", "AIVE_MEMORY_APP_BANK", false)

    fun hostOn(host: String): Boolean = switch("host.$host", envKey("AIVE_MEMORY_HOST_", host), true)
    fun bankOn(bank: String): Boolean = switch("bank.$bank", envKey("AIVE_MEMORY_BANK_", bank), true)

    private fun int(key: String, envName: String, default: Int, range: IntRange): Int =
        (env[envName] ?: file[key])?.trim()?.toIntOrNull()?.coerceIn(range) ?: default

    /** A hook gives up and prints nothing after this long (fail open). */
    val hookTimeoutMs: Int get() = int("hook.timeout.ms", "AIVE_MEMORY_HOOK_TIMEOUT_MS", 1_800, 200..1_900)
    val hookMaxContextChars: Int get() = int("hook.max.context.chars", "AIVE_MEMORY_HOOK_MAX_CHARS", 3_000, 200..8_000)
    val hookMaxMemories: Int get() = int("hook.max.memories", "AIVE_MEMORY_HOOK_MAX_MEMORIES", 6, 1..12)
    val hookSaveMaxChars: Int get() = int("hook.save.max.chars", "AIVE_MEMORY_HOOK_SAVE_MAX_CHARS", 1_200, 200..4_000)

    /** Writes [key]=[value] into the file, keeping the other lines. Throws for a key or value this file may not hold. */
    fun set(key: String, value: String): MemoryConfig {
        require(writable(key)) { "Not a setting: $key" }
        require(value.length <= 60 && value.all { it.isLetterOrDigit() || it in "-_." }) { "A setting holds a short plain value" }
        // Merged into what the file holds now, not what this process read at its start: two `switch` commands never undo each other.
        val updated = parse(runCatching { File(home, "aive-memory.properties").readText() }.getOrDefault("")) + (key to value)
        privateDir(home)
        val target = File(home, "aive-memory.properties")
        val body = buildString {
            append("# aive-memory settings. Switches and limits only; nothing secret goes here.\n")
            updated.toSortedMap().forEach { (k, v) -> append(k).append('=').append(v).append('\n') }
        }
        privateWrite(target, body)
        return MemoryConfig(home, updated, env)
    }

    /** What the switches are right now, for `status` and `doctor`. */
    fun describe(): List<String> = listOf(
        "enabled=$enabled", "auto.recall=$autoRecall", "auto.save=$autoSave", "app.bank=$appBank",
        "hosts=" + HOSTS.sorted().joinToString(",") { "$it:${if (hostOn(it)) ON else OFF}" },
        "hook.timeout.ms=$hookTimeoutMs", "hook.max.context.chars=$hookMaxContextChars", "hook.max.memories=$hookMaxMemories",
    )
}

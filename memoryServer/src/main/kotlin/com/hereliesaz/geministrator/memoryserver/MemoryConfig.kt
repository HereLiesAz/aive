package com.hereliesaz.geministrator.memoryserver

import java.io.File
import java.security.MessageDigest

/**
 * Settings of `aive-memory`: a plain `key=value` file at `<home>/config.properties` (no secrets, nothing but switches and
 * limits) and environment variables, which win. [home] defaults to `~/.aive-memory` (or `AIVE_MEMORY_HOME`).
 *
 * Switches (docs/Memory-Plugin.md): `enabled`, `auto.recall`, `auto.save`, `app.bank`, `host.<name>`, `bank.<id>`.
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
        private val knownKeys = setOf("enabled", "auto.recall", "auto.save", "app.bank", "selected.bank", "hook.timeout.ms", "hook.max.context.chars", "hook.max.memories", "hook.save.max.chars")

        fun defaultHome(env: Map<String, String> = System.getenv()): File =
            env["AIVE_MEMORY_HOME"]?.takeIf(String::isNotBlank)?.let(::File) ?: File(System.getProperty("user.home"), ".aive-memory")

        fun load(env: Map<String, String> = System.getenv(), home: File = defaultHome(env)): MemoryConfig =
            MemoryConfig(home, parse(runCatching { File(home, "config.properties").readText() }.getOrDefault("")), env)

        private fun fileStamp(home: File): Pair<Long, Long> = File(home, "config.properties").let { it.lastModified() to it.length() }

        fun parse(text: String): Map<String, String> = text.lineSequence().map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

        /** True for a key this file may hold. */
        fun writable(key: String): Boolean = key in knownKeys || key.startsWith("host.") || key.startsWith("bank.")

        /** The bank of a working directory: the first 12 hex digits of the SHA-256 of its canonical path. */
        fun projectBankId(cwd: String): String {
            val canon = runCatching { File(cwd).canonicalPath }.getOrDefault(cwd)
            val digest = MessageDigest.getInstance("SHA-256").digest(canon.toByteArray(Charsets.UTF_8))
            return "p-" + digest.take(6).joinToString("") { "%02x".format(it) }
        }

        const val GLOBAL_BANK = "global"
        fun validBankId(id: String) = Regex("[a-z0-9][a-z0-9-]{0,40}").matches(id)
    }

    private val stamp: Pair<Long, Long> = fileStamp(home)

    /** This config, or a fresh read of the file when another process (`aive-memory switch`) has changed it since. */
    fun refreshed(): MemoryConfig =
        if (fileStamp(home) == stamp) this else MemoryConfig(home, parse(runCatching { File(home, "config.properties").readText() }.getOrDefault("")), env)

    val banksDir: File get() = File(home, "banks")
    val stateDir: File get() = File(home, "hook-state")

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

    /** The bank writes go to when the caller names none: the keeper's selection, else the working directory's own bank. */
    fun selectedBank(): String? = file["selected.bank"]?.takeIf { it != "project" && validBankId(it) }

    /** Writes [key]=[value] into the file, keeping the other lines. Throws for a key or value this file may not hold. */
    fun set(key: String, value: String): MemoryConfig {
        require(writable(key)) { "Not a setting: $key" }
        require(value.length <= 60 && value.all { it.isLetterOrDigit() || it in "-_." }) { "A setting holds a short plain value" }
        val updated = file + (key to value)
        home.mkdirs()
        val target = File(home, "config.properties")
        val body = buildString {
            append("# aive-memory settings. Switches and limits only; nothing secret goes here.\n")
            updated.toSortedMap().forEach { (k, v) -> append(k).append('=').append(v).append('\n') }
        }
        target.writeText(body)
        runCatching { target.setReadable(false, false); target.setReadable(true, true); target.setWritable(false, false); target.setWritable(true, true) }
        return MemoryConfig(home, updated, env)
    }

    /** What the switches are right now, for `status` and `doctor`. */
    fun describe(): List<String> = listOf(
        "enabled=$enabled", "auto.recall=$autoRecall", "auto.save=$autoSave", "app.bank=$appBank",
        "hosts=" + HOSTS.sorted().joinToString(",") { "$it:${if (hostOn(it)) ON else OFF}" },
        "hook.timeout.ms=$hookTimeoutMs", "hook.max.context.chars=$hookMaxContextChars", "hook.max.memories=$hookMaxMemories",
    )
}

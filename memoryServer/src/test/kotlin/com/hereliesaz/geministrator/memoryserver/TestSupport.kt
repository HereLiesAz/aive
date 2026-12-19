package com.hereliesaz.geministrator.memoryserver

import java.io.File
import java.nio.file.Files

/** A temp home with a service over real SQLite banks; the caller deletes it. */
class Rig(env: Map<String, String> = emptyMap(), file: Map<String, String> = emptyMap(), val clock: () -> Long = { 1_700_000_000_000L }) {
    val home: File = Files.createTempDirectory("aive-memory-test").toFile()
    val config = MemoryConfig(home, file, env)
    val service = MemoryService(config, now = clock)
    val cwd: String = File(home, "project").also { it.mkdirs() }.path
    val projectBank = MemoryConfig.projectBankId(cwd)
    fun close() { home.deleteRecursively() }
}

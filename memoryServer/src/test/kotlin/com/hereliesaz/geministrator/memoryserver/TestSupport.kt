package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.memory.InMemoryMemoryBankRegistry
import com.hereliesaz.geministrator.memory.MemoryLineage
import java.io.File
import java.nio.file.Files

/** A temp home with a service over real SQLite banks, an in-memory registry and lineage; the caller deletes it. */
class Rig(env: Map<String, String> = emptyMap(), file: Map<String, String> = emptyMap(), val clock: () -> Long = System::currentTimeMillis) {
    val home: File = Files.createTempDirectory("aive-memory-test").toFile()
    val config = MemoryConfig(home, file, env)
    val registry = InMemoryMemoryBankRegistry()
    val lineage = MemoryLineage()
    val service: MemoryService = MemoryService(config, LocalBanks({ service.config }, clock, registry, lineage), now = clock)
    val cwd: String = File(home, "project").also { it.mkdirs() }.path

    /** A working copy whose `origin` is [url]; the address may carry credentials, which must never be kept. */
    fun repo(name: String, url: String): String = File(home, name).also { File(it, ".git").mkdirs(); File(it, ".git/config").writeText("[core]\n\tbare = false\n[remote \"origin\"]\n\turl = $url\n") }.path

    fun run(session: String, project: String? = null, repository: String? = null) = Chain(service.banks.workflowOfSession(session), project, repository)
    fun stem(workflow: String) = service.banks.stemOf(workflow)
    fun close() { home.deleteRecursively() }
}

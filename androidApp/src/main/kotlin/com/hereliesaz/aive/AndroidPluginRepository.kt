package com.hereliesaz.aive

import com.hereliesaz.geministrator.PluginRepository
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import com.hereliesaz.geministrator.providers.cli.PosixShell
import java.io.File

/**
 * [PluginRepository] with the hidden Linux runtime's own git, in a folder of its home. The app reads what git wrote there as files, because a
 * script's printed output is kept only in part. Every value reaches a script as one quoted word.
 */
internal class AndroidPluginRepository(private val runtime: AndroidCliRuntime, private val schemes: Set<String>) : PluginRepository {
    private val name = ".aive-plugin-" + runtime.newNonce()
    private val folder = File(runtime.kitHome, name)
    private val guest = "${CliRunScript.RUNTIME_HOME}/$name"

    private fun words(values: List<String>) = values.joinToString(" ") { PosixShell.quote(it) }

    private val begin = PluginRepository.ENVIRONMENT.entries.joinToString("") { (key, value) -> "export $key=${PosixShell.quote(value)}\n" } +
        "mkdir -p ${words(listOf("$guest/nohooks", "$guest/repo", "$guest/blobs"))} && cd ${PosixShell.quote("$guest/repo")} || exit 3\n" +
        "G=(git ${words(PluginRepository.options("$guest/nohooks", schemes))})\n"

    override suspend fun listing(url: String, commit: String): String {
        check(runtime.isPrepared()) { "The Linux runtime is not installed yet. Install an agent first." }
        val done = runtime.runScript(
            begin + "\"\${G[@]}\" init -q || exit 3\n" +
                "\"\${G[@]}\" ${words(PluginRepository.fetch(url, commit))} || exit 4\n" +
                "\"\${G[@]}\" ls-tree -r -z --long ${PosixShell.quote(commit)} > ../list || exit 5\n",
            TIMEOUT_MILLIS,
        )
        check(done.exitCode == 0) { "Could not fetch that commit ${done.diagnosis()}" }
        return File(folder, "list").readText()
    }

    override suspend fun blobs(ids: List<String>): Map<String, ByteArray> {
        if (ids.isEmpty()) return emptyMap()
        val done = runtime.runScript(begin + "for id in ${words(ids)}; do \"\${G[@]}\" cat-file blob \"\$id\" > \"../blobs/\$id\" || rm -f \"../blobs/\$id\"; done\nexit 0\n", TIMEOUT_MILLIS)
        check(done.exitCode == 0) { "Could not read that commit ${done.diagnosis()}" }
        return ids.mapNotNull { id -> File(folder, "blobs/$id").takeIf { it.isFile }?.let { id to it.readBytes() } }.toMap()
    }

    override fun close() { folder.deleteRecursively() }

    private companion object { const val TIMEOUT_MILLIS = 5 * 60_000L }
}

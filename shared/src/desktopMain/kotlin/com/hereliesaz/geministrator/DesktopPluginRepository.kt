package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.net.ChildProcessEnvironment
import java.io.File
import java.nio.file.Files

/** [PluginRepository] with this computer's own git, in a temporary folder. */
class DesktopPluginRepository(private val schemes: Set<String>) : PluginRepository {
    private val work = Files.createTempDirectory("aive-plugin-").toFile()
    private val noHooks = File(work, "nohooks").apply { mkdirs() }
    private val repo = File(work, "repo").apply { mkdirs() }

    private suspend fun git(args: List<String>) = runBoundedProcess(
        command = listOf("git") + PluginRepository.options(noHooks.absolutePath, schemes) + args,
        directory = repo, environment = ChildProcessEnvironment.allowed(System.getenv()) + PluginRepository.ENVIRONMENT, timeoutMillis = 120_000, maxChars = 2_000_000,
    )

    override suspend fun listing(url: String, commit: String): String {
        check(git(listOf("init", "-q")).exitCode == 0) { "Could not make a scratch repository." }
        val fetched = git(PluginRepository.fetch(url, commit))
        check(fetched.exitCode == 0) { "Could not fetch that commit: ${fetched.stderr.text.trim().take(300)}" }
        val listing = git(listOf("ls-tree", "-r", "-z", "--long", commit))
        check(listing.exitCode == 0) { "Could not list that commit." }
        return listing.stdout.text
    }

    override suspend fun texts(ids: List<String>): Map<String, String> = buildMap {
        for (id in ids) {
            val blob = git(listOf("cat-file", "blob", id))
            if (blob.exitCode == 0 && !blob.stdout.truncated) put(id, blob.stdout.text)
        }
    }

    override fun close() { work.deleteRecursively() }
}

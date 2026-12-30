package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.net.ChildProcessEnvironment
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** [PluginRepository] with this computer's own git, in a temporary folder. */
class DesktopPluginRepository(private val schemes: Set<String>) : PluginRepository {
    private val work = Files.createTempDirectory("aive-plugin-").toFile()
    private val noHooks = File(work, "nohooks").apply { mkdirs() }
    private val repo = File(work, "repo").apply { mkdirs() }

    private val environment = ChildProcessEnvironment.allowed(System.getenv()) + PluginRepository.ENVIRONMENT

    private fun command(args: List<String>) = listOf("git") + PluginRepository.options(noHooks.absolutePath, schemes) + args

    private suspend fun git(args: List<String>) =
        runBoundedProcess(command(args), directory = repo, environment = environment, timeoutMillis = TIMEOUT_MILLIS, maxChars = 2_000_000)

    override suspend fun listing(url: String, commit: String): String {
        check(git(listOf("init", "-q")).exitCode == 0) { "Could not make a scratch repository." }
        val fetched = git(PluginRepository.fetch(url, commit))
        check(fetched.exitCode == 0) { "Could not fetch that commit: ${fetched.stderr.text.trim().take(300)}" }
        val listing = git(listOf("ls-tree", "-r", "-z", "--long", commit))
        check(listing.exitCode == 0) { "Could not list that commit." }
        check(!listing.stdout.truncated) { "That commit holds too many files to look through." }
        return listing.stdout.text
    }

    override suspend fun blobs(ids: List<String>): Map<String, ByteArray> = runInterruptible(Dispatchers.IO) {
        buildMap { for (id in ids) blob(id)?.let { put(id, it) } }
    }

    /** One blob as git writes it to a file: read as text, a file that is not text would not survive. */
    private fun blob(id: String): ByteArray? {
        val out = File(work, "blob")
        val builder = ProcessBuilder(command(listOf("cat-file", "blob", id))).directory(repo).redirectOutput(out).redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment().apply { clear(); putAll(environment) }
        val process = builder.start()
        try {
            process.outputStream.close()
            return if (process.waitFor(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS) && process.exitValue() == 0) out.readBytes() else null
        } finally {
            process.destroyForcibly()
        }
    }

    override fun close() { work.deleteRecursively() }

    private companion object { const val TIMEOUT_MILLIS = 120_000L }
}

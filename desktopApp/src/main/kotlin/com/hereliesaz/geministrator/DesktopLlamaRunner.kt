package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.OnDeviceResourceProbe
import com.hereliesaz.geministrator.providers.gguf.LlamaServer
import com.hereliesaz.geministrator.providers.gguf.LlamaServerRunner
import com.hereliesaz.geministrator.providers.gguf.LocalGguf
import com.hereliesaz.geministrator.providers.gguf.RunnableGguf
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs a GGUF model from the Store with llama.cpp (docs/Local-GGUF.md): this computer's own `llama-server`, found on PATH or where Homebrew and the
 * like put it, or else the pinned build [installer] fetches. Where that has none, the app says how to install one. Every server ends with the app.
 */
internal class DesktopLlamaRunner(
    modelRoot: File,
    scope: CoroutineScope,
    private val resources: OnDeviceResourceProbe,
    private val installer: DesktopLlamaInstaller,
    private val locate: () -> File? = { CliLocator.locateBinary(listOf(LocalGguf.SERVER_PROGRAM)) },
) : LlamaServerRunner(modelRoot, scope), AutoCloseable {
    init {
        // Also when the app is ended by the system rather than closed.
        runCatching { Runtime.getRuntime().addShutdownHook(Thread({ stopServers() }, "llama-server-stop")) }
    }

    /** The computer's own first: it may know the graphics card, which the fetched build does not. */
    private fun server(): File? = locate() ?: installer.server()

    override fun unavailableReason(): String? = if (installer.build == null && server() == null) NOT_INSTALLED else null

    override fun availableMemoryBytes(): Long? = resources.snapshot().availableMemoryBytes

    override suspend fun prepare(say: (String) -> Unit) {
        if (withContext(Dispatchers.IO) { server() } == null) installer.install(say)
    }

    override suspend fun launchServer(model: RunnableGguf, port: Int, apiKey: String): LlamaServer = withContext(Dispatchers.IO) {
        val program = checkNotNull(server()) { NOT_INSTALLED }
        val builder = ProcessBuilder(CliLocator.commandFor(program, LocalGguf.serverArguments(model.modelFile, model.projectorFile, port, threads = null)))
            .directory(modelRoot)
            .redirectErrorStream(true)
        serverEnvironment(builder.environment(), apiKey)
        ProcessLlamaServer(builder.start())
    }

    override fun close() = stopServers()

    companion object {
        const val NOT_INSTALLED = "This computer has no llama.cpp. Install it, then come back: on a Mac or Linux with Homebrew, brew install llama.cpp; on Windows, winget install llama.cpp."

        private val SECRET_ENDINGS = listOf("_KEY", "_TOKEN", "_SECRET", "_PASSWORD")

        /**
         * What the server is given of this app's [environment]: none of its keys, and none of llama.cpp's own settings (`LLAMA_ARG_…`), which
         * would change what the app asked for; then the key of this run.
         */
        internal fun serverEnvironment(environment: MutableMap<String, String>, apiKey: String) {
            environment.keys.filter { name ->
                val upper = name.uppercase()
                upper.startsWith("LLAMA_") || SECRET_ENDINGS.any(upper::endsWith)
            }.forEach(environment::remove)
            environment[LocalGguf.KEY_VARIABLE] = apiKey
        }
    }
}

/** A server process, its output read as it comes so that it never waits on a full pipe; only the end of it is kept. */
private class ProcessLlamaServer(private val process: Process) : LlamaServer {
    private val tail = StringBuffer()

    init {
        Thread({
            runCatching {
                process.inputStream.bufferedReader().use { reader ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        tail.append(buffer, 0, count)
                        if (tail.length > TAIL_CHARS * 2) tail.delete(0, tail.length - TAIL_CHARS)
                    }
                }
            }
        }, "llama-server-output").apply { isDaemon = true; start() }
    }

    override val alive: Boolean get() = process.isAlive

    override fun output(): String = tail.toString().takeLast(TAIL_CHARS)

    override fun stop() {
        process.destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
    }

    private companion object {
        const val TAIL_CHARS = 4_000
    }
}

package com.hereliesaz.geministrator.providers.gguf

import com.hereliesaz.geministrator.azphalt.InstalledAzphaltModelPackage
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.providers.MyEndpoint
import com.hereliesaz.geministrator.providers.MyEndpoints
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A running `llama-server`. */
interface LlamaServer {
    val alive: Boolean

    /** The last of what it printed. */
    fun output(): String

    fun stop()
}

/**
 * Runs the Store's GGUF models with llama.cpp's `llama-server` (docs/Local-GGUF.md), the same way on a phone and on a computer; the platform says
 * how much memory is free, makes the program ready and starts it. The model's files stay where the Store put them. The server listens on this
 * device's loopback only and asks for a random key made for that run, which the app keeps in the secure store as the endpoint's key and passes to
 * the server in its environment, never in an argument. Once it answers its health check it is listed under My own endpoints, where a local address
 * counts as free. Stopping it ends the server and removes the endpoint.
 */
abstract class LlamaServerRunner(
    /** Where the Store keeps installed models. */
    protected val modelRoot: File,
    /** Watches a running server, so one that the system ends is reported instead of leaving a Source that answers nothing. */
    private val scope: CoroutineScope,
) : LocalModelRunner {
    private val random = SecureRandom()
    private val mutableStates = MutableStateFlow<Map<String, GgufRunState>>(emptyMap())
    override val states: StateFlow<Map<String, GgufRunState>> get() = mutableStates

    private val lock = Mutex()
    private val servers = java.util.concurrent.ConcurrentHashMap<String, LlamaServer>()

    init {
        // A server does not outlive the app, so an endpoint of ours left from an earlier run points at nothing.
        MyEndpoints.all().filter { it.name.endsWith(LocalGguf.ENDPOINT_SUFFIX) }.forEach { MyEndpoints.remove(it.providerId) }
    }

    /** Makes `llama-server` ready to start, telling [say] what it is doing; throws in words. */
    protected abstract suspend fun prepare(say: (String) -> Unit)

    /** Starts the server for [model] on [port], with [apiKey] in its environment only; throws in words. */
    protected abstract suspend fun launchServer(model: RunnableGguf, port: Int, apiKey: String): LlamaServer

    override fun runnable(installed: InstalledAzphaltModelPackage): RunnableGguf? {
        val files = installed.files.filter { it.type.equals("gguf", ignoreCase = true) }
        if (files.isEmpty()) return null
        // A package's model is a file, or a folder holding the model and the parts it needs.
        val names = files.flatMap { file ->
            val target = File(modelRoot, file.relativePath)
            if (target.isDirectory) target.walkTopDown().filter { it.isFile }.map { it.relativeTo(modelRoot).invariantSeparatorsPath }.toList() else listOf(file.relativePath)
        }
        val model = LocalGguf.pickModel(names) ?: return null
        return RunnableGguf(
            packageId = installed.packageId,
            name = installed.packageId.substringAfterLast('/').substringAfterLast(':'),
            modelFile = File(modelRoot, model).absolutePath,
            projectorFile = LocalGguf.pickProjector(names)?.let { File(modelRoot, it).absolutePath },
            sizeBytes = files.sumOf { it.byteSize },
        )
    }

    override suspend fun start(model: RunnableGguf): StartedGguf = lock.withLock {
        withContext(Dispatchers.IO) { unavailableReason() }?.let { throw IllegalStateException(it) }
        // Before anything is said of it: what runs is still running.
        servers[model.packageId]?.takeIf { it.alive }?.let { throw IllegalStateException("${model.name} is already running.") }
        try {
            withContext(Dispatchers.IO) { availableMemoryBytes() }?.let { free -> LocalGguf.memoryProblem(model.sizeBytes, free) }?.let { throw IllegalStateException(it) }
            prepare { stage -> say(model, stage) }
            say(model, "Starting the model")
            val port = withContext(Dispatchers.IO) { ServerSocket(0).use { it.localPort } }
            val key = newKey()
            val server = launchServer(model, port, key)
            servers[model.packageId] = server
            val endpoint = try {
                say(model, "Loading the model (the first time can take a minute)")
                if (!waitForHealth(server, port)) {
                    val printed = server.output().trim().takeLast(500)
                    throw IllegalStateException(if (server.alive || printed.isEmpty()) "The model did not finish loading." else "The model server stopped: $printed")
                }
                MyEndpoints.add(LocalGguf.endpointName(model.name), LocalGguf.baseUrl(port), LocalGguf.MODEL_NAME)
            } catch (failure: Throwable) {
                // Also when the keeper leaves while it loads: no server is left running that nothing lists.
                servers.remove(model.packageId)
                server.stop()
                throw failure
            }
            mutableStates.update { it + (model.packageId to GgufRunState.Running(endpoint)) }
            AppLog.record("gguf", "${model.name} is running on this device at ${endpoint.baseUrl}.")
            watch(model, server, endpoint)
            StartedGguf(endpoint, key)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            mutableStates.update { it - model.packageId }
            throw cancelled
        } catch (failure: Exception) {
            mutableStates.update { it + (model.packageId to GgufRunState.Failed(failure.message ?: failure::class.simpleName.orEmpty())) }
            throw failure
        }
    }

    override suspend fun stop(packageId: String) {
        lock.withLock {
            // Waits for the process to end, so not where the screen is drawn.
            withContext(Dispatchers.IO) { servers.remove(packageId)?.stop() }
            (mutableStates.value[packageId] as? GgufRunState.Running)?.let { MyEndpoints.remove(it.endpoint.providerId) }
            mutableStates.update { it - packageId }
        }
    }

    /** Ends every server at once, for when the app itself ends. */
    protected fun stopServers() {
        servers.values.forEach { runCatching { it.stop() } }
        servers.clear()
    }

    /** When the server stops without being asked to (the device was short of memory, say), its endpoint goes and the Store says why. */
    private fun watch(model: RunnableGguf, server: LlamaServer, endpoint: MyEndpoint) {
        scope.launch {
            while (server.alive) delay(2_000)
            lock.withLock {
                // Stopped on purpose (or replaced): nothing to report.
                if (servers[model.packageId] !== server) return@withLock
                servers.remove(model.packageId)
                MyEndpoints.remove(endpoint.providerId)
                val printed = server.output().trim().takeLast(300)
                mutableStates.update {
                    it + (model.packageId to GgufRunState.Failed("${model.name} stopped" + if (printed.isEmpty()) "." else ": $printed"))
                }
            }
        }
    }

    private fun say(model: RunnableGguf, stage: String) {
        mutableStates.update { it + (model.packageId to GgufRunState.Working(stage)) }
    }

    /** Waits for the server's health check to say it is ready (503 while it loads); false when it stopped or the time ran out. */
    private suspend fun waitForHealth(server: LlamaServer, port: Int): Boolean {
        val deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            if (!server.alive) return false
            if (healthy(port)) return true
            delay(1_000)
        }
        return false
    }

    private suspend fun healthy(port: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URI("http://127.0.0.1:$port/health").toURL().openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 1_000
                connection.readTimeout = 2_000
                connection.responseCode == 200
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
    }

    private fun newKey(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private companion object {
        const val LOAD_TIMEOUT_MILLIS = 5 * 60_000L
    }
}

package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.A2aHttpServing
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.HttpRequestGuard
import com.hereliesaz.geministrator.OwnerOnlyText
import com.hereliesaz.geministrator.RuntimeA2aHost
import com.hereliesaz.geministrator.a2a.A2aCodec
import com.hereliesaz.geministrator.a2a.A2aServer
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * The A2A server of `aive serve` (docs/A2A.md): other agents on this computer start runs here. Off unless `AIVE_A2A_SERVER=on`. It listens
 * on loopback only; there is no switch that opens it to the network. Clients need the token in [tokenFile], which only this user can read.
 */
internal class HeadlessA2aServer private constructor(
    private val engine: HeadlessEngine,
    launches: HeadlessLaunches,
    port: Int,
    val tokenFile: File,
) : AutoCloseable {
    private val token = OwnerOnlyText.loadOrCreateToken(tokenFile)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closed = AtomicBoolean(false)
    private val pool = Executors.newFixedThreadPool(4) { task -> Thread(task, "aive-a2a").apply { isDaemon = true } }
    private val http: HttpServer = run {
        HttpRequestGuard.applyRequestTimeout()
        try {
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)
        } catch (_: BindException) {
            pool.shutdownNow()
            error("The A2A server cannot listen on port $port: something else does. Set AIVE_HEADLESS_A2A_PORT to another.")
        }
    }

    val baseUrl: String = "http://127.0.0.1:${http.address.port}"
    val cardUrl: String get() = baseUrl + A2aCodec.WELL_KNOWN_CARD_PATH

    private val core = A2aServer(
        host = RuntimeA2aHost { engine.runtime },
        token = { token },
        baseUrl = { baseUrl },
        agentVersion = "headless",
        nowIso = { Instant.now().toString() },
        // As on the desktop while it listens on this computer only.
        describeProviders = { true },
    )

    init {
        scope.launch {
            engine.runtime.state.filter { it !is ApplicationRuntimeState.Loading }.collect { state ->
                core.runtimeShowsRun((state as? ApplicationRuntimeState.Live)?.presentation?.run?.id?.value)
            }
        }
        scope.launch {
            launches.serve("another agent (A2A)", core.pendingLaunches) { id, outcome -> core.launchHandled(id, outcome.failure, outcome.runId) }
        }
        http.executor = pool
        http.createContext("/") { exchange -> A2aHttpServing.serve(core, exchange) }
        http.start()
    }

    /** Safe to call twice: the shutdown hook closes it too. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        http.stop(0)
        pool.shutdownNow()
        scope.cancel()
    }

    companion object {
        /** Its own port: 41241 to 41245 belong to the desktop app and `aive-mcp`, 41246 to this engine's control API. */
        const val DEFAULT_PORT = 41247
        const val TOKEN_FILE = "a2a-token"

        fun startIfEnabled(
            engine: HeadlessEngine,
            launches: HeadlessLaunches,
            env: Map<String, String> = System.getenv(),
            directory: File = HeadlessEngine.defaultDirectory(),
            port: Int = env["AIVE_HEADLESS_A2A_PORT"]?.trim()?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: DEFAULT_PORT,
            say: (String) -> Unit = ::println,
        ): HeadlessA2aServer? {
            if (!HeadlessChatBots.isOn(env["AIVE_A2A_SERVER"])) return null
            val server = HeadlessA2aServer(engine, launches, port, File(directory, "control/$TOKEN_FILE"))
            say("A2A server on: ${server.cardUrl}. The token for other agents is in ${server.tokenFile.path}.")
            if (engine.planner == null) say("A2A server: no planning provider is set up, so every task will fail. Set a provider key and start again.")
            return server
        }
    }
}

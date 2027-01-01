package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.control.ControlApi
import com.hereliesaz.geministrator.control.ControlCaller
import com.hereliesaz.geministrator.control.ControlHost
import com.hereliesaz.geministrator.control.ControlHttpResponse
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.prefs.Preferences
import kotlinx.coroutines.runBlocking

/**
 * Shared JVM control server for The Aive desktop and independent headless engine (docs/MCP.md): [ControlApi] over HTTP on loopback only
 * (127.0.0.1), for the standalone MCP bridge. Off unless the keeper turns it on, with the
 * `AIVE_CONTROL_API=on` environment variable or the preference `enabled` in the node
 * `com/hereliesaz/aive/control-api`.
 *
 * The bearer token is made once per install (32 random bytes, base64url) and kept in a file in
 * [dir] that only this user can read (mode 0600 in a 0700 folder; the user's own profile folder on
 * Windows). The token is never logged, never shown, and never written to `control.json`, the
 * discovery file the bridge reads to find the address. The desk and keeper routes also demand the desk key, which is kept only locked
 * with the keeper's [TerminalPassphrase].
 */
class DesktopControlApi(
    val dir: File = defaultDir(),
    /** The configured port; 0 picks a free one (tests). */
    val port: Int = configuredPort(),
    preferencesNode: () -> Preferences = { Preferences.userRoot().node(PREFERENCES_NODE) },
    /**
     * Offer the desk and keeper routes, behind the desk key locked in [DESK_TOKEN_FILE]. The headless engine wires a desk behind them; the desktop app wires only the keeper's actions, and its own screen still answers every request and approval.
     */
    private val deskEnabled: Boolean = false,
) {
    private val preferences by lazy(preferencesNode)
    private val hostRef = AtomicReference<ControlHost?>(null)
    private val token = AtomicReference<String?>(null)

    @Volatile
    private var http: HttpServer? = null
    private var executor: ExecutorService? = null

    val tokenFile: File get() = File(dir, TOKEN_FILE)
    val deskTokenFile: File get() = File(dir, DESK_TOKEN_FILE)
    private val terminal = if (deskEnabled) TerminalPassphrase(deskTokenFile) else null
    val terminalPassphraseSet: Boolean get() = terminal?.isSet == true

    /** Sets the passphrase the keeper types at a terminal; false when it is too short or cannot be kept. Slow on purpose. */
    @Synchronized
    fun setTerminalPassphrase(typed: String): Boolean = runCatching { terminal?.set(typed) == true }.getOrDefault(false)

    /** Earlier builds kept the desk key in the open, where any program of this user could read it: such a file does not stay. */
    private fun removeOpenDeskKey() {
        runCatching { if (deskTokenFile.isFile && !deskTokenFile.readText().startsWith(TerminalPassphrase.SCHEME)) deskTokenFile.delete() }
    }
    val discoveryFile: File get() = File(dir, DISCOVERY_FILE)
    val boundPort: Int get() = http?.address?.port ?: port
    val baseUrl: String get() = "http://127.0.0.1:$boundPort"
    val running: Boolean get() = http != null

    private val api = ControlApi(
        host = object : ControlHostDelegate() {
            override fun target(): ControlHost = hostRef.get() ?: throw com.hereliesaz.geministrator.control.ControlException(
                com.hereliesaz.geministrator.control.ControlErrorCode.Unavailable,
                "The app has not finished starting; try again shortly",
            )
        },
        token = { token.get() },
        terminalLock = terminal,
    )

    fun attachHost(value: ControlHost?) = hostRef.set(value)

    val enabled: Boolean
        get() {
            val env = System.getenv("AIVE_CONTROL_API")?.trim()?.lowercase()
            if (env in setOf("1", "true", "on", "yes")) return true
            if (env in setOf("0", "false", "off", "no")) return false
            return runCatching { preferences.getBoolean(ENABLED_KEY, false) }.getOrDefault(false)
        }

    /** Persists the control-API switch and starts or stops the loopback server immediately; returns whether it is running. */
    @Synchronized
    fun setEnabled(value: Boolean): Boolean {
        runCatching { preferences.putBoolean(ENABLED_KEY, value) }
        return if (value) runCatching { start(); true }.getOrElse { false } else { stop(); false }
    }

    /** Starts listening; false when it is off or the port is taken. Never throws. */
    @Synchronized
    fun startIfEnabled(): Boolean {
        removeOpenDeskKey()
        if (!enabled) return false
        return runCatching { start(); true }.getOrElse { false }
    }

    @Synchronized
    fun start() {
        if (http != null) return
        token.set(OwnerOnlyText.loadOrCreateToken(tokenFile))
        removeOpenDeskKey()
        HttpRequestGuard.applyRequestTimeout()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)
        val pool = Executors.newFixedThreadPool(4) { r -> Thread(r, "aive-control").apply { isDaemon = true } }
        server.executor = pool
        server.createContext("/") { exchange -> serve(exchange) }
        server.start()
        http = server
        executor = pool
        writeDiscovery()
    }

    @Synchronized
    fun stop() {
        http?.stop(0)
        http = null
        executor?.shutdownNow()
        executor = null
        runCatching { discoveryFile.delete() }
    }

    /** Generates a fresh control-API token, persists it privately, and activates it immediately. */
    @Synchronized
    fun rotateToken(): String {
        val fresh = OwnerOnlyText.createToken(tokenFile)
        token.set(fresh)
        return fresh
    }

    private fun writeDiscovery() {
        // The address and where the token lives; never the token.
        OwnerOnlyText.write(
            discoveryFile,
            if (deskEnabled) """{"url":"$baseUrl","tokenFile":${jsonString(tokenFile.absolutePath)},"deskTokenFile":${jsonString(deskTokenFile.absolutePath)}}"""
            else """{"url":"$baseUrl","tokenFile":${jsonString(tokenFile.absolutePath)}}""",
        )
    }

    private fun serve(exchange: HttpExchange) {
        try {
            val headers = exchange.requestHeaders.entries.associate { (name, values) -> name to values.firstOrNull().orEmpty() }
            val remote = exchange.remoteAddress?.address
            val caller = ControlCaller(remote?.hostAddress.orEmpty(), remote?.isLoopbackAddress == true)
            val tooLarge = ControlHttpResponse(413, """{"ok":false,"error":{"code":"too_large","message":"Request body is too large"}}""")
            // Loopback, Host and the bearer token are judged from the headers; a refused caller's body is never read.
            val refused = api.refusalBeforeBody(headers, caller)
            val response = when {
                refused != null -> refused
                HttpRequestGuard.declaresTooLarge(exchange, ControlApi.MAX_BODY_BYTES) -> tooLarge
                else -> {
                    val bytes = HttpRequestGuard.readBody(exchange, ControlApi.MAX_BODY_BYTES)
                    if (bytes.size > ControlApi.MAX_BODY_BYTES) {
                        tooLarge
                    } else {
                        runCatching {
                            runBlocking {
                                api.handle(exchange.requestMethod, exchange.requestURI.rawPath + (exchange.requestURI.rawQuery?.let { "?$it" } ?: ""), headers, bytes.decodeToString(), caller)
                            }
                        }.getOrElse {
                            ControlHttpResponse(500, """{"ok":false,"error":{"code":"internal","message":"internal error"}}""")
                        }
                    }
                }
            }
            val live = response.stream
            val body = if (live == null) response.body.encodeToByteArray() else ByteArray(0)
            exchange.responseHeaders.add("Content-Type", "${response.contentType}; charset=utf-8")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
            response.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            if (live != null) {
                // Chunked: each chunk is flushed as it is made; a failed write (the client left) cancels the turn.
                exchange.sendResponseHeaders(response.status, 0L)
                runCatching {
                    runBlocking {
                        live { chunk ->
                            exchange.responseBody.write(chunk.encodeToByteArray())
                            exchange.responseBody.flush()
                        }
                    }
                }
            } else {
                exchange.sendResponseHeaders(response.status, if (body.isEmpty()) -1L else body.size.toLong())
                if (body.isNotEmpty()) exchange.responseBody.write(body)
            }
        } finally {
            exchange.close()
        }
    }

    companion object {
        const val DEFAULT_PORT = 41242
        const val TOKEN_FILE = "control-token"
        const val DESK_TOKEN_FILE = "desk-token"
        const val DISCOVERY_FILE = "control.json"
        private const val PREFERENCES_NODE = "com/hereliesaz/aive/control-api"
        private const val ENABLED_KEY = "enabled"

        fun defaultDir(): File = File(System.getProperty("user.home"), ".aive/control")

        /** `AIVE_CONTROL_PORT` when it is a valid unprivileged port, else [DEFAULT_PORT]. */
        fun configuredPort(): Int =
            System.getenv("AIVE_CONTROL_PORT")?.trim()?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: DEFAULT_PORT

        private fun jsonString(value: String): String =
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}

/** A [ControlHost] that forwards every call to [target], which may not exist yet. */
internal abstract class ControlHostDelegate : ControlHost {
    abstract fun target(): ControlHost
    override suspend fun status() = target().status()
    override suspend fun listHives() = target().listHives()
    override suspend fun getHive(id: String) = target().getHive(id)
    override suspend fun listRoles() = target().listRoles()
    override suspend fun getRole(id: String) = target().getRole(id)
    override suspend fun listRuns(hiveId: String?, limit: Int) = target().listRuns(hiveId, limit)
    override suspend fun getRun(id: String) = target().getRun(id)
    override suspend fun listEvents(runId: String, afterMillis: Long?, limit: Int) = target().listEvents(runId, afterMillis, limit)
    override suspend fun listApprovals() = target().listApprovals()
    override val remoteApprovalOn: Boolean get() = target().remoteApprovalOn
    override suspend fun approveCreature(runId: String, creatureId: String) = target().approveCreature(runId, creatureId)
    override suspend fun listProviders() = target().listProviders()
    override suspend fun settings() = target().settings()
    override suspend fun createHive(spec: kotlinx.serialization.json.JsonObject) = target().createHive(spec)
    override suspend fun updateHive(id: String, patch: kotlinx.serialization.json.JsonObject) = target().updateHive(id, patch)
    override suspend fun deleteHive(id: String) = target().deleteHive(id)
    override suspend fun addCreature(hiveId: String, spec: kotlinx.serialization.json.JsonObject) = target().addCreature(hiveId, spec)
    override suspend fun updateCreature(hiveId: String, creatureId: String, patch: kotlinx.serialization.json.JsonObject) =
        target().updateCreature(hiveId, creatureId, patch)
    override suspend fun removeCreature(hiveId: String, creatureId: String) = target().removeCreature(hiveId, creatureId)
    override suspend fun draftHive(prompt: String) = target().draftHive(prompt)
    override suspend fun setRoleProvider(roleId: String, providerId: String?) = target().setRoleProvider(roleId, providerId)
    override suspend fun startRun(spec: kotlinx.serialization.json.JsonObject) = target().startRun(spec)
    override suspend fun stopRun(runId: String) = target().stopRun(runId)
    override suspend fun collectiveChat(conversationId: String?, question: String, onAnswerSoFar: (suspend (String) -> Unit)?) =
        target().collectiveChat(conversationId, question, onAnswerSoFar)
    override suspend fun listSources() = target().listSources()
    override suspend fun listAgents() = target().listAgents()
    override val hostBridge: com.hereliesaz.geministrator.control.HostBridge get() = target().hostBridge
    override val deskBridge: com.hereliesaz.geministrator.control.DeskBridge get() = target().deskBridge
    override val keeperBridge: com.hereliesaz.geministrator.control.KeeperBridge get() = target().keeperBridge
}

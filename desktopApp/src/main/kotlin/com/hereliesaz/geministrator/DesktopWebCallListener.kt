package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.a2a.A2aHttpResponse
import com.hereliesaz.geministrator.workflow.schedule.ScheduleTriggerHub
import com.hereliesaz.geministrator.workflow.schedule.TriggerIntake
import com.hereliesaz.geministrator.workflow.schedule.WebCallGate
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking

/**
 * The listener for web-call schedules (docs/Scheduled-Workflows.md). It binds the loopback address only, and exists only while
 * the app says a web-call schedule is on ([apply]). Its secret is its own, not the A2A server's: whoever holds it can start
 * those schedules and nothing else. It is kept in the OS keychain and never written to a log or shown on screen.
 */
internal class DesktopWebCallListener(
    private val tokenStore: DesktopA2aServerTokenStore = DesktopA2aServerTokenStore(account = "web-call-token"),
    /** The configured port; 0 picks a free one (tests). */
    private val port: Int = configuredPort(),
    intake: () -> TriggerIntake? = { ScheduleTriggerHub.intake },
) {
    @Volatile
    private var token: String? = null

    @Volatile
    private var http: HttpServer? = null
    private var executor: ExecutorService? = null
    private val gate = WebCallGate(token = { token }, intake = intake)

    /** True when the token could not be stored in the OS keychain and lives only in memory. */
    @Volatile
    var tokenIsTemporary: Boolean = false
        private set

    /** Why the last start failed, in plain words; null when it did not. */
    @Volatile
    var problem: String? = null
        private set

    /** `http://127.0.0.1:41243` while listening, else null. */
    val baseUrl: String? get() = http?.let { "http://127.0.0.1:${it.address.port}" }

    /** The socket address it listens on; null while stopped. */
    val listeningAddress: InetSocketAddress? get() = http?.address

    /** Listens when [wanted], stops otherwise. Safe to repeat; never throws, a failure is left in [problem]. */
    @Synchronized
    fun apply(wanted: Boolean) {
        if (!wanted) {
            stop()
            return
        }
        if (http != null) return
        problem = try {
            start()
            null
        } catch (_: BindException) {
            "Port $port is taken by another program."
        } catch (failure: Exception) {
            failure.message ?: failure::class.simpleName
        }
    }

    private fun start() {
        currentToken()
        HttpRequestGuard.applyRequestTimeout()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0)
        val pool = Executors.newFixedThreadPool(2) { runnable -> Thread(runnable, "aive-web-call").apply { isDaemon = true } }
        server.executor = pool
        server.createContext("/") { exchange -> serve(exchange) }
        server.start()
        http = server
        executor = pool
    }

    @Synchronized
    fun stop() {
        http?.stop(0)
        http = null
        executor?.shutdownNow()
        executor = null
        problem = null
    }

    /** The secret callers must present, made and stored on first use. */
    @Synchronized
    fun currentToken(): String = token ?: run {
        val stored = tokenStore.read()
        val value = stored ?: DesktopA2aServer.newToken()
        tokenIsTemporary = stored == null && !tokenStore.write(value)
        token = value
        value
    }

    /** A new token: callers holding the old one are refused from now on. */
    @Synchronized
    fun resetToken() {
        val fresh = DesktopA2aServer.newToken()
        tokenIsTemporary = !tokenStore.write(fresh)
        token = fresh
    }

    private fun serve(exchange: HttpExchange) {
        try {
            val headers = exchange.requestHeaders.entries.associate { (name, values) -> name to values.firstOrNull().orEmpty() }
            val fromLoopback = exchange.remoteAddress?.address?.isLoopbackAddress == true
            val path = exchange.requestURI.rawPath
            // Judged from the headers first: a refused caller's body is never read.
            val response = gate.refusalBeforeBody(exchange.requestMethod, path, headers, fromLoopback)
                ?: tooLargeOrHandled(exchange, path, headers, fromLoopback)
            val body = response.body.encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "${response.contentType}; charset=utf-8")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
            response.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            exchange.sendResponseHeaders(response.status, if (body.isEmpty()) -1L else body.size.toLong())
            if (body.isNotEmpty()) exchange.responseBody.write(body)
        } finally {
            exchange.close()
        }
    }

    private fun tooLargeOrHandled(exchange: HttpExchange, path: String, headers: Map<String, String>, fromLoopback: Boolean): A2aHttpResponse {
        val tooLarge = A2aHttpResponse(413, """{"error":"request too large"}""")
        if (HttpRequestGuard.declaresTooLarge(exchange, WebCallGate.MAX_BODY_BYTES)) return tooLarge
        val bytes = HttpRequestGuard.readBody(exchange, WebCallGate.MAX_BODY_BYTES)
        if (bytes.size > WebCallGate.MAX_BODY_BYTES) return tooLarge
        return runCatching {
            runBlocking { gate.handle(exchange.requestMethod, path, headers, bytes.decodeToString(), fromLoopback) }
        }.getOrElse { A2aHttpResponse(500, """{"error":"internal error"}""") }
    }

    companion object {
        const val DEFAULT_PORT = 41243

        /** `AIVE_WEB_CALL_PORT` when it is a valid unprivileged port, else [DEFAULT_PORT]. */
        fun configuredPort(): Int =
            System.getenv("AIVE_WEB_CALL_PORT")?.trim()?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: DEFAULT_PORT
    }
}

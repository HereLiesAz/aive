package com.hereliesaz.geministrator.mcpbridge

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The MCP "Streamable HTTP" transport (revision 2025-06-18) for the bridge, for hosts that connect to a URL instead of launching a
 * process. It serves the same [McpServer] as the stdio transport, so the same tools, the same one-to-one route mapping and the same
 * absence of anything that approves; nothing new is reachable.
 *
 * What it is, and is not:
 *  - **Loopback only.** It binds to 127.0.0.1 and refuses a `Host` that is not loopback. A public, authenticated host for ChatGPT is
 *    a separate decision (docs/Host-Plugins.md); put nothing in front of this that you would not put in front of the control API.
 *  - **Its own bearer token.** Every request needs `Authorization: Bearer <token>`, compared in constant time. The token is separate
 *    from the control API's, so a page or program that learns one learns not the other.
 *  - **No browser.** A request with an `Origin` header is refused (a browser is never the client; this is the spec's DNS-rebinding guard).
 *  - **Stateless, no stream.** `POST /mcp` carries one JSON-RPC message and is answered with `application/json` (a notification or a
 *    response to us gets 202 and no body). `GET` and `DELETE` answer 405: this server never opens an event stream and keeps no session.
 *    JSON-RPC batches are refused (the 2025-06-18 revision removed them).
 *  - Bounded: 1 MB of body, a few worker threads, and 15 seconds for a request to arrive.
 */
class StreamableHttpServer(
    private val server: McpServer,
    private val token: String,
    private val port: Int = 0,
    private val path: String = "/mcp",
    private val maxBodyBytes: Int = 1_000_000,
) {
    private var http: HttpServer? = null

    init {
        require(token.length >= 16) { "The HTTP token must be at least 16 characters" }
    }

    /** The port in use once started (useful when started with port 0). */
    val boundPort: Int get() = http?.address?.port ?: error("Not started")

    fun start() {
        check(http == null) { "Already started" }
        // Without this a request fed a byte at a time holds a worker for good. The JDK reads it when the process creates its
        // first HTTP server, so it is set before ours.
        if (System.getProperty(MAX_REQUEST_TIME).isNullOrBlank()) System.setProperty(MAX_REQUEST_TIME, "15")
        val created = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 16)
        created.createContext(path) { exchange -> exchange.guarded { handle(it) } }
        created.executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "aive-mcp-http").apply { isDaemon = true } }
        created.start()
        http = created
    }

    fun stop() {
        http?.stop(0)
        (http?.executor as? java.util.concurrent.ExecutorService)?.shutdownNow()
        http = null
    }

    private fun HttpExchange.guarded(block: (HttpExchange) -> Unit) {
        try {
            block(this)
        } catch (_: Exception) {
            runCatching { reply(this, 500, """{"jsonrpc":"2.0","id":null,"error":{"code":-32603,"message":"Internal error"}}""") }
        } finally {
            close()
        }
    }

    private fun handle(x: HttpExchange) {
        if (x.requestURI.path != path) return reply(x, 404, errorBody("Not found"))
        if (!loopbackHost(x.requestHeaders.getFirst("Host"))) return reply(x, 403, errorBody("This server answers only on this computer"))
        if (x.requestHeaders.containsKey("Origin")) return reply(x, 403, errorBody("A browser is not a client of this server"))
        val auth = x.requestHeaders.getFirst("Authorization").orEmpty()
        if (!auth.startsWith("Bearer ") || !sameToken(auth.removePrefix("Bearer ").trim())) {
            x.responseHeaders.add("WWW-Authenticate", "Bearer")
            return reply(x, 401, errorBody("A bearer token is required"))
        }
        if (x.requestMethod != "POST") {
            x.responseHeaders.add("Allow", "POST")
            return reply(x, 405, errorBody("This server offers no event stream and keeps no session; use POST"))
        }
        val version = x.requestHeaders.getFirst("MCP-Protocol-Version")
        if (version != null && version !in McpServer.supportedVersions) return reply(x, 400, errorBody("Unsupported MCP-Protocol-Version"))
        val accept = x.requestHeaders.getFirst("Accept")
        if (accept != null && "application/json" !in accept && "*/*" !in accept) return reply(x, 406, errorBody("The client must accept application/json"))
        val contentType = x.requestHeaders.getFirst("Content-Type").orEmpty().lowercase()
        if (!contentType.startsWith("application/json")) return reply(x, 415, errorBody("The body must be application/json"))
        val body = readBounded(x) ?: return reply(x, 413, errorBody("The body is too large"))
        val parsed = runCatching { Json.parseToJsonElement(body) }.getOrNull()
        if (parsed !is JsonObject) return reply(x, 400, errorBody("Send one JSON-RPC message as an object (batches are not supported)"))
        val answer = server.handle(body)
        if (answer == null) {
            x.sendResponseHeaders(202, -1)
        } else {
            reply(x, 200, answer)
        }
    }

    private fun readBounded(x: HttpExchange): String? {
        val bytes = x.requestBody.readNBytes(maxBodyBytes + 1)
        return if (bytes.size > maxBodyBytes) null else bytes.toString(Charsets.UTF_8)
    }

    private fun sameToken(given: String): Boolean =
        MessageDigest.isEqual(given.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))

    private fun reply(x: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        x.responseHeaders.set("Content-Type", "application/json")
        x.sendResponseHeaders(status, bytes.size.toLong())
        x.responseBody.use { it.write(bytes) }
    }

    private fun errorBody(message: String): String =
        """{"jsonrpc":"2.0","id":null,"error":{"code":-32600,"message":${kotlinx.serialization.json.JsonPrimitive(message).toString()}}}"""

    companion object {
        private const val MAX_REQUEST_TIME = "sun.net.httpserver.maxReqTime"

        /** True for a `Host` header naming this computer (any port). A missing header is refused. */
        fun loopbackHost(header: String?): Boolean {
            val value = header?.trim()?.lowercase() ?: return false
            val host = if (value.startsWith("[")) value.substringBefore("]").removePrefix("[") else value.substringBefore(":")
            return host == "127.0.0.1" || host == "localhost" || host == "::1"
        }

        /** Makes a token and keeps it in [file] (owner-only where the platform allows), or reads the one already there. */
        fun tokenFrom(file: File): String {
            val ownerOnly = java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")
            // Best effort: a file system without POSIX permissions keeps its own rules.
            fun restrict() = runCatching { java.nio.file.Files.setPosixFilePermissions(file.toPath(), ownerOnly) }
            runCatching { file.readText().trim() }.getOrNull()?.takeIf { it.length >= 16 }?.let {
                restrict()
                return it
            }
            val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val token = raw.joinToString("") { "%02x".format(it) }
            file.parentFile?.mkdirs()
            // Created and restricted while still empty, so the token is never in a file another account can read.
            runCatching { file.createNewFile() }
            restrict()
            file.writeText(token)
            return token
        }
    }
}

/** What `aive-mcp --http` reads: the port (default 41245). */
internal fun httpPortFrom(args: Array<String>, env: Map<String, String>): Int? {
    val flag = args.indexOf("--http")
    if (flag < 0 && env["AIVE_MCP_HTTP"].isNullOrBlank()) return null
    val given = args.getOrNull(args.indexOf("--port") + 1)?.takeIf { args.contains("--port") } ?: env["AIVE_MCP_HTTP_PORT"]
    return given?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 41245
}

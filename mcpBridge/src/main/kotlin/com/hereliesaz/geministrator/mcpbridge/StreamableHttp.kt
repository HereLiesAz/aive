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
 *  - **Loopback unless the user opens it.** It binds to 127.0.0.1 and refuses a `Host` that is not loopback. With a token the user set
 *    and their own public address ([HttpOpening]) it also answers to that name, may listen on another address, and has a sign-in for
 *    ChatGPT ([PublicSignIn]). It speaks plain HTTP: the user's own public host holds the certificate.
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
    /** The address to listen on. One beyond this computer needs [publicUrl]. */
    private val listen: String = LOOPBACK,
    /** The user's own public address (`https://host`), which this server then answers to; null keeps it to this computer. */
    publicUrl: String? = null,
) {
    private val signIn: PublicSignIn? = publicUrl?.let { PublicSignIn(it, token) }

    private var http: HttpServer? = null

    init {
        require(token.length >= if (signIn == null) 16 else MIN_PUBLIC_TOKEN) { "The HTTP token must be at least ${if (signIn == null) 16 else MIN_PUBLIC_TOKEN} characters" }
        require(signIn != null || isLoopback(listen)) { "Listening beyond this computer needs a public address" }
    }

    /** The port in use once started (useful when started with port 0). */
    val boundPort: Int get() = http?.address?.port ?: error("Not started")

    fun start() {
        check(http == null) { "Already started" }
        // Without this a request fed a byte at a time holds a worker for good. The JDK reads it when the process creates its
        // first HTTP server, so it is set before ours.
        if (System.getProperty(MAX_REQUEST_TIME).isNullOrBlank()) System.setProperty(MAX_REQUEST_TIME, "15")
        val created = HttpServer.create(InetSocketAddress(InetAddress.getByName(listen), port), 16)
        created.createContext(path) { exchange -> exchange.guarded { handle(it) } }
        if (signIn != null) {
            listOf("/.well-known/", PublicSignIn.AUTHORIZE, PublicSignIn.TOKEN).forEach { place -> created.createContext(place) { exchange -> exchange.guarded { sign(it, signIn) } } }
        }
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

    /** Whether a `Host` header names this computer, the user's public address, or the address listened on (a proxy may send any of them). */
    private fun hostAllowed(header: String?): Boolean =
        loopbackHost(header) || signIn != null && hostOf(header).let { it != null && (it == signIn.host || it == listen.lowercase()) }

    private fun sign(x: HttpExchange, signIn: PublicSignIn) {
        if (!hostAllowed(x.requestHeaders.getFirst("Host"))) return reply(x, 403, errorBody("This server does not answer to that name"))
        val form = if (x.requestMethod == "POST") readBounded(x, MAX_FORM_BYTES) ?: return reply(x, 413, errorBody("The body is too large")) else ""
        val answer = signIn.answer(x.requestMethod, x.requestURI.path, x.requestURI.rawQuery, form) ?: return reply(x, 404, errorBody("Not found"))
        x.responseHeaders.set("Cache-Control", "no-store")
        x.responseHeaders.set("Referrer-Policy", "no-referrer")
        x.responseHeaders.set("X-Content-Type-Options", "nosniff")
        // A browser applies form-action to where the answer to a form sends it, so ChatGPT's return address is named too.
        x.responseHeaders.set("Content-Security-Policy", "default-src 'none'; form-action 'self' https://chatgpt.com; frame-ancestors 'none'; base-uri 'none'")
        answer.location?.let { x.responseHeaders.set("Location", it) }
        reply(x, answer.status, answer.body, answer.type)
    }

    private fun handle(x: HttpExchange) {
        if (x.requestURI.path != path) return reply(x, 404, errorBody("Not found"))
        if (!hostAllowed(x.requestHeaders.getFirst("Host"))) return reply(x, 403, errorBody(if (signIn == null) "This server answers only on this computer" else "This server does not answer to that name"))
        if (x.requestHeaders.containsKey("Origin")) return reply(x, 403, errorBody("A browser is not a client of this server"))
        val auth = x.requestHeaders.getFirst("Authorization").orEmpty()
        val given = auth.removePrefix("Bearer ").trim()
        if (!auth.startsWith("Bearer ") || !(sameToken(given) || signIn?.accepts(given) == true)) {
            x.responseHeaders.add("WWW-Authenticate", signIn?.challenge ?: "Bearer")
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

    private fun readBounded(x: HttpExchange, max: Int = maxBodyBytes): String? {
        val bytes = x.requestBody.readNBytes(max + 1)
        return if (bytes.size > max) null else bytes.toString(Charsets.UTF_8)
    }

    private fun sameToken(given: String): Boolean =
        MessageDigest.isEqual(given.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))

    private fun reply(x: HttpExchange, status: Int, body: String, type: String = "application/json") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        x.responseHeaders.set("Content-Type", type)
        x.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        x.responseBody.use { it.write(bytes) }
    }

    private fun errorBody(message: String): String =
        """{"jsonrpc":"2.0","id":null,"error":{"code":-32600,"message":${kotlinx.serialization.json.JsonPrimitive(message).toString()}}}"""

    companion object {
        private const val MAX_REQUEST_TIME = "sun.net.httpserver.maxReqTime"
        private const val MAX_FORM_BYTES = 16_000
        const val LOOPBACK = "127.0.0.1"
        /** How long a token must be once a public address answers to it. */
        const val MIN_PUBLIC_TOKEN = 32

        fun isLoopback(address: String): Boolean = runCatching { InetAddress.getByName(address).isLoopbackAddress }.getOrDefault(false)

        /** The host a `Host` header names, without its port. */
        private fun hostOf(header: String?): String? {
            val value = header?.trim()?.lowercase() ?: return null
            return if (value.startsWith("[")) value.substringBefore("]").removePrefix("[") else value.substringBefore(":")
        }

        /** True for a `Host` header naming this computer (any port). A missing header is refused. */
        fun loopbackHost(header: String?): Boolean {
            val host = hostOf(header) ?: return false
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

/** Where `aive-mcp --http` listens and what it answers to. [ownToken] is the token the user set; null uses the one the program makes. */
internal data class HttpOpening(val port: Int, val listen: String, val publicUrl: String?, val ownToken: String?)

/**
 * Reads the opening from [args] and [env], or null without `--http`. Opening it beyond this computer (`--public-url`, `--listen`) takes a token
 * the user set themselves: in `AIVE_MCP_HTTP_TOKEN`, or in the file `AIVE_MCP_HTTP_TOKEN_FILE` names. Throws [IllegalArgumentException] in plain
 * words otherwise.
 */
internal fun httpOpeningFrom(args: Array<String>, env: Map<String, String>, read: (String) -> String? = { path -> runCatching { File(path).readText() }.getOrNull() }): HttpOpening? {
    val port = httpPortFrom(args, env) ?: return null
    fun given(flag: String, name: String): String? {
        val at = args.indexOf(flag)
        if (at < 0) return env[name]?.trim()?.takeIf { it.isNotEmpty() }
        return requireNotNull(args.getOrNull(at + 1)?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("--") }) { "$flag needs a value" }
    }
    val listen = given("--listen", "AIVE_MCP_HTTP_LISTEN") ?: StreamableHttpServer.LOOPBACK
    val publicUrl = given("--public-url", "AIVE_MCP_HTTP_PUBLIC_URL")?.let(PublicSignIn::originOf)
    val token = env["AIVE_MCP_HTTP_TOKEN"]?.trim()?.takeIf { it.isNotEmpty() } ?: env["AIVE_MCP_HTTP_TOKEN_FILE"]?.takeIf { it.isNotBlank() }?.let(read)?.trim()?.takeIf { it.isNotEmpty() }
    if (publicUrl != null || !StreamableHttpServer.isLoopback(listen)) {
        requireNotNull(publicUrl) { "Listening on $listen needs --public-url, the https:// address you publish it at" }
        require(token != null && token.length >= StreamableHttpServer.MIN_PUBLIC_TOKEN) {
            "Opening aive-mcp beyond this computer needs a token you set yourself, of at least ${StreamableHttpServer.MIN_PUBLIC_TOKEN} characters: AIVE_MCP_HTTP_TOKEN, or a file named by AIVE_MCP_HTTP_TOKEN_FILE"
        }
    }
    return HttpOpening(port, listen, publicUrl, token)
}

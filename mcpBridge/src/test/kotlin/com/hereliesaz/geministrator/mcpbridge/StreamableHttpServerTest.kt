package com.hereliesaz.geministrator.mcpbridge

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The Streamable HTTP transport: the same server as stdio, on loopback, behind its own token, with no stream and no browser. */
class StreamableHttpServerTest {
    private val token = "0123456789abcdef0123456789abcdef"
    private val requests = mutableListOf<String>()
    private val http = StreamableHttpServer(
        McpServer({ method, path, _ -> requests += "$method $path"; ControlReply(200, """{"ok":true,"result":{"app":"The Aive"}}""") }, "test"),
        token,
    ).also { it.start() }
    private val client = HttpClient.newHttpClient()

    @AfterTest
    fun stop() = http.stop()

    private fun post(body: String, vararg headers: Pair<String, String>, auth: String? = "Bearer $token"): HttpResponse<String> {
        val b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${http.boundPort}/mcp"))
            .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        auth?.let { b.header("Authorization", it) }
        headers.forEach { (k, v) -> b.header(k, v) }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun aRequestIsAnsweredAsJsonAndAToolCallReachesTheControlApiThroughTheSameMapping() {
        val init = post("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}""")
        assertEquals(200, init.statusCode())
        assertTrue(init.headers().firstValue("Content-Type").get().startsWith("application/json"))
        assertEquals("aive", Json.parseToJsonElement(init.body()).jsonObject["result"]!!.jsonObject["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        val tools = Json.parseToJsonElement(post("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""").body()).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        assertTrue(tools.size == Tools.all.size && tools.none { "approve" in it.jsonObject["name"]!!.jsonPrimitive.content })
        val call = post("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"aive_status","arguments":{}}}""")
        assertEquals(200, call.statusCode())
        assertEquals(listOf("GET /status"), requests)
    }

    @Test
    fun aNotificationGetsNoBodyAndABatchOrNonObjectIsRefused() {
        assertEquals(202, post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").statusCode())
        assertEquals(400, post("""[{"jsonrpc":"2.0","id":1,"method":"ping"}]""").statusCode())
        assertEquals(400, post("not json").statusCode())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun noTokenOrAWrongTokenIsRefusedBeforeAnythingRuns() {
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = null).statusCode())
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Bearer wrong-token-wrong-token").statusCode())
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "Basic $token").statusCode())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun aBrowserOriginANonLoopbackHostAnOldVersionAndAWrongMethodAreRefused() {
        val ping = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""
        assertEquals(403, post(ping, "Origin" to "https://evil.example").statusCode())
        assertEquals(400, post(ping, "MCP-Protocol-Version" to "1999-01-01").statusCode())
        assertEquals(200, post(ping, "MCP-Protocol-Version" to "2025-06-18").statusCode())
        val get = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:${http.boundPort}/mcp")).header("Authorization", "Bearer $token").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(405, get.statusCode())
        val delete = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:${http.boundPort}/mcp")).header("Authorization", "Bearer $token").DELETE().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(405, delete.statusCode())
        assertEquals(404, client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:${http.boundPort}/other")).header("Authorization", "Bearer $token").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        ).statusCode())
        // Host names other than this computer are refused whatever the token.
        assertTrue(StreamableHttpServer.loopbackHost("127.0.0.1:41245") && StreamableHttpServer.loopbackHost("localhost") && StreamableHttpServer.loopbackHost("[::1]:9"))
        assertTrue(!StreamableHttpServer.loopbackHost("evil.example") && !StreamableHttpServer.loopbackHost(null) && !StreamableHttpServer.loopbackHost("127.0.0.1.evil.example"))
    }

    @Test
    fun aRequestHasATimeLimitToArrive() {
        assertTrue(!System.getProperty("sun.net.httpserver.maxReqTime").isNullOrBlank())
    }

    @Test
    fun theBodyIsBoundedAndTheTokenMustBeLongEnough() {
        val small = StreamableHttpServer(McpServer({ _, _, _ -> ControlReply(200, "{}") }), token, maxBodyBytes = 500).also { it.start() }
        try {
            val big = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${small.boundPort}/mcp"))
                .header("Content-Type", "application/json").header("Authorization", "Bearer $token")
                .POST(HttpRequest.BodyPublishers.ofString("""{"jsonrpc":"2.0","id":1,"method":"ping","params":{"x":"${"a".repeat(2_000)}"}}""")).build()
            assertEquals(413, client.send(big, HttpResponse.BodyHandlers.ofString()).statusCode())
        } finally {
            small.stop()
        }
        assertFailsWith<IllegalArgumentException> { StreamableHttpServer(McpServer({ _, _, _ -> ControlReply(200, "{}") }), "short") }
    }

    @Test
    fun theTokenFileIsReadableByItsOwnerAloneAndKeptBetweenReads() {
        val file = java.io.File(java.nio.file.Files.createTempDirectory("aive-token").toFile(), "http.token")
        val made = StreamableHttpServer.tokenFrom(file)
        val posix = "posix" in file.toPath().fileSystem.supportedFileAttributeViews()
        fun permissions() = java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(file.toPath()))
        if (posix) assertEquals("rw-------", permissions())
        // A file left readable by others is tightened the next time it is read, and keeps its token.
        if (posix) java.nio.file.Files.setPosixFilePermissions(file.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"))
        assertEquals(made, StreamableHttpServer.tokenFrom(file))
        if (posix) assertEquals("rw-------", permissions())
        file.parentFile.deleteRecursively()
    }

    @Test
    fun aTokenTheHttpHeaderCannotCarryIsNotQuotedInTheFailure() {
        val bad = "0123456789abcdef\nsecond-line"
        val failure = assertFailsWith<ControlUnreachable> { HttpControlTransport("http://127.0.0.1:1", token = { bad }).send("GET", "/status", null) }
        assertTrue("0123456789abcdef" !in failure.message.orEmpty())
    }

    @Test
    fun theHttpFlagAndPortAreReadFromArgumentsOrEnvironment() {
        assertEquals(null, httpPortFrom(emptyArray(), emptyMap()))
        assertEquals(41245, httpPortFrom(arrayOf("--http"), emptyMap()))
        assertEquals(5000, httpPortFrom(arrayOf("--http", "--port", "5000"), emptyMap()))
        assertEquals(6000, httpPortFrom(emptyArray(), mapOf("AIVE_MCP_HTTP" to "1", "AIVE_MCP_HTTP_PORT" to "6000")))
    }
}

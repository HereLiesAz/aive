package com.hereliesaz.geministrator.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [McpStreamableHttpTransport] carried by Rust, against a server on this machine. */
class McpNativeHttpTest {
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    private val ktor = HttpClient(MockEngine { error("Ktor must not be used") })
    private val transport = McpStreamableHttpTransport(
        ktor, "http://127.0.0.1:${server.localPort}/mcp", bearerToken = "tok-1", maxResponseBytes = 2_000, carrier = McpHttpCarrier.Native,
    )
    private val ping = McpOutgoing(buildJsonObject { put("jsonrpc", "2.0"); put("id", 1); put("method", "ping") }, mapOf("Mcp-Method" to "ping"))

    @AfterTest
    fun stop() {
        server.close()
        ktor.close()
    }

    /** Answers one request with [answer]; the future holds the request's head. */
    private fun serve(answer: String): CompletableFuture<String> {
        val seen = CompletableFuture<String>()
        thread(isDaemon = true) {
            server.accept().use { socket ->
                val input = socket.getInputStream()
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) {
                    val byte = input.read()
                    if (byte < 0) return@use
                    head.append(byte.toChar())
                }
                val length = head.lines().first { it.startsWith("content-length:", ignoreCase = true) }.substringAfter(':').trim().toInt()
                input.readNBytes(length)
                socket.getOutputStream().run { write(answer.encodeToByteArray()); flush() }
                seen.complete(head.toString())
            }
        }
        return seen
    }

    private fun head(status: String, type: String) = "HTTP/1.1 $status\r\nContent-Type: $type\r\nMcp-Session-Id: s-1\r\nConnection: close\r\n\r\n"

    @Test
    fun theResponseIsTakenFromAStreamWithItsSessionAndTheTokenIsSent(): Unit = runBlocking {
        val seen = serve(
            head("200 OK", "text/event-stream") + "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\"}\n\n" +
                "data: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}\n\n",
        )
        val incoming = transport.exchange(ping)
        assertEquals(200, incoming.status)
        assertEquals(buildJsonObject { put("jsonrpc", "2.0"); put("id", 1); put("result", buildJsonObject {}) }, incoming.message)
        assertEquals("s-1", incoming.headers[McpProtocol.HEADER_SESSION_ID])
        val request = seen.get(10, TimeUnit.SECONDS)
        assertTrue(request.contains("authorization: Bearer tok-1", ignoreCase = true))
        assertTrue(request.contains("mcp-method: ping", ignoreCase = true))
    }

    @Test
    fun aRefusalKeepsItsStatusAndAReplyOverTheCapIsAProtocolFailure(): Unit = runBlocking {
        serve(head("401 Unauthorized", "text/plain") + "no")
        val refused = transport.exchange(ping)
        assertEquals(401, refused.status)
        assertNull(refused.message)
        serve(head("200 OK", "application/json") + "x".repeat(3_000))
        assertFailsWith<McpProtocolException> { transport.exchange(ping) }
    }
}

package com.hereliesaz.geministrator

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import uniffi.aive_ffi.NativeRuntime
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The crossing into Rust's stream client, against a server on this machine. */
class NativeLlmStreamTest {
    private val runtime = NativeRuntime()
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())

    @AfterTest
    fun stop() {
        server.close()
        runtime.shutdown()
        runtime.close()
    }

    /** Answers one request with [answer], given its head. */
    private fun serve(answer: (Socket, String) -> Unit) {
        thread(isDaemon = true) {
            server.accept().use { socket ->
                val head = StringBuilder()
                val input = socket.getInputStream()
                while (!head.endsWith("\r\n\r\n")) {
                    val byte = input.read()
                    if (byte < 0) return@use
                    head.append(byte.toChar())
                }
                repeat(BODY.length) { input.read() }
                answer(socket, head.toString())
            }
        }
    }

    private fun Socket.send(text: String) = getOutputStream().run { write(text.encodeToByteArray()); flush() }

    private fun Socket.waitUntilTheClientLeaves() {
        runCatching { while (getInputStream().read() >= 0) Unit }
    }

    private fun parts() = nativeLlmStream(
        NativeStreamRequest(
            NativeStreamFormat.Chat,
            "http://127.0.0.1:${server.localPort}/v1/chat/completions",
            mapOf("Authorization" to "Bearer $KEY"),
            BODY.encodeToByteArray(),
        ),
    ) { runtime }

    @Test
    fun piecesArriveInOrderAndThenTheWholeAnswerAndItsTokens(): Unit = runBlocking {
        val head = CompletableDeferred<String>()
        serve { socket, request ->
            head.complete(request)
            socket.send(
                HEAD + event("""{"choices":[{"delta":{"reasoning":"hm"}}]}""") + piece("Hé") + piece("llo") +
                    event("""{"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":4}}""") + event("[DONE]"),
            )
        }
        val got = withTimeout(LIMIT) { parts().toList() }
        assertEquals(
            listOf(
                NativeStreamPart.Thinking("hm"),
                NativeStreamPart.Text("Hé"),
                NativeStreamPart.Text("llo"),
                NativeStreamPart.Done("Héllo", "hm", 3L, 4L, null),
            ),
            got,
        )
        assertTrue(head.await().contains("authorization: Bearer $KEY", ignoreCase = true))
    }

    @Test
    fun aRefusalKeepsItsStatusBodyAndWaitButNotTheKey(): Unit = runBlocking {
        val body = "thinking is not supported for $KEY"
        serve { socket, _ -> socket.send("HTTP/1.1 400 Bad Request\r\nRetry-After: 7\r\nContent-Length: ${body.length}\r\n\r\n$body") }
        val refused = assertFailsWith<NativeStreamFailure.Rejected> { withTimeout(LIMIT) { parts().toList() } }
        assertEquals(400, refused.status)
        assertEquals(7_000L, refused.retryAfterMillis)
        assertTrue("thinking is not supported" in refused.body, refused.body)
        assertFalse(KEY in refused.body || KEY in refused.message.orEmpty(), refused.body)
    }

    @Test
    fun whatAnEmptyAnswerCostIsKept(): Unit = runBlocking {
        serve { socket, _ ->
            socket.send(HEAD + event("""{"choices":[{"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":9,"completion_tokens":2}}""") + event("[DONE]"))
        }
        val spent = assertFailsWith<NativeStreamFailure.Spent> { withTimeout(LIMIT) { parts().toList() } }
        assertEquals(9L to 2L, spent.inputTokens to spent.outputTokens)
    }

    @Test
    fun aCollectorsOwnExceptionPassesThroughAndEndsTheRequest(): Unit = runBlocking {
        val left = CountDownLatch(1)
        serve { socket, _ ->
            socket.send(HEAD + piece("one"))
            socket.waitUntilTheClientLeaves()
            left.countDown()
        }
        val mine = RuntimeException("mine")
        val thrown = assertFailsWith<RuntimeException> { withTimeout(LIMIT) { parts().collect { throw mine } } }
        assertEquals("mine", thrown.message)
        assertTrue(left.await(20, TimeUnit.SECONDS), "the connection was dropped")
    }

    @Test
    fun cancellingTheCollectorEndsTheRequest(): Unit = runBlocking {
        val first = CompletableDeferred<Unit>()
        val left = CountDownLatch(1)
        serve { socket, _ ->
            socket.send(HEAD + piece("one"))
            socket.waitUntilTheClientLeaves()
            left.countDown()
        }
        val collecting = launch(Dispatchers.Default) { parts().collect { first.complete(Unit) } }
        withTimeout(LIMIT) {
            first.await()
            collecting.cancelAndJoin()
        }
        assertTrue(left.await(20, TimeUnit.SECONDS), "the connection was dropped")
    }

    @Test
    fun aStoppedRuntimeRefusesPlainly(): Unit = runBlocking {
        runtime.shutdown()
        val refused = assertFailsWith<NativeStreamFailure.Failed> { parts().toList() }
        assertTrue("shut down" in refused.message.orEmpty())
    }

    private fun event(data: String) = "data: $data\n\n"

    private fun piece(text: String) = event("""{"choices":[{"delta":{"content":"$text"}}]}""")

    private companion object {
        const val KEY = "wired-key-one"
        const val BODY = "{}"
        const val LIMIT = 20_000L
        const val HEAD = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n"
    }
}

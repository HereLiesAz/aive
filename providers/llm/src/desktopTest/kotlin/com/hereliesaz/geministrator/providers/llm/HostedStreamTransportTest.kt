package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ThinkingAmount
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Each hosted API over both transports, against one server on this machine: the two must be told apart by nothing. */
class HostedStreamTransportTest {
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    private val bodies = CopyOnWriteArrayList<String>()
    private val base get() = "http://127.0.0.1:${server.localPort}/v1"
    private val key = LlmApiKeyProvider { "key-for-the-test" }

    @AfterTest
    fun stop() = server.close()

    /** Answers each connection in turn from [answers], again from the start when they run out. */
    private fun serve(vararg answers: String) {
        thread(isDaemon = true) {
            runCatching {
                var turn = 0
                while (true) {
                    server.accept().use { socket ->
                        val input = socket.getInputStream()
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                        val length = Regex("content-length: *(\\d+)", RegexOption.IGNORE_CASE).find(head)!!.groupValues[1].toInt()
                        bodies += input.readNBytes(length).decodeToString()
                        socket.getOutputStream().run { write(answers[turn++ % answers.size].encodeToByteArray()); flush() }
                    }
                }
            }
        }
    }

    private fun sse(vararg events: String) =
        "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n" + events.joinToString("") { "data: $it\n\n" }

    private fun refusal(status: Int, body: String) =
        "HTTP/1.1 $status Refused\r\nRetry-After: 7\r\nConnection: close\r\nContent-Length: ${body.length}\r\n\r\n$body"

    private fun compatible(transport: HostedStreamTransport, amount: ThinkingAmount? = null, onRefused: () -> Unit = {}) =
        OpenAiCompatibleChatApi(key, "m", base, thinking = amount, onThinkingRefused = onRefused, streamTransport = transport)

    /** The result and pieces of [api] over each transport, after checking they agree, as do the requests sent. */
    private fun both(api: (HostedStreamTransport) -> TextGenerationApi): Pair<TextGenerationResult, String> = runBlocking {
        val runs = HostedStreamTransport.entries.map { transport ->
            bodies.clear()
            val pieces = StringBuilder()
            val result = withTimeout(20_000) {
                api(transport).stream("go") { pieces.append(if (it is TextGenerationChunk.Thinking) "(${it.text})" else it.text) }
            }
            Triple(result, pieces.toString(), bodies.toList())
        }
        assertEquals(runs[0], runs[1])
        runs[0].first to runs[0].second
    }

    @Test
    fun liveTrafficStaysOnKotlinsClientUntilTheOwnerDecides() {
        assertEquals(HostedStreamTransport.Ktor, HOSTED_STREAM_TRANSPORT)
    }

    @Test
    fun anthropic() {
        serve(
            sse(
                """{"type":"message_start","message":{"usage":{"input_tokens":11,"cache_read_input_tokens":5}}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Check."}}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Done."}}""",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":7}}""",
                """{"type":"message_stop"}""",
            ),
        )
        val (result, pieces) = both { AnthropicMessagesApi(key, "m", base, streamTransport = it) }
        assertEquals("(Check.)Done.", pieces)
        assertEquals(7L, result.outputTokens)
    }

    @Test
    fun responsesAndXai() {
        serve(
            sse(
                """{"type":"response.output_text.delta","delta":"Done."}""",
                """{"type":"response.completed","response":{"usage":{"input_tokens":3,"output_tokens":4,"input_tokens_details":{"cached_tokens":2}}}}""",
            ),
        )
        assertEquals(TextGenerationResult("Done.", 3L, 4L, null, 2L), both { OpenAiResponsesApi(key, "m", base, streamTransport = it) }.first)
        assertEquals(TextGenerationResult("Done.", 3L, 4L, null, 2L), both { XaiResponsesApi(key, "m", base, streamTransport = it) }.first)
    }

    @Test
    fun gemini() {
        serve(
            sse(
                """{"candidates":[{"content":{"parts":[{"text":"Hm.","thought":true},{"text":"Done."}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":3,"candidatesTokenCount":4}}""",
            ),
        )
        assertEquals("(Hm.)Done.", both { GeminiGenerateContentApi(key, "m", base, streamTransport = it) }.second)
    }

    @Test
    fun aRefusedAmountIsAskedAgainWithoutItOnBoth() {
        var said = 0
        serve(refusal(400, """{"error":{"message":"reasoning_effort is not supported"}}"""), sse("""{"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}]}""", "[DONE]"))
        assertEquals("ok", both { compatible(it, ThinkingAmount.High) { said++ } }.first.text)
        assertEquals(2, said)
    }

    @Test
    fun failuresAreTheSameExceptionWithTheSameWordsAndTokens() {
        serve(
            refusal(429, "slow down"),
            refusal(429, "slow down"),
            sse("""{"choices":[{"delta":{"content":"part"},"finish_reason":"length"}],"usage":{"prompt_tokens":3,"completion_tokens":4}}"""),
            sse("""{"choices":[{"delta":{"content":"part"},"finish_reason":"length"}],"usage":{"prompt_tokens":3,"completion_tokens":4}}"""),
            sse("""{"error":{"message":"overloaded"}}"""),
            sse("""{"error":{"message":"overloaded"}}"""),
        )
        val refused = failures<StreamRejected>()
        assertTrue(refused.all { it.status == 429 && it.retryAfterMillis == 7_000L })
        val spent = failures<SpentGenerationFailure>()
        assertTrue(spent.all { it.spentInputTokens == 3L && it.spentOutputTokens == 4L })
        failures<IllegalStateException>()
    }

    private inline fun <reified T : Throwable> failures(): List<T> = HostedStreamTransport.entries.map { transport ->
        assertFailsWith<T> { runBlocking { withTimeout(20_000) { compatible(transport).stream("go") {} } } }
    }.also { (one, other) -> assertEquals(one.message, other.message) }
}

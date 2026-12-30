package com.hereliesaz.geministrator.control

import com.hereliesaz.geministrator.queen.ReportedTokens
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class ChatHost(var answer: String? = "Use a queue.") : ControlHost by FakeControlHost() {
    val seen = mutableListOf<Pair<String?, String>>()
    override suspend fun collectiveChat(conversationId: String?, question: String, onAnswerSoFar: (suspend (String) -> Unit)?): CollectiveChatReply {
        seen += conversationId to question
        return CollectiveChatReply(conversationId ?: "collective:1:2", answer)
    }
}

class OpenAiCompatTest {
    private val token = "tok-ABCDEFGHIJKLMNOPQRSTUVWXYZ012345"
    private val good = mapOf("Host" to "127.0.0.1:41242", "Authorization" to "Bearer $token")

    @Test
    fun parsesTheLastUserMessageAndTheConversationId() {
        val call = OpenAiCompat.parseChatRequest(
            """{"model":"aive-collective","user":"collective:9:9","stream":true,"messages":[
            {"role":"system","content":"x"},{"role":"user","content":"first"},{"role":"assistant","content":"a"},
            {"role":"user","content":[{"type":"text","text":"second"},{"type":"image_url"}]}]}""",
        )
        assertEquals("second", call.question)
        assertEquals("collective:9:9", call.conversationId)
        assertTrue(call.stream)
    }

    @Test
    fun refusesToolsAndUnknownModelsAndEmptyQuestions() {
        fun refused(body: String) = assertEquals(ControlErrorCode.InvalidArgument,
            assertFailsWith<ControlException> { OpenAiCompat.parseChatRequest(body) }.code)
        refused("""{"messages":[{"role":"user","content":"hi"}],"tools":[{"type":"function"}]}""")
        refused("""{"messages":[{"role":"user","content":"hi"}],"tool_choice":"auto"}""")
        refused("""{"model":"gpt-4","messages":[{"role":"user","content":"hi"}]}""")
        refused("""{"messages":[{"role":"assistant","content":"hi"}]}""")
        refused("""{"messages":[{"role":"user","content":"${"x".repeat(1501)}"}]}""")
        refused("not json")
        assertNull(OpenAiCompat.parseChatRequest("""{"messages":[{"role":"user","content":"hi"}],"tools":[]}""").conversationId)
    }

    @Test
    fun aCompletionCarriesTheAnswerAndOnlyTokensThatWereReported() {
        val reply = CollectiveChatReply("collective:1:2", "Use a queue.")
        val full = Json.parseToJsonElement(OpenAiCompat.completionJson("id1", 5, reply)).jsonObject
        assertEquals("chat.completion", full["object"]!!.jsonPrimitive.content)
        assertEquals("Use a queue.", full["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content)
        assertFalse("usage" in full)
        val counted = Json.parseToJsonElement(OpenAiCompat.completionJson("id1", 5, reply.copy(usage = ReportedTokens(30, 12)))).jsonObject
        val usage = counted["usage"]!!.jsonObject
        assertEquals("30", usage["prompt_tokens"]!!.jsonPrimitive.content)
        assertEquals("12", usage["completion_tokens"]!!.jsonPrimitive.content)
        assertEquals("42", usage["total_tokens"]!!.jsonPrimitive.content)
    }

    /** The content of every chunk sent, in order. */
    private fun contents(sent: List<String>): List<String> = sent.filter { it.startsWith("data: {") }.mapNotNull { line ->
        val chunk = Json.parseToJsonElement(line.removePrefix("data: ").trim()).jsonObject
        chunk["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("delta")?.jsonObject?.get("content")?.jsonPrimitive?.content
    }

    @Test
    fun theAnswerIsStreamedAsItIsWrittenAndTheRestFollows() = runTest {
        val sent = mutableListOf<String>()
        OpenAiCompat.streamChat("id1", 5, { sent += it }) { hear ->
            hear("Use")
            kotlinx.coroutines.delay(10)
            hear("Use a")
            kotlinx.coroutines.delay(10)
            CollectiveChatReply("c", "Use a queue.", usage = ReportedTokens(3, 4))
        }
        assertEquals(listOf("Use", " a", " queue."), contents(sent))
        assertEquals(1, sent.count { it.contains("\"role\":\"assistant\"") })
        assertTrue(sent[sent.size - 2].contains("\"finish_reason\":\"stop\""))
        assertTrue(sent.none { it.contains("usage") })
        assertEquals("data: [DONE]\n\n", sent.last())
    }

    @Test
    fun aStreamThatAsksForUsageGetsOneLastChunkWithIt() = runTest {
        assertTrue(OpenAiCompat.parseChatRequest(
            """{"stream":true,"stream_options":{"include_usage":true},"messages":[{"role":"user","content":"hi"}]}""").includeUsage)
        val sent = mutableListOf<String>()
        OpenAiCompat.streamChat("id1", 5, { sent += it }, includeUsage = true) { CollectiveChatReply("c", "Yes.", usage = ReportedTokens(3, 4)) }
        assertTrue(sent[sent.size - 2].contains("\"total_tokens\":7"))
        sent.clear()
        OpenAiCompat.streamChat("id1", 5, { sent += it }, includeUsage = true) { CollectiveChatReply("c", "Yes.") }
        assertTrue(sent.none { it.contains("total_tokens") })
    }

    @Test
    fun theRoutesUseTheControlApiAuth() = runTest {
        val host = ChatHost()
        val api = ControlApi(host) { token }
        val body = """{"messages":[{"role":"user","content":"hi"}]}"""
        assertEquals(401, api.handle("POST", "/v1/chat/completions", mapOf("Host" to "127.0.0.1"), body, ControlCaller.Loopback).status)
        assertEquals(403, api.handle("POST", "/v1/chat/completions", good, body, ControlCaller("10.0.0.5", false)).status)
        assertTrue(host.seen.isEmpty())
        val models = api.handle("GET", "/v1/models", good, "", ControlCaller.Loopback)
        assertEquals(200, models.status)
        assertEquals("aive-collective", Json.parseToJsonElement(models.body).jsonObject["data"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content)
        val chat = api.handle("POST", "/v1/chat/completions", good, body, ControlCaller.Loopback)
        assertEquals(200, chat.status)
        assertEquals(listOf<Pair<String?, String>>(null to "hi"), host.seen)
        val sse = api.handle("POST", "/v1/chat/completions", good, body.replace("{\"messages", "{\"stream\":true,\"messages"), ControlCaller.Loopback)
        assertEquals("text/event-stream", sse.contentType)
        assertEquals(405, api.handle("GET", "/v1/chat/completions", good, "", ControlCaller.Loopback).status)
    }

    @Test
    fun anUnansweredTurnIsAnErrorNotAnEmptyAnswer() = runTest {
        val api = ControlApi(ChatHost(answer = null)) { token }
        val r = api.handle("POST", "/v1/chat/completions", good, """{"messages":[{"role":"user","content":"hi"}]}""", ControlCaller.Loopback)
        assertEquals(503, r.status)
        assertTrue("error" in Json.parseToJsonElement(r.body).jsonObject)
    }

    @Test
    fun streamChatFlushesOpenAnswerAndDone() = runTest {
        val sent = mutableListOf<String>()
        OpenAiCompat.streamChat("id1", 5, { sent += it }) { CollectiveChatReply("c", "Use a queue.") }
        assertEquals(": open\n\n", sent.first())
        assertTrue(sent.any { it.contains("Use a queue.") })
        assertEquals("data: [DONE]\n\n", sent.last())
    }

    @Test
    fun aFailedWriteCancelsTheTurn() = runTest {
        var cancelled = false
        val sink = FailingSink()
        assertFailsWith<IllegalStateException> {
            OpenAiCompat.streamChat("id1", 5, sink::write, keepaliveMillis = 10) {
                try { kotlinx.coroutines.awaitCancellation() } catch (e: kotlinx.coroutines.CancellationException) { cancelled = true; throw e }
            }
        }
        assertTrue(cancelled)
    }

    @Test
    fun aTurnThatFailsAfterTheHeadersIsAnErrorEvent() = runTest {
        val sent = mutableListOf<String>()
        OpenAiCompat.streamChat("id1", 5, { sent += it }) { controlError(ControlErrorCode.Unavailable, "no planner") }
        assertTrue(sent.any { it.startsWith("data: ") && it.contains("no planner") })
        assertEquals("data: [DONE]\n\n", sent.last())
    }

    @Test
    fun theApiStreamIsScrubbedAndUsesTheSink() = runTest {
        val api = ControlApi(ChatHost(answer = "key $token here")) { token }
        val r = api.handle("POST", "/v1/chat/completions", good, """{"stream":true,"messages":[{"role":"user","content":"hi"}]}""", ControlCaller.Loopback)
        val sent = mutableListOf<String>()
        r.stream!!.invoke { sent += it }
        assertTrue(sent.none { it.contains(token) })
        assertEquals("data: [DONE]\n\n", sent.last())
    }
}

/** A sink whose second write fails, as a closed socket would. */
private class FailingSink {
    private var writes = 0
    suspend fun write(chunk: String) { if (++writes > 1) error("client gone") }
}

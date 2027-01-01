package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.AppDocs
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.CONTEXT_PROVENANCE_METADATA_KEY
import com.hereliesaz.geministrator.domain.PromptReusePolicy
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.mcp.McpToolOffer
import com.hereliesaz.geministrator.mcp.McpToolOutcome
import com.hereliesaz.geministrator.mcp.McpToolbox
import com.hereliesaz.geministrator.memory.MEMORY_MESSAGE_MARKER
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val offer = McpToolOffer(
    name = "m1_get_weather",
    description = "Weather now",
    inputSchema = Json.parseToJsonElement("""{"type":"object","properties":{"city":{"type":"string"}}}""").jsonObject,
    serverId = "mcp-weather01",
    serverName = "Weather",
    toolName = "get_weather",
)

private class Weather : McpToolbox {
    override val offers = listOf(offer)

    override suspend fun call(offerName: String, arguments: JsonObject) =
        McpToolOutcome(offerName, offer.serverId, offer.serverName, offer.toolName, "Sunny", isError = false)
}

private val anthropicCallTurn = listOf(
    """{"type":"message_start","message":{"usage":{"input_tokens":12,"output_tokens":1}}}""",
    """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}""",
    """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"I need "}}""",
    """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"the weather."}}""",
    """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig-abc"}}""",
    """{"type":"content_block_stop","index":0}""",
    """{"type":"content_block_start","index":1,"content_block":{"type":"redacted_thinking","data":"opaque"}}""",
    """{"type":"content_block_stop","index":1}""",
    """{"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"toolu_1","name":"m1_get_weather","input":{}}}""",
    """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":""}}""",
    """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{\"city\":"}}""",
    """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":" \"Lyon\"}"}}""",
    """{"type":"content_block_stop","index":2}""",
    """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":7}}""",
    """{"type":"message_stop"}""",
)

private val anthropicAnswerTurn = listOf(
    """{"type":"message_start","message":{"usage":{"input_tokens":30,"output_tokens":1}}}""",
    """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
    """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"It is sunny."}}""",
    """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":4}}""",
    """{"type":"message_stop"}""",
)

class ToolStreamingTest {
    private val opened = mutableListOf<HttpClient>()

    @AfterTest
    fun close() {
        opened.forEach { it.close() }
        opened.clear()
        AppDocs.installed("", emptyMap())
    }

    private fun MockRequestHandleScope.sse(events: List<String>): HttpResponseData = respond(
        content = events.joinToString("") { "data: $it\n\n" },
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, "text/event-stream"),
    )

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun client(bodies: MutableList<JsonObject>, handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): HttpClient =
        HttpClient(
            MockEngine { request ->
                bodies += Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                handler(request)
            },
        ).also { opened += it }

    private fun JsonObject.word(name: String): String = getValue(name).jsonPrimitive.content

    @Test
    fun anthropicStreamsThinkingAndReplaysItsSignedBlocks() = runTest {
        withContext(Dispatchers.Default) {
            val bodies = mutableListOf<JsonObject>()
            val client = client(bodies) { sse(if (bodies.size == 1) anthropicCallTurn else anthropicAnswerTurn) }
            val api = AnthropicMessagesApi(LlmApiKeyProvider { "key" }, model = "claude-test", client = client)
            val thoughts = mutableListOf<String>()

            val outcome = InterruptibleGeneration(api).runTools({ thoughts += it }) { turns ->
                McpToolLoop().run(api, "What is the weather?", Weather(), turns = turns)
            }

            assertEquals("It is sunny.", outcome.result.text)
            assertEquals(42L, outcome.result.inputTokens)
            assertEquals(11L, outcome.result.outputTokens)
            assertEquals(listOf("I need the weather."), thoughts)
            assertEquals("true", bodies[0].word("stream"))
            assertEquals("adaptive", bodies[0].getValue("thinking").jsonObject.word("type"))
            assertEquals("summarized", bodies[0].getValue("thinking").jsonObject.word("display"))
            assertEquals(bodies[0].getValue("thinking"), bodies[1].getValue("thinking"), "one thinking setting for the loop")
            val replayed = bodies[1].getValue("messages").jsonArray[1].jsonObject.getValue("content").jsonArray.map { it.jsonObject }
            assertEquals(listOf("thinking", "redacted_thinking", "tool_use"), replayed.map { it.word("type") })
            assertEquals("I need the weather.", replayed[0].word("thinking"))
            assertEquals("sig-abc", replayed[0].word("signature"))
            assertEquals("opaque", replayed[1].word("data"))
            assertEquals("Lyon", replayed[2].getValue("input").jsonObject.word("city"))
        }
    }

    @Test
    fun anthropicEndsACacheBreakpointAfterTheStablePrefixOfAToolTurn() = runTest {
        withContext(Dispatchers.Default) {
            val bodies = mutableListOf<JsonObject>()
            val client = client(bodies) {
                sse(
                    listOf(
                        """{"type":"message_start","message":{"usage":{"input_tokens":5,"cache_read_input_tokens":100,"output_tokens":1}}}""",
                        """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"ok"}}""",
                        """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":2}}""",
                        """{"type":"message_stop"}""",
                    ),
                )
            }
            val api = AnthropicMessagesApi(LlmApiKeyProvider { "key" }, model = "claude-test", client = client)
            val rendered = CacheablePrompt("ROLE\n\n", "TASK", PromptReusePolicy.PreferCache)

            val turn = api.streamConverse(rendered.text + "\n\nTOOLS", listOf(offer), emptyList(), true, rendered) {}

            val system = bodies.single().getValue("system").jsonArray.single().jsonObject
            assertEquals("ROLE", system.word("text"))
            assertEquals("ephemeral", system.getValue("cache_control").jsonObject.word("type"))
            assertEquals("TASK\n\nTOOLS", bodies.single().getValue("messages").jsonArray.single().jsonObject.word("content"))
            assertEquals(105L, turn.inputTokens)
            assertEquals(100L, turn.cachedInputTokens)
        }
    }

    @Test
    fun aToolStreamCutOffBeforeItsEndIsAnError() = runTest {
        withContext(Dispatchers.Default) {
            val client = client(mutableListOf()) { sse(anthropicCallTurn.dropLast(1)) }
            val api = AnthropicMessagesApi(LlmApiKeyProvider { "key" }, model = "claude-test", client = client)
            assertFailsWith<IllegalStateException> { api.streamConverse("p", listOf(offer), emptyList(), true) {} }
        }
    }

    @Test
    fun aServiceThatAnswersWholeIsReadAsItIs() = runTest {
        withContext(Dispatchers.Default) {
            val client = client(mutableListOf()) {
                json("""{"content":[{"type":"text","text":"Whole."}],"stop_reason":"end_turn","usage":{"input_tokens":3,"output_tokens":2}}""")
            }
            val api = AnthropicMessagesApi(LlmApiKeyProvider { "key" }, model = "claude-test", client = client)
            assertEquals("Whole.", api.streamConverse("p", listOf(offer), emptyList(), true) {}.text)
        }
    }

    @Test
    fun responsesTakesReasoningFromTheFinishedItem() = runTest {
        withContext(Dispatchers.Default) {
            val bodies = mutableListOf<JsonObject>()
            val call = """{"type":"function_call","id":"fc_1","call_id":"call_7","name":"m1_get_weather","arguments":"{\"city\":\"Lyon\"}"}"""
            val client = client(bodies) {
                sse(
                    listOf(
                        """{"type":"response.reasoning_summary_text.delta","delta":"Looking it up."}""",
                        """{"type":"response.output_item.done","output_index":0,"item":{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"whole"}}""",
                        """{"type":"response.output_item.done","output_index":1,"item":$call}""",
                        """{"type":"response.completed","response":{"status":"completed","output":[{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"part"},$call],"usage":{"input_tokens":12,"output_tokens":7,"input_tokens_details":{"cached_tokens":5}}}}""",
                    ),
                )
            }
            val api = OpenAiResponsesApi(LlmApiKeyProvider { "key" }, model = "gpt-test", client = client)
            val chunks = mutableListOf<TextGenerationChunk>()

            val turn = api.streamConverse("p", listOf(offer), emptyList(), true) { chunks += it }

            assertEquals(listOf<TextGenerationChunk>(TextGenerationChunk.Thinking("Looking it up.")), chunks)
            assertEquals("call_7", turn.calls.single().id)
            assertEquals("Lyon", turn.calls.single().arguments?.get("city")?.jsonPrimitive?.content)
            assertEquals("whole", turn.native.jsonArray[0].jsonObject.word("encrypted_content"))
            assertEquals(12L, turn.inputTokens)
            assertEquals(5L, turn.cachedInputTokens)
            assertEquals("true", bodies.single().word("stream"))
            assertEquals("auto", bodies.single().getValue("reasoning").jsonObject.word("summary"))
            assertEquals("false", bodies.single().word("store"))
        }
    }

    @Test
    fun geminiKeepsSignedPartsInTheirPlaces() = runTest {
        withContext(Dispatchers.Default) {
            var url = ""
            val client = client(mutableListOf()) { request ->
                url = request.url.toString()
                sse(
                    listOf(
                        """{"candidates":[{"content":{"role":"model","parts":[{"text":"Weigh it up.","thought":true}]}}]}""",
                        """{"candidates":[{"content":{"role":"model","parts":[{"text":"Let me "}]}}]}""",
                        """{"candidates":[{"content":{"role":"model","parts":[{"text":"check."}]}}]}""",
                        """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"m1_get_weather","args":{"city":"Lyon"}},"thoughtSignature":"sig-1"}]}}]}""",
                        """{"candidates":[{"content":{"role":"model","parts":[{"text":"","thoughtSignature":"sig-2"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":4,"thoughtsTokenCount":3}}""",
                    ),
                )
            }
            val api = GeminiGenerateContentApi(LlmApiKeyProvider { "key" }, model = "gemini-test", client = client)
            val chunks = mutableListOf<TextGenerationChunk>()

            val turn = api.streamConverse("p", listOf(offer), emptyList(), true) { chunks += it }

            assertTrue(url.endsWith("models/gemini-test:streamGenerateContent?alt=sse"), url)
            assertEquals(TextGenerationChunk.Thinking("Weigh it up."), chunks.first())
            assertEquals("Let me check.", turn.text)
            assertEquals("m1_get_weather", turn.calls.single().name)
            val parts = turn.native.jsonArray.map { it.jsonObject }
            assertEquals(3, parts.size)
            assertEquals("Let me check.", parts[0].word("text"))
            assertEquals("sig-1", parts[1].word("thoughtSignature"))
            assertEquals("sig-2", parts[2].word("thoughtSignature"))
            assertEquals("", parts[2].word("text"))
            assertEquals(7L, turn.outputTokens)
        }
    }

    @Test
    fun compatibleChatJoinsCallPiecesAndKeepsTheReasoningForTheNextTurn() = runTest {
        withContext(Dispatchers.Default) {
            val bodies = mutableListOf<JsonObject>()
            val client = client(bodies) {
                sse(
                    listOf(
                        """{"choices":[{"index":0,"delta":{"role":"assistant","reasoning_content":"Need data."}}]}""",
                        """{"choices":[{"index":0,"delta":{"content":"<thi"}}]}""",
                        """{"choices":[{"index":0,"delta":{"content":"nk>hmm</think>On it."}}]}""",
                        """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_9","type":"function","function":{"name":"m1_get_weather","arguments":""}}]}}]}""",
                        """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"city\":"}}]}}]}""",
                        """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"Lyon\"}"}}]}}]}""",
                        """{"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""",
                        """{"choices":[],"usage":{"prompt_tokens":5,"completion_tokens":3}}""",
                        "[DONE]",
                    ),
                )
            }
            val api = OpenAiCompatibleChatApi(LlmApiKeyProvider { "key" }, "m", "https://example.test/v1", client = client)
            val chunks = mutableListOf<TextGenerationChunk>()

            val turn = api.streamConverse("p", listOf(offer), emptyList(), true) { chunks += it }

            assertEquals(
                listOf(
                    TextGenerationChunk.Thinking("Need data."),
                    TextGenerationChunk.Thinking("hmm"),
                    TextGenerationChunk.Text("On it."),
                ),
                chunks,
            )
            assertEquals("On it.", turn.text)
            assertEquals("call_9", turn.calls.single().id)
            assertEquals("Lyon", turn.calls.single().arguments?.get("city")?.jsonPrimitive?.content)
            val message = turn.native.jsonObject
            assertEquals("Need data.", message.word("reasoning_content"))
            assertEquals("<think>hmm</think>On it.", message.word("content"))
            assertEquals(3L, turn.outputTokens)
            assertEquals("true", bodies.single().word("stream"))
            assertEquals("true", bodies.single().getValue("stream_options").jsonObject.word("include_usage"))
        }
    }

    @Test
    fun compatibleCallsAreToldApartByIdWhenTheIndexDoesNotDoIt() = runTest {
        for (index in listOf("", """"index":0,""")) {
            val assembler = CompatibleTurnAssembler {}
            assembler.accept(
                """{"choices":[{"delta":{"tool_calls":[{$index"id":"a","type":"function","extra_content":{"google":{"thought_signature":"sig"}},"function":{"name":"m1_get_weather","arguments":"{\"city\":\"Lyon\"}"}}]}}]}""",
            )
            assembler.accept(
                """{"choices":[{"delta":{"tool_calls":[{$index"id":"b","type":"function","function":{"name":"m1_get_weather","arguments":"{\"city\":\"Nice\"}"}}]},"finish_reason":"tool_calls"}]}""",
            )
            val turn = CompatibleToolWire.turn(assembler.reply())
            assertEquals(listOf("a", "b"), turn.calls.map { it.id })
            assertEquals("Nice", turn.calls[1].arguments?.get("city")?.jsonPrimitive?.content)
            val first = turn.native.jsonObject.getValue("tool_calls").jsonArray[0].jsonObject
            assertTrue("extra_content" in first, "what the service added to the call goes back with it")
            assertTrue("index" !in first)
        }
    }

    @Test
    fun aServerThatWillNotStreamToolsIsAskedWhole() = runTest {
        withContext(Dispatchers.Default) {
            val bodies = mutableListOf<JsonObject>()
            val client = client(bodies) {
                if ("stream" in bodies.last()) {
                    json("""{"error":{"message":"Cannot use tools with stream"}}""", HttpStatusCode.InternalServerError)
                } else {
                    json("""{"choices":[{"message":{"role":"assistant","content":"Whole."},"finish_reason":"stop"}]}""")
                }
            }
            val api = OpenAiCompatibleChatApi(LlmApiKeyProvider { "key" }, "m", "https://example.test/v1", client = client)
            assertTrue(api.streamsToolTurns)

            assertEquals("Whole.", api.streamConverse("p", listOf(offer), emptyList(), true) {}.text)

            assertEquals(false, api.streamsToolTurns)
            assertEquals(2, bodies.size)
        }
    }

    @Test
    fun memoryInterruptsAToolTurnWithoutRewritingWhatWasExchanged() = runTest {
        val asked = mutableListOf<Pair<String, List<ToolRound>>>()
        lateinit var generation: InterruptibleGeneration
        val api = object : ToolCallingTextGenerationApi {
            override suspend fun generate(prompt: String): TextGenerationResult = error("not used")

            override suspend fun converse(prompt: String, tools: List<McpToolOffer>, rounds: List<ToolRound>, allowTools: Boolean): ToolTurn =
                error("streams")

            override val streamsToolTurns = true

            override suspend fun streamConverse(
                prompt: String,
                tools: List<McpToolOffer>,
                rounds: List<ToolRound>,
                allowTools: Boolean,
                cached: CacheablePrompt?,
                onChunk: suspend (TextGenerationChunk) -> Unit,
            ): ToolTurn {
                asked += prompt to rounds
                if (asked.size == 1) assertTrue(generation.offer("$MEMORY_MESSAGE_MARKER first fact"))
                if (asked.size == 3) assertTrue(generation.offer("$MEMORY_MESSAGE_MARKER second fact"))
                onChunk(TextGenerationChunk.Thinking("Thinking it over."))
                return if (rounds.isEmpty()) {
                    val call = ToolCall("call-0", offer.name, buildJsonObject { put("city", "Lyon") })
                    ToolTurn("", listOf(call), JsonArray(emptyList()), 10, 2)
                } else {
                    ToolTurn("done", emptyList(), JsonArray(emptyList()), 10, 2)
                }
            }
        }
        generation = InterruptibleGeneration(api)

        val outcome = generation.runTools({}) { turns -> McpToolLoop().run(api, "TASK", Weather(), turns = turns) }

        assertEquals("done", outcome.result.text)
        assertEquals(4, asked.size)
        assertTrue("first fact" in asked[1].first && asked[1].first.startsWith("TASK"))
        assertEquals("", asked[2].second.single().note)
        assertEquals(asked[1].first, asked[3].first, "the task stays as the first turn saw it")
        assertTrue("second fact" in asked[3].second.single().note)
        assertTrue((outcome.result.inputTokens ?: 0L) > 20L, "the abandoned turns are estimated into the usage")
    }

    private val request = AgentTaskRequest(
        taskRunId = TaskRunId("t"),
        objective = "Say what The Aive is",
        roleInstructions = "Be brief.",
        acceptanceCriteria = emptyList(),
    )

    /** Streams tool turns: reads one page, then answers with it. [refusal] turns the offer down instead. */
    private class Reader(private val refusal: String? = null) : ToolCallingTextGenerationApi {
        val offered = mutableListOf<List<String>>()

        override suspend fun generate(prompt: String) = TextGenerationResult("without tools")

        override suspend fun converse(prompt: String, tools: List<McpToolOffer>, rounds: List<ToolRound>, allowTools: Boolean): ToolTurn =
            error("streams")

        override val streamsToolTurns = true

        override suspend fun streamConverse(
            prompt: String,
            tools: List<McpToolOffer>,
            rounds: List<ToolRound>,
            allowTools: Boolean,
            cached: CacheablePrompt?,
            onChunk: suspend (TextGenerationChunk) -> Unit,
        ): ToolTurn {
            offered += tools.map { it.name }
            refusal?.let { error(it) }
            onChunk(TextGenerationChunk.Thinking("Reading."))
            return if (rounds.isEmpty()) {
                val call = ToolCall("call-0", AppDocs.READ_TOOL, buildJsonObject { put("path", "docs/README.md") })
                ToolTurn("", listOf(call), JsonArray(emptyList()))
            } else {
                ToolTurn("from " + rounds.single().results.single().content, emptyList(), JsonArray(emptyList()))
            }
        }
    }

    @Test
    fun aModelWithNoOtherToolReadsTheAppsPagesAndStillThinksAloud() = runTest {
        AppDocs.installed("/docs-here", mapOf("docs/README.md" to "the index"))
        val api = Reader()
        val provider = TextLlmProvider(AgentProviderId("fake"), "Fake", api)

        val events = provider.observe(provider.start(request).providerRunId).toList()

        assertEquals(listOf(listOf(AppDocs.READ_TOOL), listOf(AppDocs.READ_TOOL)), api.offered)
        assertEquals(2, events.count { it is AgentEvent.Thinking })
        val artifact = events.filterIsInstance<AgentEvent.ArtifactProduced>().single().artifact
        assertEquals("from the index", artifact.textContent)
        assertNull(artifact.metadata[CONTEXT_PROVENANCE_METADATA_KEY], "the app's own pages are not outside content")
        assertTrue(events.none { it is AgentEvent.ActionPerformed })
        assertIs<AgentEvent.Completed>(events.last())
    }

    @Test
    fun aLocalServerThatCannotTakeToolsStillDoesTheWork() = runTest {
        AppDocs.installed("/docs-here", mapOf("docs/README.md" to "the index"))
        val provider = TextLlmProvider(AgentProviderId("fake"), "Fake", Reader("HTTP 500: tools param requires --jinja flag"))

        val events = provider.observe(provider.start(request).providerRunId).toList()

        assertEquals("without tools", events.filterIsInstance<AgentEvent.ArtifactProduced>().single().artifact.textContent)
        assertIs<AgentEvent.Completed>(events.last())
    }
}

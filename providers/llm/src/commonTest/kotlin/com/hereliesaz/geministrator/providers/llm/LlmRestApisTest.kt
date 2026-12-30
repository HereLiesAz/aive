package com.hereliesaz.geministrator.providers.llm

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.content.OutgoingContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LlmRestApisTest {
    @Test
    fun openAiParsesResponseTextAndUsage() = runTest {
        var authorization: String? = null
        val client = mockJsonClient { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            respond(
                content = """{
                    "output":[{"type":"message","content":[{"type":"output_text","text":"review complete"}]}],
                    "usage":{"input_tokens":17,"output_tokens":5}
                }""".trimIndent(),
                status = HttpStatusCode.OK,
                headers = jsonHeaders,
            )
        }
        try {
            val result = OpenAiResponsesApi(
                apiKeyProvider = LlmApiKeyProvider { "openai-key" },
                client = client,
            ).generate("Review this")

            assertEquals("Bearer openai-key", authorization)
            assertEquals("review complete", result.text)
            assertEquals(17L, result.inputTokens)
            assertEquals(5L, result.outputTokens)
        } finally {
            client.close()
        }
    }

    @Test
    fun reservedNativeAdvisoryUsesWireLimitAndNoAmbientSpendEvenWhenTruncated() = runTest {
        val requests = mutableListOf<String>()
        var ambient = 0
        val client = mockJsonClient { request ->
            requests += (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            respond(
                content = if (requests.size == 1)
                    """{"content":[{"type":"text","text":"advice"}],"usage":{"input_tokens":37,"output_tokens":8}}"""
                else """{"stop_reason":"max_tokens","content":[{"type":"text","text":"partial"}],"usage":{"input_tokens":41,"output_tokens":512}}""",
                status = HttpStatusCode.OK, headers = jsonHeaders)
        }
        try {
            val native = AnthropicMessagesApi(LlmApiKeyProvider { "test" }, client = client)
            val metered = MeteredTextGenerationApi(native, "anthropic", sink = SpendSink { _, _ -> ambient++ })
            val entry = PlanningApiEntry("anthropic", "Claude", metered)
            val model = TextGenerationQueenModel(listOf(entry), "anthropic")
            assertEquals(1_000_000L, model.advisoryInputUpperBound)
            assertEquals(512, model.advisoryOutputLimit)
            val result = model.answerBounded("Question", 512)
            assertEquals("advice", result.text)
            assertEquals(37L, result.inputTokens)
            assertEquals(8L, result.outputTokens)
            val truncated = model.answerBounded("Question two", 512)
            assertEquals("", truncated.text)
            assertEquals(41L, truncated.inputTokens)
            assertEquals(512L, truncated.outputTokens)
            assertEquals(0, ambient)
            assertEquals(2, requests.size)
            requests.forEach {
                val body = Json.parseToJsonElement(it).jsonObject
                assertEquals("512", body.getValue("max_tokens").jsonPrimitive.content)
                assertNull(body["tools"])
                assertNull(body["system"])
            }
            assertFailsWith<IllegalArgumentException> { model.answerBounded("Too large", 513) }
            assertEquals(2, requests.size)
            assertNull(TextGenerationQueenModel(listOf(entry)).advisoryInputUpperBound)
            assertNull(AnthropicMessagesApi(LlmApiKeyProvider { "test" },
                baseUrl = "https://example.invalid/v1", client = client).advisoryInputUpperBound)
            assertNull(OpenAiResponsesApi(LlmApiKeyProvider { "test" }, client = client).advisoryInputUpperBound)
        } finally { client.close() }
    }

    /** One reserved question to [api] as the Source [id]: the answer, and what was sent for it. */
    private suspend fun reservedAnswer(id: String, api: TextGenerationApi) =
        TextGenerationQueenModel(listOf(PlanningApiEntry(id, id, api)), id).answerBounded("Question", 512)

    @Test
    fun reservedOpenAiCallCountsReasoningAndIsHeldToItsOwnModelAndAddress() = runTest {
        val requests = mutableListOf<String>()
        val key = LlmApiKeyProvider { "test" }
        val client = mockJsonClient { request ->
            requests += (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            respond(if (requests.size == 1)
                """{"status":"completed","output":[{"content":[{"type":"output_text","text":"advice"}]}],"usage":{"input_tokens":30,"output_tokens":90,"input_tokens_details":{"cached_tokens":4}}}"""
            else """{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[],"usage":{"input_tokens":31,"output_tokens":512}}""",
                HttpStatusCode.OK, jsonHeaders)
        }
        try {
            val api = OpenAiResponsesApi(key, "gpt-6-astra", client = client)
            assertEquals(922_000L, api.advisoryInputUpperBound)
            val answered = reservedAnswer("openai", api)
            assertEquals(listOf<Any?>("advice", 30L, 90L, 4L), listOf(answered.text, answered.inputTokens, answered.outputTokens, answered.cachedInputTokens))
            // Every token went on reasoning: no advice, but the whole of it is billed.
            val cut = reservedAnswer("openai", api)
            assertEquals(listOf<Any?>("", 31L, 512L), listOf(cut.text, cut.inputTokens, cut.outputTokens))
            requests.forEach {
                val body = Json.parseToJsonElement(it).jsonObject
                assertEquals("512", body.getValue("max_output_tokens").jsonPrimitive.content)
                assertEquals("low", body.getValue("reasoning").jsonObject.getValue("effort").jsonPrimitive.content)
            }
            assertEquals(2, requests.size)
            assertNull(OpenAiResponsesApi(key, "gpt-6-astra", "https://example.invalid/v1", client).advisoryInputUpperBound)
        } finally { client.close() }
    }

    @Test
    fun reservedXaiCallTurnsReasoningOffBecauseTheLimitDoesNotCoverIt() = runTest {
        val requests = mutableListOf<String>()
        val key = LlmApiKeyProvider { "test" }
        val client = mockJsonClient { request ->
            requests += (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            respond("""{"status":"completed","output":[{"content":[{"type":"output_text","text":"advice"}]}],"usage":{"input_tokens":30,"output_tokens":9,"input_tokens_details":{"cached_tokens":4}}}""",
                HttpStatusCode.OK, jsonHeaders)
        }
        try {
            val api = XaiResponsesApi(key, "grok-4.3", client = client)
            assertEquals(1_000_000L, api.advisoryInputUpperBound)
            val answered = reservedAnswer("xai", api)
            assertEquals(listOf<Any?>("advice", 30L, 9L, 4L), listOf(answered.text, answered.inputTokens, answered.outputTokens, answered.cachedInputTokens))
            val body = Json.parseToJsonElement(requests.single()).jsonObject
            assertEquals("512", body.getValue("max_output_tokens").jsonPrimitive.content)
            assertEquals("none", body.getValue("reasoning").jsonObject.getValue("effort").jsonPrimitive.content)
            // The other models cannot turn reasoning off, so what a call may cost has no ceiling to reserve.
            assertNull(XaiResponsesApi(key, client = client).advisoryInputUpperBound)
            assertNull(XaiResponsesApi(key, "grok-4.3", "https://example.invalid/v1", client).advisoryInputUpperBound)
        } finally { client.close() }
    }

    @Test
    fun reservedGeminiCallCountsThoughtsAsOutput() = runTest {
        val requests = mutableListOf<String>()
        val key = LlmApiKeyProvider { "test" }
        val client = mockJsonClient { request ->
            requests += (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            respond(if (requests.size == 1)
                """{"candidates":[{"content":{"parts":[{"text":"advice"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":20,"candidatesTokenCount":5,"thoughtsTokenCount":70}}"""
            else """{"candidates":[{"finishReason":"MAX_TOKENS"}],"usageMetadata":{"promptTokenCount":21,"thoughtsTokenCount":512}}""",
                HttpStatusCode.OK, jsonHeaders)
        }
        try {
            val api = GeminiGenerateContentApi(key, client = client)
            assertEquals(1_048_576L, api.advisoryInputUpperBound)
            val answered = reservedAnswer("gemini", api)
            assertEquals(listOf<Any?>("advice", 20L, 75L), listOf(answered.text, answered.inputTokens, answered.outputTokens))
            val cut = reservedAnswer("gemini", api)
            assertEquals(listOf<Any?>("", 21L, 512L), listOf(cut.text, cut.inputTokens, cut.outputTokens))
            val config = Json.parseToJsonElement(requests.first()).jsonObject.getValue("generationConfig").jsonObject
            assertEquals("512", config.getValue("maxOutputTokens").jsonPrimitive.content)
            assertEquals("low", config.getValue("thinkingConfig").jsonObject.getValue("thinkingLevel").jsonPrimitive.content)
            assertNull(GeminiGenerateContentApi(key, "gemini-2.5-flash", client = client).advisoryInputUpperBound)
        } finally { client.close() }
    }

    @Test
    fun reservedDeepSeekCallIsOneRequestWithThinkingOffAndNeverRepeatedWithoutTheLimit() = runTest {
        val requests = mutableListOf<String>()
        val key = LlmApiKeyProvider { "test" }
        val client = mockJsonClient { request ->
            requests += (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            respond(if (requests.size == 1)
                """{"choices":[{"message":{"content":"advice"},"finish_reason":"stop"}],"usage":{"prompt_tokens":10,"completion_tokens":3,"prompt_cache_hit_tokens":2}}"""
            else """{"choices":[{"message":{"content":null},"finish_reason":"length"}],"usage":{"prompt_tokens":11,"completion_tokens":512}}""",
                HttpStatusCode.OK, jsonHeaders)
        }
        fun api(address: String, wire: ThinkingWire = ThinkingWire.EffortOrSwitch) =
            OpenAiCompatibleChatApi(key, "deepseek-flash", address, thinkingWire = wire, client = client)
        try {
            val api = api("https://api.deepseek.com")
            assertEquals(1_000_000L, api.advisoryInputUpperBound)
            val answered = reservedAnswer("deepseek", api)
            assertEquals(listOf<Any?>("advice", 10L, 3L, 2L), listOf(answered.text, answered.inputTokens, answered.outputTokens, answered.cachedInputTokens))
            val cut = reservedAnswer("deepseek", api)
            assertEquals(listOf<Any?>("", 11L, 512L), listOf(cut.text, cut.inputTokens, cut.outputTokens))
            assertEquals(2, requests.size)
            requests.forEach {
                val body = Json.parseToJsonElement(it).jsonObject
                assertEquals("512", body.getValue("max_tokens").jsonPrimitive.content)
                assertEquals("disabled", body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            }
            assertNull(api("https://example.invalid").advisoryInputUpperBound)
            assertNull(api("https://api.deepseek.com", ThinkingWire.Effort).advisoryInputUpperBound)
        } finally { client.close() }
    }

    @Test
    fun everyReservableModelHasAPrice() {
        listOf("anthropic" to "claude-sonnet-5", "anthropic" to "claude-sonnet-5-5", "openai" to "gpt-6-astra",
            "gemini" to "gemini-3.8-flash", "deepseek" to "deepseek-flash").forEach { (id, model) ->
            assertNotNull(com.hereliesaz.geministrator.providers.ModelPriceTable.Default.priceFor(id, model), "$id/$model")
        }
    }

    @Test
    fun anthropicSendsApiKeyAndParsesText() = runTest {
        var apiKey: String? = null
        val client = mockJsonClient { request ->
            apiKey = request.headers["x-api-key"]
            respond(
                content = """{
                    "content":[{"type":"text","text":"architecture ready"}],
                    "usage":{"input_tokens":9,"output_tokens":4}
                }""".trimIndent(),
                status = HttpStatusCode.OK,
                headers = jsonHeaders,
            )
        }
        try {
            val result = AnthropicMessagesApi(
                apiKeyProvider = LlmApiKeyProvider { "anthropic-key" },
                client = client,
            ).generate("Design it")

            assertEquals("anthropic-key", apiKey)
            assertEquals("architecture ready", result.text)
            assertEquals(9L, result.inputTokens)
            assertEquals(4L, result.outputTokens)
        } finally {
            client.close()
        }
    }

    @Test
    fun geminiSendsApiKeyAndParsesText() = runTest {
        var apiKey: String? = null
        val client = mockJsonClient { request ->
            apiKey = request.headers["x-goog-api-key"]
            respond(
                content = """{
                    "candidates":[{"content":{"parts":[{"text":"verification notes"}]}}],
                    "usageMetadata":{"promptTokenCount":12,"candidatesTokenCount":6}
                }""".trimIndent(),
                status = HttpStatusCode.OK,
                headers = jsonHeaders,
            )
        }
        try {
            val result = GeminiGenerateContentApi(
                apiKeyProvider = LlmApiKeyProvider { "gemini-key" },
                client = client,
            ).generate("Verify it")

            assertEquals("gemini-key", apiKey)
            assertEquals("verification notes", result.text)
            assertEquals(12L, result.inputTokens)
            assertEquals(6L, result.outputTokens)
        } finally {
            client.close()
        }
    }

    @Test
    fun everyTextPartOfAnAnswerIsKept() = runTest {
        val bodies = listOf(
            """{"output":[{"type":"message","content":[{"type":"output_text","text":"one "},{"type":"output_text","text":"two"}]},{"type":"message","content":[{"type":"output_text","text":" three"}]}]}""",
            """{"content":[{"type":"text","text":"one "},{"type":"thinking","thinking":"hidden"},{"type":"text","text":"two"},{"type":"text","text":" three"}]}""",
            """{"candidates":[{"content":{"parts":[{"text":"hidden","thought":true},{"text":"one "},{"text":"two"},{"text":" three"}]}}]}""",
        )
        var index = 0
        val client = mockJsonClient { respond(bodies[index++], HttpStatusCode.OK, jsonHeaders) }
        val key = LlmApiKeyProvider { "test" }
        try {
            val apis = listOf(OpenAiResponsesApi(key, client = client), AnthropicMessagesApi(key, client = client), GeminiGenerateContentApi(key, client = client))
            apis.forEach { assertEquals("one two three", it.generate("Say it").text) }
        } finally {
            client.close()
        }
    }

    @Test
    fun providerHttpErrorPreservesStatusAndBody() = runTest {
        val client = mockJsonClient {
            respond(
                content = "{\"error\":{\"message\":\"quota exhausted\"}}",
                status = HttpStatusCode.TooManyRequests,
                headers = jsonHeaders,
            )
        }
        try {
            val failure = assertFailsWith<IllegalStateException> {
                OpenAiResponsesApi(
                    apiKeyProvider = LlmApiKeyProvider { "key" },
                    client = client,
                ).generate("hello")
            }
            assertContains(failure.message.orEmpty(), "HTTP 429")
            assertContains(failure.message.orEmpty(), "quota exhausted")
        } finally {
            client.close()
        }
    }

    private fun mockJsonClient(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): HttpClient = HttpClient(MockEngine(handler)) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }

    private companion object {
        val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    }
}

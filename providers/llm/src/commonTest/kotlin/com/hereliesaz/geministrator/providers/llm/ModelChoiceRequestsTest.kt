package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ListedModel
import com.hereliesaz.geministrator.ModelChoice
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.ThinkingAmount
import com.hereliesaz.geministrator.net.HttpStatusFailure
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The chosen model and amount of thinking, as each service is asked for them, and the models each lists. */
class ModelChoiceRequestsTest {
    private val opened = mutableListOf<HttpClient>()
    private val requests = mutableListOf<HttpRequestData>()
    private val key = LlmApiKeyProvider { "key" }

    @AfterTest
    fun close() = opened.forEach { it.close() }

    /** Answers each request with the next of [answers], the last one from then on. */
    private fun client(vararg answers: Pair<Int, String>): HttpClient = HttpClient(
        MockEngine { request ->
            val (status, body) = answers[minOf(requests.size, answers.lastIndex)]
            requests += request
            respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }.also { opened += it }

    private fun body(index: Int): JsonObject =
        Json.parseToJsonElement((requests[index].body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject

    private fun JsonObject.word(vararg path: String): String? =
        path.dropLast(1).fold(this as JsonObject?) { at, name -> at?.get(name)?.jsonObject }?.get(path.last())?.jsonPrimitive?.content

    private val openAiAnswer = 200 to """{"output":[{"type":"message","content":[{"type":"output_text","text":"ok"}]}]}"""
    private val claudeAnswer = 200 to """{"content":[{"type":"text","text":"ok"}]}"""
    private val geminiAnswer = 200 to """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"ok"}]}}]}"""
    private val chatAnswer = 200 to """{"choices":[{"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}"""

    @Test
    fun openAiIsToldTheEffort() = runTest {
        OpenAiResponsesApi(key, "m-1", client = client(openAiAnswer), thinking = ThinkingAmount.High).generate("q")
        assertEquals("m-1", body(0).word("model"))
        assertEquals("high", body(0).word("reasoning", "effort"))
    }

    @Test
    fun claudeIsToldTheEffortAndGivenRoomForItAndOffIsItsSwitch() = runTest {
        AnthropicMessagesApi(key, "m-1", client = client(claudeAnswer), thinking = ThinkingAmount.High).generate("q")
        assertEquals("high", body(0).word("output_config", "effort"))
        assertTrue(body(0).getValue("max_tokens").jsonPrimitive.int >= 32_000)
        AnthropicMessagesApi(key, "m-1", client = client(claudeAnswer), thinking = ThinkingAmount.Off).generate("q")
        assertEquals("disabled", body(1).word("thinking", "type"))
        assertNull(body(1)["output_config"])
    }

    @Test
    fun geminiCountsTokensForTheOldModelsAndNamesALevelForTheNew() = runTest {
        GeminiGenerateContentApi(key, "gemini-2.5-flash", client = client(geminiAnswer), thinking = ThinkingAmount.Off).generate("q")
        assertEquals("0", body(0).word("generationConfig", "thinkingConfig", "thinkingBudget"))
        GeminiGenerateContentApi(key, "gemini-3-x", client = client(geminiAnswer), thinking = ThinkingAmount.Low).generate("q")
        assertEquals("low", body(1).word("generationConfig", "thinkingConfig", "thinkingLevel"))
        assertNull(body(1).word("generationConfig", "thinkingConfig", "thinkingBudget"))
    }

    @Test
    fun eachCompatibleServiceIsToldItsOwnWay() = runTest {
        suspend fun ask(source: String, amount: ThinkingAmount?): JsonObject {
            OpenAiCompatibleChatApi(key, "m-1", "https://example.test/v1", client = client(chatAnswer), thinking = amount, thinkingWire = ThinkingWire.of(source)).generate("q")
            return body(requests.lastIndex)
        }
        assertEquals("low", ask(ProviderCatalog.GROQ_ID, ThinkingAmount.Low).word("reasoning_effort"))
        assertEquals("low", ask(ProviderCatalog.OPENROUTER_ID, ThinkingAmount.Low).word("reasoning", "effort"))
        assertEquals("disabled", ask(ProviderCatalog.DEEPSEEK_ID, ThinkingAmount.Off).word("thinking", "type"))
        assertEquals("disabled", ask(ProviderCatalog.ZAI_ID, ThinkingAmount.Off).word("thinking", "type"))
        val plain = ask(ProviderCatalog.GROQ_ID, null)
        assertTrue(listOf("reasoning_effort", "reasoning", "thinking").none { it in plain }, "nothing chosen, nothing sent")
    }

    @Test
    fun anAmountTheModelRefusesIsLeftOutSaidOnceAndNotAskedAgain() = runTest {
        var said = 0
        val api = OpenAiResponsesApi(
            key, "m-1", client = client(400 to """{"error":{"message":"Unsupported parameter: reasoning.effort"}}""", openAiAnswer),
            thinking = ThinkingAmount.Max, onThinkingRefused = { said++ },
        )
        assertEquals("ok", api.generate("q").text)
        api.generate("again")
        assertEquals(3, requests.size)
        assertEquals(1, said)
        assertNull(body(1)["reasoning"])
        assertNull(body(2)["reasoning"])
    }

    @Test
    fun anotherRefusalIsNotTakenForTheAmounts() = runTest {
        var said = 0
        val api = OpenAiResponsesApi(key, "m-1", client = client(400 to """{"error":{"message":"No such model"}}"""), thinking = ThinkingAmount.Max, onThinkingRefused = { said++ })
        assertFailsWith<IllegalStateException> { api.generate("q") }
        assertEquals(1, requests.size)
        assertEquals(0, said)
    }

    @Test
    fun aChangedChoiceIsUsedFromTheNextRunAndNotInsideOne() = runTest {
        var choice = ModelChoice("first")
        val http = client(openAiAnswer)
        val api = ChosenModelApi(ProviderCatalog.OPENAI_ID, { choice }) { OpenAiResponsesApi(key, it.model ?: "usual", client = http) }
        val run = api.pinned()
        assertSame(run, api.pinned(), "the same API while the choice stands")
        choice = ModelChoice("second")
        run.generate("q")
        api.generate("q")
        assertEquals(listOf("first", "second"), listOf(body(0).word("model"), body(1).word("model")))
        assertNotSame(run, api.pinned())
        choice = ModelChoice.AsItComes
        assertEquals("usual", api.modelId)
    }

    @Test
    fun theAppMayPickOnlyAModelThatCostsNoMoreAndOnlyWhenNoneWasChosen() {
        var choice = ModelChoice.AsItComes
        val api = ChosenModelApi(ProviderCatalog.XAI_ID, { choice }) { XaiResponsesApi(key, it.model ?: "grok-4.6") }
        assertEquals(listOf("grok-4.6", "grok-4.3"), api.choosableModels)
        assertEquals("grok-4.3", api.pinned("grok-4.3").modelId)
        assertEquals("grok-4.6", api.pinned("a-model-nobody-listed").modelId)
        assertEquals("grok-4.3", MeteredTextGenerationApi(api, ProviderCatalog.XAI_ID, sink = SpendSink { _, _ -> }).pinned("grok-4.3").modelId)
        choice = ModelChoice("grok-4.6")
        assertEquals(emptyList(), api.choosableModels)
        assertEquals("grok-4.6", api.pinned("grok-4.3").modelId)
    }

    @Test
    fun aMeteredApiStaysMeteredWhenItIsPinned() {
        val api = ChosenModelApi(ProviderCatalog.OPENAI_ID, { ModelChoice("m-1") }) { OpenAiResponsesApi(key, it.model ?: "usual") }
        val pinned = MeteredTextGenerationApi(api, ProviderCatalog.OPENAI_ID, sink = SpendSink { _, _ -> }).pinned()
        assertTrue(pinned is MeteredTextGenerationApi)
        assertEquals("m-1", pinned.modelId)
    }

    // --- the lists ---

    private fun lists(vararg answers: Pair<Int, String>) =
        HostedModelLists(client(*answers)) { mapOf(ProviderCatalog.OPENAI_ID to "sk-1", ProviderCatalog.ANTHROPIC_ID to "sk-2", ProviderCatalog.GEMINI_ID to "g-3", ProviderCatalog.OPENROUTER_ID to "or-4", ProviderCatalog.TOGETHER_ID to "t-5") }

    @Test
    fun aListLeavesOutModelsThatDoNotConverse() = runTest {
        val models = lists(200 to """{"data":[{"id":"gpt-x"},{"id":"text-embedding-3"},{"id":"whisper-1"},{"id":"gpt-image-2"}]}""").models(ProviderCatalog.OPENAI_ID)
        assertEquals(listOf(ListedModel("gpt-x")), models)
        assertEquals("https://api.openai.com/v1/models", requests.single().url.toString())
        assertEquals("Bearer sk-1", requests.single().headers[HttpHeaders.Authorization])
    }

    @Test
    fun claudesListIsReadToItsEndWithTheAmountsEachModelTakes() = runTest {
        val models = lists(
            200 to """{"data":[{"id":"b","display_name":"B","capabilities":{"effort":{"low":{"supported":true},"high":{"supported":true},"max":{"supported":false}},"thinking":{"types":{"disabled":{"supported":true}}}}}],"has_more":true,"last_id":"b"}""",
            200 to """{"data":[{"id":"a","display_name":"A"}],"has_more":false,"last_id":"a"}""",
        ).models(ProviderCatalog.ANTHROPIC_ID)
        assertEquals(listOf(ListedModel("a", "A"), ListedModel("b", "B", listOf("none", "low", "high"))), models)
        assertTrue("after_id=b" in requests[1].url.toString())
        assertEquals("sk-2", requests[1].headers["x-api-key"])
    }

    @Test
    fun geminisListKeepsWhatAnswersAndSendsItsKeyInAHeader() = runTest {
        val models = lists(
            200 to """{"models":[{"name":"models/gemini-x","displayName":"Gemini X","supportedGenerationMethods":["generateContent"],"thinking":true},
                {"name":"models/gemini-y","supportedGenerationMethods":["generateContent"]},{"name":"models/embedding-1","supportedGenerationMethods":["embedContent"]}]}""",
        ).models(ProviderCatalog.GEMINI_ID)
        assertEquals(listOf(ListedModel("gemini-x", "Gemini X"), ListedModel("gemini-y", thinking = emptyList())), models)
        assertTrue("g-3" !in requests.single().url.toString())
    }

    @Test
    fun aRoutersOwnWordsAndABareListAreRead() = runTest {
        val routed = lists(
            200 to """{"data":[{"id":"v/a","name":"A","reasoning":{"supported_efforts":["high","low"]},"architecture":{"output_modalities":["text"]}},
                {"id":"v/b","name":"B","supported_parameters":["tools"]},{"id":"v/c","architecture":{"output_modalities":["image"]}}]}""",
        ).models(ProviderCatalog.OPENROUTER_ID)
        assertEquals(listOf(ListedModel("v/a", "A", listOf("low", "high")), ListedModel("v/b", "B", emptyList())), routed)
        requests.clear()
        val bare = lists(200 to """[{"id":"v/chat","type":"chat"},{"id":"v/rank","type":"rerank"}]""").models(ProviderCatalog.TOGETHER_ID)
        assertEquals(listOf(ListedModel("v/chat")), bare)
    }

    @Test
    fun aRefusedListSaysSo() = runTest {
        val failure = assertFailsWith<HttpStatusFailure> { lists(401 to """{"error":"bad key"}""").models(ProviderCatalog.OPENAI_ID) }
        assertTrue("401" in failure.message.orEmpty())
    }
}

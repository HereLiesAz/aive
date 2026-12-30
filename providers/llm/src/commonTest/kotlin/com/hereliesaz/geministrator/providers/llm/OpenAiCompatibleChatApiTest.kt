package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.azphalt.InstalledStoreLlm
import com.hereliesaz.geministrator.azphalt.StoreLlmProviders
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import com.hereliesaz.geministrator.orchestration.cutOffReply
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertIs

class OpenAiCompatibleChatApiTest {
    @Test
    fun sendsBearerModelAndParsesUsage() = runTest {
        var authorization: String? = null
        var requestBody = ""
        var requestUrl = ""
        val client = HttpClient(MockEngine { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            requestBody = (request.body as TextContent).text
            requestUrl = request.url.toString()
            respond(
                content = """{
                    "choices":[{"message":{"role":"assistant","content":"hosted answer"}}],
                    "usage":{"prompt_tokens":21,"completion_tokens":8}
                }""".trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }

        try {
            val result = OpenAiCompatibleChatApi(
                apiKeyProvider = LlmApiKeyProvider { "provider-key" },
                model = "example/model",
                baseUrl = "https://example.test/v1/",
                extraHeaders = mapOf("X-Title" to "Aive"),
                client = client,
            ).generate("Do the work")

            assertEquals("Bearer provider-key", authorization)
            assertEquals("https://example.test/v1/chat/completions", requestUrl)
            assertContains(requestBody, "example/model")
            assertContains(requestBody, "Do the work")
            assertEquals("hosted answer", result.text)
            assertEquals(21L, result.inputTokens)
            assertEquals(8L, result.outputTokens)
        } finally {
            client.close()
        }
    }

    @Test
    fun rejectsTokenLimitTruncationInsteadOfAcceptingPartialText() = runTest {
        val client = HttpClient(MockEngine {
            respond(
                content = """{
                    "choices":[{
                      "message":{"role":"assistant","content":"partial answer"},
                      "finish_reason":"length"
                    }]
                }""".trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }

        try {
            val failure = assertFailsWith<IllegalStateException> {
                OpenAiCompatibleChatApi(
                    apiKeyProvider = LlmApiKeyProvider { "key" },
                    model = "model",
                    baseUrl = "https://example.test/v1",
                    client = client,
                ).generate("finish the task")
            }
            assertContains(failure.message.orEmpty(), "truncated")
            assertContains(failure.message.orEmpty(), "output-token limit")
            assertEquals("partial answer", failure.cutOffReply())
        } finally {
            client.close()
        }
    }

    @Test
    fun preservesProviderHttpFailure() = runTest {
        val client = HttpClient(MockEngine {
            respond(
                content = "{\"error\":{\"message\":\"model unavailable\"}}",
                status = HttpStatusCode.ServiceUnavailable,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }

        try {
            val failure = assertFailsWith<IllegalStateException> {
                OpenAiCompatibleChatApi(
                    apiKeyProvider = LlmApiKeyProvider { "key" },
                    model = "model",
                    baseUrl = "https://example.test/v1",
                    client = client,
                ).generate("hello")
            }
            assertContains(failure.message.orEmpty(), "HTTP 503")
            assertContains(failure.message.orEmpty(), "model unavailable")
        } finally {
            client.close()
        }
    }

    @Test
    fun refusesToSendAKeyOverPlainHttpToAPublicHostWhenGeneratingOrStreaming() = runTest {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests += 1
            respond(content = "{}", status = HttpStatusCode.OK)
        })
        val api = OpenAiCompatibleChatApi(
            apiKeyProvider = LlmApiKeyProvider { "secret-key" },
            model = "model",
            baseUrl = "http://api.example.com/v1",
            client = client,
        )

        try {
            listOf<suspend () -> Unit>(
                { api.generate("hello") },
                { api.stream("hello") {} },
            ).forEach { call ->
                val failure = assertFailsWith<IllegalArgumentException> { call() }
                assertContains(failure.message.orEmpty(), "plain HTTP")
            }
            assertEquals(0, requests)
        } finally {
            client.close()
        }
    }

    @Test
    fun hostedRegistryHasUniqueStableIds() {
        val entries = HostedLlmProviders.builtInEntries
        assertEquals(entries.size, entries.map { it.id }.toSet().size)
        assertEquals(21, entries.size)
        entries.forEach { spec ->
            check(spec.id.isNotBlank())
            check(spec.displayName.isNotBlank())
            check(spec.defaultModel.isNotBlank())
            check(spec.baseUrl.startsWith("https://"))
        }
    }

    @Test
    fun liquidIsAKeyedOpenAiCompatibleSource() {
        val liquid = HostedLlmProviders.entry(HostedLlmProviders.LIQUID_ID)!!
        assertEquals("https://api.liquid.ai/openai/v1", liquid.baseUrl)
        assertEquals("lfm3-1.7b", liquid.defaultModel)
        assertEquals(false, liquid.keyOptional)
        assertEquals(listOf("openai-chat"), liquid.protocols)
    }

    @Test
    fun anOnDeviceModelBecomesAProviderUntilRemoved() {
        com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlms.useSettings(MapSettings())
        com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlms.put(
            com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlm("com.example.lfm", "LFM3 1.7B", "/m/lfm.litertlm"),
        )
        val spec = HostedLlmProviders.entry("local:com.example.lfm")!!
        assertEquals(listOf(HostedLlmProviders.LOCAL_MODEL_PROTOCOL), spec.protocols)
        assertEquals("/m/lfm.litertlm", spec.baseUrl)
        assertEquals(true, spec.keyOptional)
        com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlms.remove("com.example.lfm")
        assertEquals(null, HostedLlmProviders.entry("local:com.example.lfm"))
        com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlms.useSettings(MapSettings())
    }

    @Test
    fun storeInstalledModelBecomesAHostedProviderUntilRemoved() {
        StoreLlmProviders.useSettings(MapSettings())
        val llm = InstalledStoreLlm(
            packageId = "com.hereliesaz.azphalt.llm.ovhcloud",
            version = "1.0.0",
            repositoryUrl = "https://azphalt.store",
            name = "OVHcloud (store)",
            baseUrl = "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1",
            defaultModel = "Qwen3-Coder-30B-A3B-Instruct",
            auth = "optional-bearer",
        )
        try {
            StoreLlmProviders.put(llm)
            val spec = HostedLlmProviders.entry(llm.providerId)!!
            assertEquals(llm.baseUrl, spec.baseUrl)
            // After every built-in; the keyless guest chats still come after it.
            val ids = HostedLlmProviders.entries.map { it.id }
            assertEquals(true, ids.indexOf(llm.providerId) >= HostedLlmProviders.builtInEntries.size)
            val providers = HostedLlmProviders.configured(mapOf(llm.providerId to ProviderCatalog.ANONYMOUS_CREDENTIAL))
            assertEquals(listOf(AgentProviderId(llm.providerId)), providers.map { it.id })
            StoreLlmProviders.remove(llm.packageId)
            assertNull(HostedLlmProviders.entry(llm.providerId))
            assertEquals(emptyList(), HostedLlmProviders.configured(mapOf(llm.providerId to "key")))
        } finally {
            StoreLlmProviders.useSettings(MapSettings())
        }
    }

    @Test
    fun storeMoyaiProtocolBuildsNativeAgentProviderInsteadOfChatProvider() {
        StoreLlmProviders.useSettings(MapSettings())
        val llm = InstalledStoreLlm(
            packageId = "com.hereliesaz.azphalt.llm.moyai",
            version = "1.0.0",
            repositoryUrl = "https://azphalt.store",
            name = "Moyai",
            baseUrl = "https://moyai.example",
            defaultModel = "",
            protocols = listOf("moyai-session"),
            auth = "none",
            keyLabel = "Moyai workspace password (optional)",
        )
        try {
            StoreLlmProviders.put(llm)
            val spec = HostedLlmProviders.entry(llm.providerId)!!
            assertEquals(listOf("moyai-session"), spec.protocols)
            assertIs<MoyaiProvider>(
                HostedLlmProviders.create(spec, ProviderCatalog.ANONYMOUS_CREDENTIAL),
            )
            assertFailsWith<IllegalArgumentException> {
                HostedLlmProviders.textApi(spec, ProviderCatalog.ANONYMOUS_CREDENTIAL)
            }
        } finally {
            StoreLlmProviders.useSettings(MapSettings())
        }
    }

    @Test
    fun keylessEndpointSendsNoAuthorization() = runTest {
        var sawAuthorization = true
        val client = HttpClient(MockEngine { request ->
            sawAuthorization = request.headers[HttpHeaders.Authorization] != null
            respond(
                content = """{"choices":[{"message":{"role":"assistant","content":"free answer"}}]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }

        try {
            val result = OpenAiCompatibleChatApi(
                apiKeyProvider = LlmApiKeyProvider { "" },
                model = "free/model",
                baseUrl = "https://example.test/v1",
                requireApiKey = false,
                client = client,
            ).generate("Plan")

            assertEquals(false, sawAuthorization)
            assertEquals("free answer", result.text)
        } finally {
            client.close()
        }
    }

    @Test
    fun anonymousCredentialOnlyBuildsKeylessProviders() {
        val kilo = HostedLlmProviders.entry(HostedLlmProviders.KILO_ID)!!
        val groq = HostedLlmProviders.entry(HostedLlmProviders.GROQ_ID)!!

        HostedLlmProviders.textApi(kilo, ProviderCatalog.ANONYMOUS_CREDENTIAL)
        assertFailsWith<IllegalArgumentException> {
            HostedLlmProviders.textApi(groq, ProviderCatalog.ANONYMOUS_CREDENTIAL)
        }
    }

    @Test
    fun cloudflareCredentialNeedsAccountAndToken() {
        val cloudflare = HostedLlmProviders.entry(HostedLlmProviders.CLOUDFLARE_ID)!!

        HostedLlmProviders.textApi(cloudflare, "abc123:token")
        // The account id becomes a URL path segment: nothing that can leave the segment is accepted.
        listOf("a/b:token", "../x:token", "a?x=1:token", "a%2Fb:token", "a#b:token", "a b:token", "a.b:token").forEach { bad ->
            assertFailsWith<IllegalArgumentException>(bad) { HostedLlmProviders.textApi(cloudflare, bad) }
        }
        assertFailsWith<IllegalArgumentException> { HostedLlmProviders.textApi(cloudflare, "token-only") }
        assertNull(
            HostedLlmProviders.configured(mapOf(HostedLlmProviders.CLOUDFLARE_ID to "token-only")).firstOrNull(),
        )
    }
}

/** Kilo's `kilo-auto/free` routes to reasoning models that can spend a small output cap before writing any text (seen 2026-12-15). */
class ReasoningRouteTest {
    private val spent = """{"id":"x","object":"chat.completion","model":"meta/muse-ember-1.1:free","provider":"Meta",
        "choices":[{"index":0,"finish_reason":"length","native_finish_reason":"max_output_tokens",
        "message":{"role":"assistant","content":null,"refusal":null,"reasoning":null,
        "reasoning_details":[{"type":"reasoning.encrypted","data":"abc"}]}}],"usage":{"prompt_tokens":15,"completion_tokens":20}}"""
    private val answered = """{"id":"y","object":"chat.completion","model":"meta/muse-ember-1.1:free",
        "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"ready","reasoning":"thinking it over"}}],
        "usage":{"prompt_tokens":15,"completion_tokens":109}}"""

    private fun api(bodies: MutableList<String>, sent: MutableList<String>): Pair<OpenAiCompatibleChatApi, HttpClient> {
        val client = HttpClient(MockEngine { request ->
            sent += (request.body as TextContent).text
            respond(bodies.removeAt(0), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        return OpenAiCompatibleChatApi(LlmApiKeyProvider { "" }, "kilo-auto/free", "https://kilo.test/api/gateway", requireApiKey = false, freeOfCharge = true, client = client) to client
    }

    @Test
    fun aCapSpentOnHiddenReasoningIsAskedAgainWithNoCapAndTheReasoningIsNotTheAnswer() = runTest {
        val sent = mutableListOf<String>()
        val (api, client) = api(mutableListOf(spent, answered), sent)
        try {
            val result = api.generateWithBudget("Reply with ready", 20)
            assertEquals("ready", result.text)
            assertEquals(2, sent.size)
            assertContains(sent[0], "max_tokens")
            assertEquals(false, "max_tokens" in sent[1])
        } finally {
            client.close()
        }
    }

    @Test
    fun anEmptyReplyWithNoCapToDropStillFailsAsBefore() = runTest {
        val sent = mutableListOf<String>()
        val (api, client) = api(mutableListOf(spent), sent)
        try {
            val e = assertFailsWith<SpentGenerationFailure> { api.generate("Reply with ready") }
            assertContains(e.message.orEmpty(), "did not contain assistant text")
            assertEquals(1, sent.size)
        } finally {
            client.close()
        }
    }
}

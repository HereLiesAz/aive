package com.hereliesaz.geministrator.providers.llm

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.request.HttpRequestData
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SharedHttpClientTest {
    @Test
    fun hostedApisShareOneClientInsteadOfBuildingAndLeakingOnePerCall() {
        assertSame(sharedLlmHttpClient(), sharedLlmHttpClient())
    }

    /** The timeouts the engine is handed for a request: what OkHttp turns into its read timeout. */
    private fun HttpRequestData.timeouts(): HttpTimeoutConfig? = getCapabilityOrNull(HttpTimeoutCapability)

    @Test
    fun theSharedClientDoesNotLeaveTheSocketTimeoutToTheEngine() = runTest {
        var seen: HttpTimeoutConfig? = null
        val engine = MockEngine { request ->
            seen = request.timeouts()
            respond("{}", HttpStatusCode.OK)
        }
        HttpClient(engine) { configureLlmClient() }.use { it.get("https://example.test/v1/chat/completions").bodyAsText() }
        val socket = assertNotNull(seen?.socketTimeoutMillis, "unset, OkHttp cuts a slow free model off after its own 10 s")
        assertTrue(socket >= 300_000L, "socket timeout was $socket ms")
    }

    @Test
    fun aStreamIsNotCutOffAfterTheEnginesDefaultReadTimeout() = runTest {
        var seen: HttpTimeoutConfig? = null
        val engine = MockEngine { request ->
            seen = request.timeouts()
            respond("data: [DONE]\n\n", HttpStatusCode.OK)
        }
        HttpClient(engine) { configureLlmClient() }.use { client ->
            client.postServerSentEvents("https://example.test/v1/chat/completions", "stream", configure = {}, onEvent = { _, _ -> })
        }
        val socket = assertNotNull(seen?.socketTimeoutMillis, "a stream's socket timeout must be set explicitly")
        assertTrue(socket >= 300_000L, "socket timeout was $socket ms")
    }
}

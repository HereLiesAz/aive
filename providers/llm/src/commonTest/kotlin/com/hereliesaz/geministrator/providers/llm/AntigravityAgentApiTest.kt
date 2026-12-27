package com.hereliesaz.geministrator.providers.llm

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AntigravityAgentApiTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    private fun api(end: String, seen: MutableList<String> = mutableListOf()) = AntigravityAgentApi(
        apiKeyProvider = { "k" },
        baseUrl = "https://example.test/v1beta",
        client = HttpClient(
            MockEngine { request ->
                seen += "${request.method.value} ${request.url.encodedPath} ${request.headers["x-goog-api-key"]}"
                respond(if (request.method == HttpMethod.Post) """{"id":"abc","status":"in_progress"}""" else end, headers = json)
            },
        ),
        pollMillis = 1,
    )

    @Test
    fun aTaskIsStartedReadUntilItEndsAndItsTextReturned() = runTest {
        val seen = mutableListOf<String>()
        val result = api(
            """{"id":"abc","status":"completed","steps":[{"type":"thought"},{"type":"model_output","content":[{"type":"text","text":"done"}]}],"usage":{"total_input_tokens":3,"total_output_tokens":2}}""",
            seen,
        ).generate("do it")
        assertEquals("done", result.text)
        assertEquals(3, result.inputTokens)
        assertEquals(listOf("POST /v1beta/interactions k", "GET /v1beta/interactions/abc k"), seen)
    }

    @Test
    fun aFailedTaskIsAFailure() = runTest {
        assertFailsWith<IllegalStateException> { api("""{"id":"abc","status":"failed"}""").generate("do it") }
    }
}

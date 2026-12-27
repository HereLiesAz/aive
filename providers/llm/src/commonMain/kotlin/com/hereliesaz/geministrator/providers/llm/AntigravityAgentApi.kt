package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.net.HttpStatusFailure
import com.hereliesaz.geministrator.net.boundedText
import com.hereliesaz.geministrator.net.parseRetryAfterMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Google's Antigravity agent in a fresh cloud sandbox, through the Gemini API's Interactions service: one task is started in the
 * background and read until it ends. It takes the keeper's Gemini key. This is not the Antigravity app's "Remote Agents", which have no
 * programmatic route. Shapes follow https://aistudio.google.com/docs/antigravity-agent as read on 2026-12-27; NOT run against the service.
 */
class AntigravityAgentApi(
    private val apiKeyProvider: LlmApiKeyProvider,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    client: HttpClient = sharedLlmHttpClient(),
    private val pollMillis: Long = 5_000L,
    /** How many reads before the task is given up on: 30 minutes at the default pace. */
    private val maxPolls: Int = 360,
) : TextGenerationApi {
    private val client = client.config { followRedirects = false }

    override val modelId: String = AGENT

    override suspend fun generate(prompt: String): TextGenerationResult {
        val key = apiKeyProvider.getApiKey().trim().takeIf(String::isNotEmpty)
            ?: error("Gemini API key is not configured: the Antigravity agent uses it. Add it under Sources, Gemini.")
        val body = buildJsonObject {
            put("agent", AGENT)
            put("input", prompt)
            put("environment", "remote")
            put("background", true)
        }
        var seen = client.postJson("$baseUrl/interactions", body, "start the Antigravity agent") { authorize(key) }
        val id = seen.text("id")?.takeIf { it.matches(ID) } ?: error("The Antigravity agent did not say which task it started")
        var polls = 0
        try {
            while (seen.text("status") == "in_progress") {
                check(polls++ < maxPolls) { "The Antigravity agent did not finish in time" }
                delay(pollMillis)
                seen = read(id, key)
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { cancel(id, key) }
            throw cancelled
        } catch (failure: Exception) {
            // A dropped connection too: nothing will read the task, so it is stopped.
            cancel(id, key)
            throw failure
        }
        return result(seen)
    }

    private suspend fun read(id: String, key: String): JsonObject {
        val response = client.get("$baseUrl/interactions/$id") { authorize(key) }
        val text = response.boundedText(JSON_RESPONSE_MAX_BYTES)
        if (response.status.value !in 200..299) {
            throw HttpStatusFailure(
                status = response.status.value,
                message = "Unable to read the Antigravity agent: HTTP ${response.status.value}: ${text.redactSecrets().take(800)}",
                retryAfterMillis = parseRetryAfterMillis(response.headers[HttpHeaders.RetryAfter]),
            )
        }
        return streamJson.parseToJsonElement(text) as? JsonObject ?: error("The Antigravity agent's answer was not a JSON object")
    }

    /** Stops a task nothing will read, so it does not go on spending quota. A failure to stop it changes nothing for the caller. */
    private suspend fun cancel(id: String, key: String) {
        runCatching { client.postJson("$baseUrl/interactions/$id:cancel", JsonObject(emptyMap()), "stop the Antigravity agent") { authorize(key) } }
    }

    private fun io.ktor.client.request.HttpRequestBuilder.authorize(key: String) {
        header("x-goog-api-key", key)
        header("Api-Revision", API_REVISION)
    }

    private fun result(interaction: JsonObject): TextGenerationResult {
        when (val status = interaction.text("status")) {
            "completed" -> Unit
            "incomplete" -> error("The Antigravity agent's response was truncated at the token limit; output is incomplete")
            else -> error("The Antigravity agent ended as ${status ?: "unknown"}")
        }
        val text = interaction.list("steps")
            .filter { it.text("type") == "model_output" }
            .flatMap { it.list("content") }
            .filter { it.text("type") == "text" }
            .joinToString("") { it.text("text").orEmpty() }
            .takeIf { it.isNotBlank() } ?: error("The Antigravity agent finished without any text")
        val usage = interaction["usage"] as? JsonObject
        return TextGenerationResult(
            text = text,
            inputTokens = usage?.number("total_input_tokens"),
            outputTokens = usage?.number("total_output_tokens"),
            cachedInputTokens = usage?.number("total_cached_tokens"),
        )
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.number(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.list(name: String): List<JsonObject> = (this[name] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    private companion object {
        const val AGENT = "antigravity-preview-09-2026"
        const val API_REVISION = "2026-05-20"

        /** A task id goes into the path, so it may not carry a separator. */
        val ID = Regex("[A-Za-z0-9_\\-]+")
    }
}

package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.NativeStreamFormat
import com.hereliesaz.geministrator.PromptImages
import com.hereliesaz.geministrator.PromptImage
import com.hereliesaz.geministrator.ThinkingAmount
import com.hereliesaz.geministrator.net.boundedBodyText
import com.hereliesaz.geministrator.net.HttpStatusFailure
import com.hereliesaz.geministrator.net.parseRetryAfterMillis
import com.hereliesaz.geministrator.net.CleartextPolicy
import com.hereliesaz.geministrator.providers.PromptCacheCapabilities
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.concurrent.Volatile

/**
 * Generic transport for hosted services that expose OpenAI Chat Completions semantics.
 *
 * This intentionally implements only the common text-generation subset Aive needs for a
 * governed one-shot [TextLlmProvider]. Provider-specific features remain behind native adapters.
 * A response finished because of an output-token limit (`finish_reason: "length"`) is rejected:
 * partial text must never be promoted to a completed workflow result.
 */
class OpenAiCompatibleChatApi(
    private val apiKeyProvider: LlmApiKeyProvider,
    private val model: String,
    baseUrl: String,
    private val extraHeaders: Map<String, String> = emptyMap(),
    /** False for keyless free endpoints: a blank key then sends no Authorization header. */
    private val requireApiKey: Boolean = true,
    /** The most output tokens a plan may ask this service for (its model's documented cap); see [PlanOutputBudget]. */
    private val maxOutputTokenCap: Int = PlanOutputBudget.COMPATIBLE_CAP,
    /** True for a keyless endpoint used anonymously: it cannot bill, so its usage costs nothing. */
    private val freeOfCharge: Boolean = false,
    client: HttpClient = sharedLlmHttpClient(),
    /** How much to think; null leaves it to the service, the way every request was sent before there was a choice. */
    thinking: ThinkingAmount? = null,
    /** How this service takes [thinking]. */
    private val thinkingWire: ThinkingWire = ThinkingWire.Effort,
    /** Called when the service turned [thinking] down and the request went without it. */
    onThinkingRefused: () -> Unit = {},
    /** What carries a streamed answer; only streams have a choice. */
    private val streamTransport: HostedStreamTransport = HOSTED_STREAM_TRANSPORT,
) : ToolCallingTextGenerationApi {
    private val baseUrl = baseUrl.trimEnd('/')
    private val client = client.config { followRedirects = false }
    private val thinking = ThinkingOption(thinking, THINKING_REFUSAL, onThinkingRefused)

    /**
     * Services that cache prompt prefixes do so automatically. Cache hits are read from
     * `prompt_tokens_details.cached_tokens` (DeepSeek: `prompt_cache_hit_tokens`) and reported only
     * when the response carries one.
     */
    override val promptCaching: PromptCacheCapabilities get() = IMPLICIT_PREFIX_CACHING

    override val outputTokenCap: Int get() = maxOutputTokenCap

    override val modelId: String get() = model

    override val billsPerToken: Boolean get() = !freeOfCharge

    init {
        require(model.isNotBlank()) { "model must not be blank" }
        require(this.baseUrl.startsWith("https://") || this.baseUrl.startsWith("http://")) {
            "baseUrl must be an absolute HTTP(S) URL"
        }
    }

    /** The key to send, checked to be present (when required) and safe to send to [baseUrl]. */
    private suspend fun sendableApiKey(): String {
        val apiKey = apiKeyProvider.getApiKey().trim()
        require(apiKey.isNotEmpty() || !requireApiKey) { "API key is not configured" }
        require(apiKey.isEmpty() || CleartextPolicy.allowsSecret(baseUrl)) {
            "Refusing to send an API key over plain HTTP to a public host; use an https:// base URL"
        }
        return apiKey
    }

    override suspend fun converse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
    ): ToolTurn {
        val apiKey = sendableApiKey()
        val body = CompatibleToolWire.request(model, prompt, tools, rounds, allowTools)
            .withImages(ImageWire.Chat, PromptImages.inPrompt(prompt))
        val response = thinking.ask { amount ->
            client.postJson("$baseUrl/chat/completions", body.with(thinkingWire.fields(amount)), "generate compatible chat response") {
                if (apiKey.isNotEmpty()) header(HttpHeaders.Authorization, "Bearer $apiKey")
                extraHeaders.forEach { (name, value) -> header(name, value) }
            }
        }
        return CompatibleToolWire.turn(response)
    }

    /** False once this service has shown that it will not stream a turn that offers tools. */
    @Volatile
    private var streamsTools = true

    override val streamsToolTurns: Boolean get() = streamsTools

    /**
     * Streams over Kotlin's client whatever [streamTransport] says: the native one reads only reasoning and text. Some servers
     * take tools only without streaming, so a refused stream is asked again whole.
     */
    override suspend fun streamConverse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
        cached: CacheablePrompt?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): ToolTurn {
        if (!streamsTools) return converse(prompt, tools, rounds, allowTools)
        val apiKey = sendableApiKey()
        val body = CompatibleToolWire.request(model, prompt, tools, rounds, allowTools)
            .withImages(ImageWire.Chat, PromptImages.inPrompt(prompt))
        val chunks = onChunk.cappedOutput("Compatible chat")
        val response = try {
            withReasoningFallback(requestUsage, { requestUsage = false }) { usageOption ->
                thinking.ask { amount ->
                    val streamed = buildMap<String, JsonElement> {
                        put("stream", JsonPrimitive(true))
                        if (usageOption) put("stream_options", JsonObject(mapOf("include_usage" to JsonPrimitive(true))))
                    }
                    val asked = body.with(thinkingWire.fields(amount)).with(streamed)
                    client.streamToolTurn("$baseUrl/chat/completions", asked, "stream compatible chat response", CompatibleTurnAssembler(chunks)) {
                        if (apiKey.isNotEmpty()) header(HttpHeaders.Authorization, "Bearer $apiKey")
                        extraHeaders.forEach { (name, value) -> header(name, value) }
                    }
                }
            }
        } catch (refused: StreamRejected) {
            // Some services do not take a message of the user's after tool results: memory's note is given up before the turn is.
            if (refused.status in NOTE_REFUSALS && rounds.any { it.note.isNotEmpty() }) {
                return streamConverse(prompt, tools, rounds.map { it.copy(note = "") }, allowTools, cached, onChunk)
            }
            val aboutStreaming = refused.body.contains("stream", ignoreCase = true)
            if (refused.status !in STREAM_REFUSALS && !(refused.status == 500 && aboutStreaming)) throw refused
            return converse(prompt, tools, rounds, allowTools).also { if (aboutStreaming) streamsTools = false }
        }
        return CompatibleToolWire.turn(response)
    }

    private suspend fun postChat(apiKey: String, prompt: String, maxOutputTokens: Int?, amount: ThinkingAmount?, images: List<PromptImage>) = client.post("$baseUrl/chat/completions") {
        if (apiKey.isNotEmpty()) header(HttpHeaders.Authorization, "Bearer $apiKey")
        extraHeaders.forEach { (name, value) -> header(name, value) }
        contentType(ContentType.Application.Json)
        setPromptBody(
            ImageWire.Chat, prompt,
            CompatibleChatRequest(
                model = model,
                messages = listOf(CompatibleChatMessage(role = "user", content = prompt)),
                maxTokens = maxOutputTokens,
            ).with(thinkingWire.fields(amount)),
            images,
        )
    }

    private companion object {
        const val GATEWAY_RETRIES = 2
        const val GATEWAY_HICCUP = "Provider returned error"
        val NOTE_REFUSALS = setOf(400, 422)
        /** How a request to stream a turn with tools may be turned down by a service that takes it whole. */
        val STREAM_REFUSALS = setOf(400, 404, 405, 415, 422, 501)
        /** How these services turn back a picture sent to a model that reads only words; asked again without it. */
        val PICTURE_REFUSALS = setOf(400, 404, 415, 422)
        val THINKING_REFUSAL = Regex("effort|reasoning|thinking", RegexOption.IGNORE_CASE)
    }

    override suspend fun generate(prompt: String): TextGenerationResult = generate(prompt, maxOutputTokens = null)

    override suspend fun generateWithBudget(prompt: String, maxOutputTokens: Int): TextGenerationResult =
        generate(prompt, maxOutputTokens = minOf(maxOutputTokens, maxOutputTokenCap))

    // DeepSeek's documented context length. With thinking off, max_tokens is all it can write and completion_tokens all it bills as output.
    // https://api-docs.deepseek.com/quick_start/pricing, https://api-docs.deepseek.com/guides/thinking_mode
    // Only this model on DeepSeek's own address: other services behind this protocol state no such limit.
    override val advisoryInputUpperBound: Long? get() =
        1_000_000L.takeIf { model == "deepseek-flash" && baseUrl == "https://api.deepseek.com" && thinkingWire == ThinkingWire.EffortOrSwitch }

    /** One request: never asked again, with a picture, with thinking or without the limit. */
    override suspend fun generateRunAccounted(prompt: String, maxOutputTokens: Int): TextGenerationResult {
        require(advisoryInputUpperBound != null && maxOutputTokens in 1..minOf(outputTokenCap, 512))
        val response = postChat(sendableApiKey(), prompt, maxOutputTokens, ThinkingAmount.Off, emptyList())
        if (response.status.value !in 200..299) {
            throw HttpStatusFailure(
                status = response.status.value,
                message = "Unable to generate compatible chat response: HTTP ${response.status.value}: " +
                    response.boundedBodyText().redactSecrets().take(800),
                retryAfterMillis = parseRetryAfterMillis(response.headers[HttpHeaders.RetryAfter]),
            )
        }
        val payload = response.body<CompatibleChatResponse>()
        return payload.answer(payload.choices.firstOrNull { !it.message?.content?.trim().isNullOrEmpty() })
    }

    /** [choice] as a whole answer with what was billed for it; without text, or cut off, a failure that carries the same. */
    private fun CompatibleChatResponse.answer(choice: CompatibleChatChoice?): TextGenerationResult {
        if (choice == null) throw SpentGenerationFailure(
            "Compatible chat response did not contain assistant text", null,
            usage?.promptTokens, usage?.completionTokens, usage?.cachedTokens(),
        )
        val text = requireNotNull(choice.message).content!!.trim()
        requireCompleteFinishReason(choice.finishReason, usage, text)
        return TextGenerationResult(
            text = text,
            inputTokens = usage?.promptTokens,
            outputTokens = usage?.completionTokens,
            cachedInputTokens = usage?.cachedTokens(),
        )
    }

    private suspend fun generate(prompt: String, maxOutputTokens: Int?): TextGenerationResult =
        thinking.ask { amount -> generateOnce(prompt, maxOutputTokens, amount) }

    private suspend fun generateOnce(prompt: String, maxOutputTokens: Int?, amount: ThinkingAmount?): TextGenerationResult {
        val apiKey = sendableApiKey()

        // A routing gateway (Kilo's kilo-auto/free, OpenRouter) hands each request to whichever upstream is free, and now and
        // then that upstream refuses it ("Provider returned error", often HTTP 400) though the same request succeeds a moment
        // later on another one. Asking again is the answer, twice at most; any other failure is final at once.
        var attempt = 0
        var failedBody = ""
        var images = PromptImages.inPrompt(prompt)
        var response = postChat(apiKey, prompt, maxOutputTokens, amount, images)
        if (images.isNotEmpty() && response.status.value in PICTURE_REFUSALS) {
            images = emptyList()
            response = postChat(apiKey, prompt, maxOutputTokens, amount, images)
        }
        while (response.status.value !in 200..299) {
            failedBody = response.boundedBodyText().redactSecrets().take(800)
            if (attempt >= GATEWAY_RETRIES || !failedBody.contains(GATEWAY_HICCUP)) break
            attempt++
            kotlinx.coroutines.delay(800L * attempt)
            response = postChat(apiKey, prompt, maxOutputTokens, amount, images)
        }

        if (response.status.value !in 200..299) {
            val responseBody = failedBody
            throw HttpStatusFailure(
                status = response.status.value,
                message = "Unable to generate compatible chat response: HTTP ${response.status.value}" +
                    responseBody.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty() +
                    // Said in the text too, so the cooldown (which sees only the message) waits as long as the provider asked.
                    (response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let { " (retry-after ${it}s)" }.orEmpty()),
                retryAfterMillis = parseRetryAfterMillis(response.headers[HttpHeaders.RetryAfter]),
            )
        }

        val payload = response.body<CompatibleChatResponse>()
        val withText = payload.choices.firstOrNull { !it.message?.content?.trim().isNullOrEmpty() }
        // A reasoning route (Kilo's kilo-auto/free, among others) can spend the whole output cap on hidden reasoning and answer with
        // content:null and finish_reason "length". Asking once more with no cap is the answer; its reasoning is never shown as the answer.
        if (withText == null && maxOutputTokens != null && payload.choices.any { it.finishReason.equals("length", ignoreCase = true) }) {
            return generateOnce(prompt, maxOutputTokens = null, amount)
        }
        return payload.answer(withText)
    }

    /** Asks for a final usage chunk until an endpoint refuses `stream_options` once. */
    private var requestUsage = true

    /**
     * Streams Chat Completions. There is no common switch for reasoning across these services, so
     * one is sent only when the keeper chose an amount ([ThinkingWire]); reasoning that arrives is read from `reasoning_content` (DeepSeek, Kimi and
     * others), `reasoning` (OpenRouter, Groq) or inline `<think>` spans.
     */
    override suspend fun stream(prompt: String, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult {
        val apiKey = sendableApiKey()
        return withReasoningFallback(requestUsage, { requestUsage = false }) { usageOption ->
            thinking.ask { amount -> streamOnce(apiKey, prompt, usageOption, amount, onChunk) }
        }
    }

    /** [send] with [images], and once more without them when the service turns the pictures down. */
    private suspend fun <T> sendWithPictures(images: List<PromptImage>, send: suspend (List<PromptImage>) -> T): T = try {
        send(images)
    } catch (refused: StreamRejected) {
        if (images.isEmpty() || refused.status !in PICTURE_REFUSALS) throw refused
        send(emptyList())
    }

    private suspend fun streamOnce(
        apiKey: String,
        prompt: String,
        usageOption: Boolean,
        amount: ThinkingAmount?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): TextGenerationResult {
        val url = "$baseUrl/chat/completions"
        val operation = "stream compatible chat response"
        val request = CompatibleChatRequest(
            model = model,
            messages = listOf(CompatibleChatMessage(role = "user", content = prompt)),
            stream = true,
            streamOptions = if (usageOption) CompatibleStreamOptions(includeUsage = true) else null,
        ).with(thinkingWire.fields(amount))
        if (streamTransport == HostedStreamTransport.Native) {
            val headers = buildMap {
                if (apiKey.isNotEmpty()) put(HttpHeaders.Authorization, "Bearer $apiKey")
                putAll(extraHeaders)
            }
            return sendWithPictures(PromptImages.inPrompt(prompt)) { images ->
                streamNatively(NativeStreamFormat.Chat, url, operation, headers, promptBodyBytes(ImageWire.Chat, prompt, request, images), onChunk)
            }
        }
        val onChunk = onChunk.cappedOutput("Compatible chat")
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val splitter = ThinkTagSplitter()
        var usage: CompatibleChatUsage? = null
        var finishReason: String? = null
        var done = false
        suspend fun deliver(chunks: List<TextGenerationChunk>) = chunks.forEach { chunk ->
            when (chunk) {
                is TextGenerationChunk.Thinking -> reasoning.append(chunk.text)
                is TextGenerationChunk.Text -> text.append(chunk.text)
            }
            onChunk(chunk)
        }
        suspend fun send(images: List<PromptImage>) = client.postServerSentEvents(
            url = url,
            operation = operation,
            configure = {
                if (apiKey.isNotEmpty()) header(HttpHeaders.Authorization, "Bearer $apiKey")
                extraHeaders.forEach { (name, value) -> header(name, value) }
                contentType(ContentType.Application.Json)
                setPromptBody(ImageWire.Chat, prompt, request, images)
            },
        ) { _, data ->
            if (data.trim() == "[DONE]") {
                done = true
                return@postServerSentEvents
            }
            val chunk = streamJson.decodeFromString<CompatibleChatStreamChunk>(data)
            chunk.error?.let { error("Compatible chat stream error: ${it.message ?: data.take(300)}") }
            chunk.usage?.let { usage = it }
            chunk.choices.forEach { choice ->
                choice.finishReason?.let { finishReason = it }
                val delta = choice.delta ?: return@forEach
                val thought = delta.reasoningContent ?: (delta.reasoning as? JsonPrimitive)?.takeIf { it.isString }?.content
                thought?.takeIf(String::isNotEmpty)?.let { deliver(listOf(TextGenerationChunk.Thinking(it))) }
                delta.content?.takeIf(String::isNotEmpty)?.let { deliver(splitter.accept(it)) }
            }
        }
        sendWithPictures(PromptImages.inPrompt(prompt)) { images -> send(images) }
        deliver(splitter.finish())
        requireStreamTerminated(done || finishReason != null, "Compatible chat")
        requireCompleteFinishReason(finishReason, usage, text.toString())
        if (text.isBlank()) {
            throw SpentGenerationFailure(
                "Compatible chat response did not contain assistant text", null,
                usage?.promptTokens, usage?.completionTokens, usage?.cachedTokens(),
            )
        }
        return TextGenerationResult(
            text = text.toString().trim(),
            inputTokens = usage?.promptTokens,
            outputTokens = usage?.completionTokens,
            thinking = reasoning.toString().trim().ifEmpty { null },
            cachedInputTokens = usage?.cachedTokens(),
        )
    }
}


private fun requireCompleteFinishReason(finishReason: String?, usage: CompatibleChatUsage?, answered: String) {
    if (finishReason.equals("length", ignoreCase = true)) {
        // Still the bare-error type in effect (it is an IllegalStateException): what the provider billed rides on it.
        throw SpentGenerationFailure(
            "Compatible chat response was truncated because the provider reached its output-token limit", null,
            usage?.promptTokens, usage?.completionTokens, usage?.cachedTokens(), partialText = answered,
        )
    }
}

@Serializable
private data class CompatibleChatRequest(
    val model: String,
    val messages: List<CompatibleChatMessage>,
    val stream: Boolean? = null,
    @SerialName("stream_options") val streamOptions: CompatibleStreamOptions? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    @SerialName("reasoning_effort") val reasoningEffort: JsonElement? = null,
    val reasoning: JsonElement? = null,
    val thinking: JsonElement? = null,
)

/** The request with a [ThinkingWire]'s fields. */
private fun CompatibleChatRequest.with(fields: Map<String, JsonElement>): CompatibleChatRequest =
    if (fields.isEmpty()) this
    else copy(reasoningEffort = fields["reasoning_effort"], reasoning = fields["reasoning"], thinking = fields["thinking"])

@Serializable
private data class CompatibleStreamOptions(@SerialName("include_usage") val includeUsage: Boolean)

@Serializable
private data class CompatibleChatStreamChunk(
    val choices: List<CompatibleChatStreamChoice> = emptyList(),
    val usage: CompatibleChatUsage? = null,
    val error: CompatibleChatError? = null,
)

@Serializable
private data class CompatibleChatStreamChoice(
    val delta: CompatibleChatDelta? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
private data class CompatibleChatDelta(
    val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    val reasoning: JsonElement? = null,
)

@Serializable
private data class CompatibleChatError(val message: String? = null)

@Serializable
private data class CompatibleChatMessage(
    val role: String,
    val content: String,
)

@Serializable
private data class CompatibleChatResponse(
    val choices: List<CompatibleChatChoice> = emptyList(),
    val usage: CompatibleChatUsage? = null,
)

@Serializable
private data class CompatibleChatChoice(
    val message: CompatibleChatResponseMessage? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
private data class CompatibleChatResponseMessage(
    val content: String? = null,
)

@Serializable
private data class CompatibleChatUsage(
    @SerialName("prompt_tokens") val promptTokens: Long? = null,
    @SerialName("completion_tokens") val completionTokens: Long? = null,
    @SerialName("prompt_tokens_details") val promptTokensDetails: CompatiblePromptTokensDetails? = null,
    /** DeepSeek's count of prompt tokens served from its context cache. */
    @SerialName("prompt_cache_hit_tokens") val promptCacheHitTokens: Long? = null,
)

@Serializable
private data class CompatiblePromptTokensDetails(@SerialName("cached_tokens") val cachedTokens: Long? = null)

private fun CompatibleChatUsage.cachedTokens(): Long? = promptTokensDetails?.cachedTokens ?: promptCacheHitTokens

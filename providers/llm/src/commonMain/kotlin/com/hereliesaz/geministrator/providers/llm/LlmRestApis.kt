package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.NativeStreamFormat
import com.hereliesaz.geministrator.PromptImages
import com.hereliesaz.geministrator.ThinkingAmount
import com.hereliesaz.geministrator.net.boundedBodyText
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.hereliesaz.geministrator.net.HttpStatusFailure
import com.hereliesaz.geministrator.net.parseRetryAfterMillis
import com.hereliesaz.geministrator.domain.PromptReusePolicy
import com.hereliesaz.geministrator.providers.PromptCacheCapabilities
import com.hereliesaz.geministrator.providers.PromptCacheMode
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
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
import kotlinx.serialization.json.encodeToJsonElement

fun interface LlmApiKeyProvider {
    suspend fun getApiKey(): String
}

data class TextGenerationResult(
    val text: String,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    /** The model's visible reasoning, when the API returned any. */
    val thinking: String? = null,
    /**
     * Of [inputTokens], how many the provider served from its prompt cache; null when the response
     * did not say. [inputTokens] always counts the whole prompt, cached or not.
     */
    val cachedInputTokens: Long? = null,
) {
    /** [cachedInputTokens] over [inputTokens], normalized 0f..1f; null when either is unknown. */
    val cacheHitFraction: Float?
        get() {
            val cached = cachedInputTokens ?: return null
            val total = inputTokens?.takeIf { it > 0 } ?: return null
            return (cached.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
        }
}

/**
 * A prompt in two ordered regions: [stablePrefix], expected to repeat across calls (role
 * instructions, standing context), then [dynamicSuffix], the volatile rest. [text] is the whole
 * prompt with the prefix first, which is all an API without cache controls needs; one with explicit
 * breakpoints marks the end of the prefix when [reusePolicy] asks for reuse.
 */
data class CacheablePrompt(
    val stablePrefix: String = "",
    val dynamicSuffix: String,
    val reusePolicy: PromptReusePolicy = PromptReusePolicy.ProviderDefault,
) {
    val text: String get() = (stablePrefix + dynamicSuffix).trim()
}

/** Automatic provider-side prefix caching, reported when the response carries a cached-token count. */
internal val IMPLICIT_PREFIX_CACHING = PromptCacheCapabilities(
    modes = setOf(PromptCacheMode.ImplicitPrefix),
    reportsCacheUsage = true,
)

interface TextGenerationApi {
    /**
     * The model this API sends requests to; null when it does not say (a test double). The price of its
     * usage is looked up by it ([com.hereliesaz.geministrator.providers.ModelPriceTable]).
     */
    val modelId: String? get() = null

    /**
     * This API held to the model and thinking chosen now ([ChosenModelApi]): one run, or one plan, takes it at the start and uses it
     * to the end. Itself, for an API whose model never changes.
     */
    fun pinned(): TextGenerationApi = this

    /** The models the app may choose between, the usual one first; empty unless the keeper left the model as it comes. */
    val choosableModels: List<String> get() = emptyList()

    /** [pinned], and held to [model] when that is one of [choosableModels]. */
    fun pinned(model: String?): TextGenerationApi = pinned()

    /**
     * False for an endpoint used without a key (the free tiers): it cannot bill, so its usage costs nothing.
     * True for every other API, whose usage is billed per token and must be priced to count against a dollar cap.
     */
    val billsPerToken: Boolean get() = true

    /** The prompt-cache mechanisms this API uses; none unless it says otherwise. */
    val promptCaching: PromptCacheCapabilities get() = PromptCacheCapabilities()

    /**
     * The most output tokens [generateWithBudget] may be given, as documented for this API's model;
     * null when it takes no per-call budget (it then ignores one). See [PlanOutputBudget].
     */
    val outputTokenCap: Int? get() = null

    /** Hard provider context bound for explicitly reserved autonomous calls, not an estimated tokenizer count. */
    val advisoryInputUpperBound: Long? get() = null

    /**
     * Explicit run-accounted path. No ambient metering or fallback; implementations must opt in
     * to a provider-enforced limit including non-visible generation tokens.
     */
    suspend fun generateRunAccounted(prompt: String, maxOutputTokens: Int): TextGenerationResult =
        error("Run-accounted generation is unsupported")

    suspend fun generate(prompt: String): TextGenerationResult

    /**
     * Generates with an output limit of [maxOutputTokens] (callers pass [PlanOutputBudget] values,
     * already clamped to [outputTokenCap]). It is room for the answer: where thinking is written out of the same limit and a high
     * amount was chosen, the API adds room for that. An API without a budget option makes a plain [generate].
     */
    suspend fun generateWithBudget(prompt: String, maxOutputTokens: Int): TextGenerationResult = generate(prompt)

    /** Generates from a prefix-structured prompt; APIs without cache controls send [CacheablePrompt.text]. */
    suspend fun generate(prompt: CacheablePrompt): TextGenerationResult = generate(prompt.text)

    /** Streams a prefix-structured prompt; APIs without cache controls send [CacheablePrompt.text]. */
    suspend fun stream(prompt: CacheablePrompt, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult =
        stream(prompt.text, onChunk)

    /**
     * Streams the generation: reasoning and answer text reach [onChunk] as they arrive, and the
     * whole result is returned. APIs that cannot stream make one [generate] call and report its
     * reasoning, then its answer. An exception thrown by [onChunk] abandons the stream.
     */
    suspend fun stream(prompt: String, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult {
        val result = generate(prompt)
        result.thinking?.takeIf(String::isNotBlank)?.let { onChunk(TextGenerationChunk.Thinking(it)) }
        onChunk(TextGenerationChunk.Text(result.text))
        return result
    }
}

/**
 * Runs [attempt] with reasoning requested; if the API refuses the reasoning option itself (an
 * unsupported model, an unverified organization) before any output, retries once without it and
 * remembers, through [disable], not to ask again.
 */
internal suspend fun <T> withReasoningFallback(
    requestReasoning: Boolean,
    disable: () -> Unit,
    attempt: suspend (reasoning: Boolean) -> T,
): T {
    if (!requestReasoning) return attempt(false)
    return try {
        attempt(true)
    } catch (rejected: StreamRejected) {
        if (!rejected.rejectsReasoning()) throw rejected
        disable()
        attempt(false)
    }
}

/**
 * The one HTTP client the hosted text APIs share when they are not given their own. Each API used to build a client of its
 * own, and the memory clerks build an API for every call, so clients (and their connection pools and threads) piled up
 * and were never closed. The client lives as long as the process; each API derives its own view of it with [config].
 */
internal fun sharedLlmHttpClient(): HttpClient = sharedClient

private val sharedClient: HttpClient by lazy { HttpClient { configureLlmClient() } }

/** How the shared client behaves; a function so a test can put the same settings on an engine of its own. */
internal fun HttpClientConfig<*>.configureLlmClient() {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = 300_000L
        connectTimeoutMillis = 15_000L
        // Unset, OkHttp (the Android engine) keeps its own 10 s read timeout, and a free model that thinks before its first byte is
        // cut off as "took too long". Free and reasoning models can take minutes before the first byte, so both limits are five minutes; the request timeout is the real limit.
        socketTimeoutMillis = 300_000L
    }
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            },
        )
    }
}

class OpenAiResponsesApi(
    private val apiKeyProvider: LlmApiKeyProvider,
    private val model: String = DEFAULT_MODEL,
    private val baseUrl: String = "https://api.openai.com/v1",
    client: HttpClient = sharedLlmHttpClient(),
    /** How much to think; null leaves it to the model. */
    thinking: ThinkingAmount? = null,
    /** Called when the model turned [thinking] down and the request went without it. */
    onThinkingRefused: () -> Unit = {},
    /** What carries a streamed answer; only streams have a choice. */
    private val streamTransport: HostedStreamTransport = HOSTED_STREAM_TRANSPORT,
) : ToolCallingTextGenerationApi {
    companion object {
        const val DEFAULT_MODEL: String = "gpt-5.6"
        private val EFFORT_REFUSAL = Regex("effort", RegexOption.IGNORE_CASE)
    }

    private val thinking = ThinkingOption(thinking, EFFORT_REFUSAL, onThinkingRefused)

    private val client = client.config { followRedirects = false }

    override val modelId: String get() = model

    override suspend fun converse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
    ): ToolTurn {
        val key = apiKeyProvider.requireKey("OpenAI")
        val body = ResponsesToolWire.request(model, prompt, tools, rounds, allowTools)
            .withImages(ImageWire.Responses, PromptImages.inPrompt(prompt))
        val response = thinking.ask { amount ->
            val effort = amount?.let { mapOf("reasoning" to JsonObject(mapOf("effort" to JsonPrimitive(it.word)))) }.orEmpty()
            client.postJson("$baseUrl/responses", body.with(effort), "generate OpenAI response") {
                header(HttpHeaders.Authorization, "Bearer $key")
            }
        }
        return ResponsesToolWire.turn(response)
    }

    override val streamsToolTurns: Boolean get() = true

    /** Streams over Kotlin's client whatever [streamTransport] says: the native one reads only reasoning and text. */
    override suspend fun streamConverse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
        cached: CacheablePrompt?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): ToolTurn {
        val key = apiKeyProvider.requireKey("OpenAI")
        val body = ResponsesToolWire.request(model, prompt, tools, rounds, allowTools)
            .withImages(ImageWire.Responses, PromptImages.inPrompt(prompt))
        val chunks = onChunk.cappedOutput("OpenAI")
        val response = withReasoningFallback(requestReasoning, { requestReasoning = false }) { summary ->
            thinking.ask { amount ->
                val reasoning = buildMap<String, JsonElement> {
                    if (summary) put("summary", JsonPrimitive("auto"))
                    amount?.let { put("effort", JsonPrimitive(it.word)) }
                }
                val streamed = buildMap<String, JsonElement> {
                    put("stream", JsonPrimitive(true))
                    if (reasoning.isNotEmpty()) put("reasoning", JsonObject(reasoning))
                }
                client.streamToolTurn("$baseUrl/responses", body.with(streamed), "stream OpenAI response", ResponsesTurnAssembler(chunks)) {
                    header(HttpHeaders.Authorization, "Bearer $key")
                }
            }
        }
        return ResponsesToolWire.turn(response)
    }

    /** OpenAI caches long prompt prefixes automatically and reports `input_tokens_details.cached_tokens`. */
    override val promptCaching: PromptCacheCapabilities get() = IMPLICIT_PREFIX_CACHING

    override val outputTokenCap: Int get() = PlanOutputBudget.NATIVE_CAP

    // The documented "maximum input tokens"; max_output_tokens counts reasoning too, and usage.output_tokens reports both.
    // https://developers.openai.com/api/docs/models/gpt-6-astra, https://developers.openai.com/api/docs/guides/reasoning
    // Only this model on OpenAI's own address: another service behind this protocol may count otherwise ([XaiResponsesApi] has its own check).
    override val advisoryInputUpperBound: Long? get() =
        922_000L.takeIf { model == "gpt-6-astra" && baseUrl == "https://api.openai.com/v1" }

    override suspend fun generateRunAccounted(prompt: String, maxOutputTokens: Int): TextGenerationResult {
        require(advisoryInputUpperBound != null && maxOutputTokens in 1..minOf(outputTokenCap, 512))
        return generateOnce(prompt, maxOutputTokens, ThinkingAmount.Low)
    }

    override suspend fun generate(prompt: String): TextGenerationResult = generate(prompt, maxOutputTokens = null)

    override suspend fun generateWithBudget(prompt: String, maxOutputTokens: Int): TextGenerationResult =
        generate(prompt, maxOutputTokens = minOf(maxOutputTokens, outputTokenCap))

    private suspend fun generate(prompt: String, maxOutputTokens: Int?): TextGenerationResult =
        thinking.ask { amount -> generateOnce(prompt, maxOutputTokens, amount) }

    internal suspend fun generateOnce(prompt: String, maxOutputTokens: Int?, amount: ThinkingAmount?): TextGenerationResult {
        val response = client.post("$baseUrl/responses") {
            bearer(apiKeyProvider)
            contentType(ContentType.Application.Json)
            setPromptBody(ImageWire.Responses, prompt, OpenAiResponseRequest(
                model = model, input = prompt, reasoning = amount?.let { OpenAiReasoning(effort = it.word) }, maxOutputTokens = maxOutputTokens,
            ))
        }
        response.requireSuccess("generate OpenAI response")
        val payload = response.body<OpenAiResponse>()
        // A response cut off by max_output_tokens (or a content filter) is `incomplete`: partial
        // text must never be promoted to a completed result.
        val spent = payload.usage
        // One answer may come in several text parts (around a tool call, or past a citation): all of them are the answer.
        val answered = payload.output
            .flatMap { it.content }
            .filter { it.type == "output_text" }
            .joinToString("") { it.text.orEmpty() }
        if (payload.incompleteDetails?.reason == "max_output_tokens") {
            throw OutputTruncatedException(
                "OpenAI response was truncated at the output-token limit (max_output_tokens); output is incomplete",
                spent?.inputTokens, spent?.outputTokens, spent?.inputTokensDetails?.cachedTokens, partialText = answered,
            )
        }
        if (payload.status == "incomplete" || payload.status == "failed") {
            throw SpentGenerationFailure(
                "OpenAI response ${payload.status}: " +
                    (payload.error?.message ?: payload.incompleteDetails?.reason ?: "no detail") +
                    "; output is incomplete",
                null, spent?.inputTokens, spent?.outputTokens, spent?.inputTokensDetails?.cachedTokens, partialText = answered,
            )
        }
        val text = answered
            .takeIf { it.isNotBlank() }
            ?: throw SpentGenerationFailure(
                "OpenAI response did not contain output text", null,
                spent?.inputTokens, spent?.outputTokens, spent?.inputTokensDetails?.cachedTokens,
            )
        return TextGenerationResult(
            text = text,
            inputTokens = payload.usage?.inputTokens,
            outputTokens = payload.usage?.outputTokens,
            cachedInputTokens = payload.usage?.inputTokensDetails?.cachedTokens,
        )
    }

    /** Asks for a reasoning summary until the API refuses it once for this model or account. */
    private var requestReasoning = true

    override suspend fun stream(prompt: String, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult =
        withReasoningFallback(requestReasoning, { requestReasoning = false }) { reasoning ->
            thinking.ask { amount -> streamOnce(prompt, reasoning, amount, onChunk) }
        }

    private suspend fun streamOnce(
        prompt: String,
        reasoning: Boolean,
        amount: ThinkingAmount?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): TextGenerationResult {
        val url = "$baseUrl/responses"
        val operation = "stream OpenAI response"
        val request = OpenAiResponseRequest(
            model = model,
            input = prompt,
            stream = true,
            reasoning = if (reasoning || amount != null) OpenAiReasoning("auto".takeIf { reasoning }, amount?.word) else null,
        )
        if (streamTransport == HostedStreamTransport.Native) {
            val headers = mapOf(HttpHeaders.Authorization to "Bearer ${apiKeyProvider.requireKey("OpenAI-compatible")}")
            return streamNatively(NativeStreamFormat.Responses, url, operation, headers, promptBodyBytes(ImageWire.Responses, prompt, request), onChunk)
        }
        val onChunk = onChunk.cappedOutput("OpenAI")
        val text = StringBuilder()
        val thinking = StringBuilder()
        var usage: OpenAiUsage? = null
        var completed = false
        client.postServerSentEvents(
            url = url,
            operation = operation,
            configure = {
                bearer(apiKeyProvider)
                contentType(ContentType.Application.Json)
                setPromptBody(ImageWire.Responses, prompt, request)
            },
        ) { _, data ->
            val event = streamJson.decodeFromString<OpenAiStreamEvent>(data)
            when (event.type) {
                "response.reasoning_summary_text.delta" -> event.delta?.takeIf(String::isNotEmpty)?.let {
                    thinking.append(it)
                    onChunk(TextGenerationChunk.Thinking(it))
                }
                "response.reasoning_summary_part.done" -> thinking.takeIf { it.isNotEmpty() }?.let {
                    thinking.append("\n\n")
                    onChunk(TextGenerationChunk.Thinking("\n\n"))
                }
                "response.output_text.delta" -> event.delta?.takeIf(String::isNotEmpty)?.let {
                    text.append(it)
                    onChunk(TextGenerationChunk.Text(it))
                }
                "response.completed" -> {
                    usage = event.response?.usage
                    completed = true
                }
                "response.incomplete" -> {
                    val spent = event.response?.usage
                    if (event.response?.incompleteDetails?.reason == "max_output_tokens") {
                        throw OutputTruncatedException(
                            "OpenAI response was truncated at the output-token limit (max_output_tokens); output is incomplete",
                            spent?.inputTokens, spent?.outputTokens, spent?.inputTokensDetails?.cachedTokens, partialText = text.toString(),
                        )
                    } else {
                        throw SpentGenerationFailure(
                            "OpenAI response incomplete: " + (event.response?.error?.message ?: event.response?.incompleteDetails?.reason ?: "no detail"),
                            null, spent?.inputTokens, spent?.outputTokens, spent?.inputTokensDetails?.cachedTokens, partialText = text.toString(),
                        )
                    }
                }
                "response.failed" -> error(
                    "OpenAI response ${event.type.substringAfter('.')}: " +
                        (event.response?.error?.message ?: event.response?.incompleteDetails?.reason ?: "no detail"),
                )
                "error" -> error("OpenAI stream error: ${event.message ?: data.take(300)}")
            }
        }
        requireStreamTerminated(completed, "OpenAI")
        if (text.isBlank()) {
            throw SpentGenerationFailure(
                "OpenAI response did not contain output text", null,
                usage?.inputTokens, usage?.outputTokens, usage?.inputTokensDetails?.cachedTokens,
            )
        }
        return TextGenerationResult(
            text = text.toString(),
            inputTokens = usage?.inputTokens,
            outputTokens = usage?.outputTokens,
            thinking = thinking.toString().trim().ifEmpty { null },
            cachedInputTokens = usage?.inputTokensDetails?.cachedTokens,
        )
    }
}

class XaiResponsesApi(
    private val apiKeyProvider: LlmApiKeyProvider,
    private val model: String = DEFAULT_MODEL,
    private val baseUrl: String = "https://api.x.ai/v1",
    client: HttpClient = sharedLlmHttpClient(),
    /** How much to think; null leaves it to the model. */
    thinking: ThinkingAmount? = null,
    /** Called when the model turned [thinking] down and the request went without it. */
    onThinkingRefused: () -> Unit = {},
    /** What carries a streamed answer; only streams have a choice. */
    streamTransport: HostedStreamTransport = HOSTED_STREAM_TRANSPORT,
) : ToolCallingTextGenerationApi {
    companion object {
        const val DEFAULT_MODEL: String = "grok-4.6"
    }

    private val delegate = OpenAiResponsesApi(
        apiKeyProvider = apiKeyProvider,
        model = model,
        baseUrl = baseUrl,
        client = client,
        thinking = thinking,
        onThinkingRefused = onThinkingRefused,
        streamTransport = streamTransport,
    )

    override val modelId: String get() = model

    override val promptCaching: PromptCacheCapabilities get() = delegate.promptCaching

    override val outputTokenCap: Int? get() = delegate.outputTokenCap

    // xAI's max_output_tokens "only applies to visible output tokens (i.e. does not apply to tokens used for reasoning or function
    // calls)", so it bounds the cost only where nothing is reasoned. grok-4.3 alone accepts the effort "none", which turns reasoning
    // off; grok-4.5, 4.6 and 4.7 answer it with an error. No tools are sent. The bound is grok-4.3's whole documented context.
    // https://docs.x.ai/developers/rest-api-reference/inference/responses
    // https://docs.x.ai/developers/model-capabilities/text/reasoning, https://docs.x.ai/developers/models/grok-4.3
    override val advisoryInputUpperBound: Long? get() =
        1_000_000L.takeIf { model == "grok-4.3" && baseUrl == "https://api.x.ai/v1" }

    override suspend fun generateRunAccounted(prompt: String, maxOutputTokens: Int): TextGenerationResult {
        require(advisoryInputUpperBound != null && maxOutputTokens in 1..minOf(delegate.outputTokenCap, 512))
        return delegate.generateOnce(prompt, maxOutputTokens, ThinkingAmount.Off)
    }

    override suspend fun converse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
    ): ToolTurn = delegate.converse(prompt, tools, rounds, allowTools)

    override val streamsToolTurns: Boolean get() = delegate.streamsToolTurns

    override suspend fun streamConverse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
        cached: CacheablePrompt?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): ToolTurn = delegate.streamConverse(prompt, tools, rounds, allowTools, cached, onChunk)

    override suspend fun generate(prompt: String): TextGenerationResult = delegate.generate(prompt)

    override suspend fun generateWithBudget(prompt: String, maxOutputTokens: Int): TextGenerationResult =
        delegate.generateWithBudget(prompt, maxOutputTokens)

    override suspend fun stream(prompt: String, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult =
        delegate.stream(prompt, onChunk)
}

class AnthropicMessagesApi(
    private val apiKeyProvider: LlmApiKeyProvider,
    private val model: String = DEFAULT_MODEL,
    private val baseUrl: String = "https://api.anthropic.com/v1",
    client: HttpClient = sharedLlmHttpClient(),
    /** How much to think; null leaves it to the model. */
    thinking: ThinkingAmount? = null,
    /** Called when the model turned [thinking] down and the request went without it. */
    onThinkingRefused: () -> Unit = {},
    /** What carries a streamed answer; only streams have a choice. */
    private val streamTransport: HostedStreamTransport = HOSTED_STREAM_TRANSPORT,
) : ToolCallingTextGenerationApi {
    private val client = client.config { followRedirects = false }
    private val thinking = ThinkingOption(thinking, if (thinking == ThinkingAmount.Off) SWITCH_REFUSAL else EFFORT_REFUSAL, onThinkingRefused)

    override val modelId: String get() = model

    override suspend fun converse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
    ): ToolTurn {
        val key = apiKeyProvider.requireKey("Anthropic")
        val response = thinking.ask { amount ->
            val body = AnthropicToolWire.request(model, roomFor(amount, 16_000), prompt, tools, rounds, allowTools)
                .withImages(ImageWire.Anthropic, PromptImages.inPrompt(prompt))
                .with(amount?.fields().orEmpty())
            client.postJson("$baseUrl/messages", body, "generate Claude response") {
                header("x-api-key", key)
                header("anthropic-version", "2023-06-01")
            }
        }
        return AnthropicToolWire.turn(response)
    }

    override val streamsToolTurns: Boolean get() = true

    /**
     * Streams over Kotlin's client whatever [streamTransport] says: the native one reads only reasoning and text. Thinking is
     * asked for as [stream] asks for it. The mode is settled by the first turn and kept: the turns of one tool loop are one turn to
     * Claude, which takes one thinking setting for it.
     */
    override suspend fun streamConverse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
        cached: CacheablePrompt?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): ToolTurn {
        val key = apiKeyProvider.requireKey("Anthropic")
        val chunks = onChunk.cappedOutput("Claude")
        val request = AnthropicToolWire.request(model, STREAM_MAX_TOKENS, prompt, tools, rounds, allowTools, cached)
            .withImages(ImageWire.Anthropic, PromptImages.inPrompt(prompt))
            .with(mapOf("stream" to JsonPrimitive(true)))
        suspend fun send(body: JsonObject) =
            client.streamToolTurn("$baseUrl/messages", body, "stream Claude response", AnthropicTurnAssembler(chunks)) {
                header("x-api-key", key)
                header("anthropic-version", "2023-06-01")
            }
        val response = thinking.ask { amount ->
            val body = request.with(amount?.fields().orEmpty())
            suspend fun sendIn(mode: AnthropicThinking?) =
                send(if (mode == null) body else body.with(mapOf("thinking" to streamJson.encodeToJsonElement(mode))))
            when {
                amount == ThinkingAmount.Off -> send(body)
                rounds.isEmpty() -> inThinkingMode { mode -> sendIn(mode) }
                else -> sendIn(THINKING_MODES.getOrNull(thinkingModeLock.withLock { thinkingMode }))
            }
        }
        return AnthropicToolWire.turn(response)
    }

    /** A `cache_control` breakpoint ends the stable prefix; usage reports cache reads and writes. */
    override val promptCaching: PromptCacheCapabilities = PromptCacheCapabilities(
        modes = setOf(PromptCacheMode.ExplicitBreakpoints),
        reportsCacheUsage = true,
    )

    override val outputTokenCap: Int get() = PlanOutputBudget.ANTHROPIC_CAP

    // Native Sonnet 5 and 5.5 have a documented 1M context maximum; count_tokens is only an estimate.
    // https://platform.claude.com/docs/en/about-claude/models/overview
    // Reserve the entire context as input plus the requested output ceiling, even though their sum
    // over-reserves. No proxy endpoint, arbitrary model alias, tools, cache writes or retries.
    override val advisoryInputUpperBound: Long? get() =
        1_000_000L.takeIf { (model == "claude-sonnet-5" || model == "claude-sonnet-5-5") && baseUrl == "https://api.anthropic.com/v1" }

    override suspend fun generateRunAccounted(prompt: String, maxOutputTokens: Int): TextGenerationResult {
        require(advisoryInputUpperBound != null && maxOutputTokens in 1..minOf(outputTokenCap, 512))
        // Thinking is written out of the same limit, so the least there is leaves room for the answer.
        return generateOnce(CacheablePrompt(dynamicSuffix = prompt), maxOutputTokens, amount = ThinkingAmount.Low)
    }

    override suspend fun generate(prompt: String): TextGenerationResult = generate(CacheablePrompt(dynamicSuffix = prompt))

    override suspend fun generateWithBudget(prompt: String, maxOutputTokens: Int): TextGenerationResult =
        generate(CacheablePrompt(dynamicSuffix = prompt), minOf(maxOutputTokens, outputTokenCap))

    override suspend fun generate(prompt: CacheablePrompt): TextGenerationResult = generate(prompt, DEFAULT_MAX_TOKENS)

    private suspend fun generate(prompt: CacheablePrompt, maxTokens: Int): TextGenerationResult =
        thinking.ask { amount -> generateOnce(prompt, roomFor(amount, maxTokens), amount) }

    /** Thinking is written out of the same limit as the answer, so the higher amounts get the room a stream has. */
    private fun roomFor(amount: ThinkingAmount?, maxTokens: Int): Int =
        if (amount != null && amount >= ThinkingAmount.High) maxOf(maxTokens, STREAM_MAX_TOKENS) else maxTokens

    /** Claude's word for the amount: it has none below "low", and Off is the thinking switch instead ([DISABLED]). */
    private fun ThinkingAmount.effort(): String? = when (this) {
        ThinkingAmount.Off -> null
        ThinkingAmount.Minimal -> ThinkingAmount.Low.word
        else -> word
    }

    private fun ThinkingAmount.fields(): Map<String, JsonElement> =
        effort()?.let { mapOf("output_config" to JsonObject(mapOf("effort" to JsonPrimitive(it)))) }
            ?: mapOf("thinking" to JsonObject(mapOf("type" to JsonPrimitive(DISABLED.type))))

    private suspend fun generateOnce(prompt: CacheablePrompt, maxTokens: Int, amount: ThinkingAmount?): TextGenerationResult {
        val response = client.post("$baseUrl/messages") {
            val key = apiKeyProvider.requireKey("Anthropic")
            header("x-api-key", key)
            header("anthropic-version", "2023-06-01")
            contentType(ContentType.Application.Json)
            setPromptBody(ImageWire.Anthropic, prompt.text, messageRequest(prompt, maxTokens, amount, thinking = DISABLED.takeIf { amount == ThinkingAmount.Off }))
        }
        response.requireSuccess("generate Claude response")
        val payload = response.body<AnthropicMessageResponse>()
        // Every text block is part of the answer (citations and thinking split it into several).
        val answered = payload.content
            .filter { it.type == "text" }
            .joinToString("") { it.text.orEmpty() }
        if (payload.stopReason == "max_tokens") {
            throw OutputTruncatedException(
                "Claude response was truncated at the token limit; output is incomplete",
                payload.usage?.promptTokens(), payload.usage?.outputTokens, payload.usage?.cacheReadInputTokens, partialText = answered,
            )
        }
        val text = answered
            .takeIf { it.isNotBlank() }
            ?: throw SpentGenerationFailure(
                "Claude response did not contain text", null,
                payload.usage?.promptTokens(), payload.usage?.outputTokens, payload.usage?.cacheReadInputTokens,
            )
        return TextGenerationResult(
            text = text,
            inputTokens = payload.usage?.promptTokens(),
            outputTokens = payload.usage?.outputTokens,
            cachedInputTokens = payload.usage?.cacheReadInputTokens,
        )
    }

    /**
     * The stable prefix goes in `system`, ahead of the task in the user turn, so it is the cached
     * prefix. Under [PromptReusePolicy.PreferCache] the prefix block carries an ephemeral
     * `cache_control` breakpoint; otherwise the request has the same shape without one, and
     * Anthropic caches nothing. A prompt without both regions is sent as one user message.
     */
    private fun messageRequest(
        prompt: CacheablePrompt,
        maxTokens: Int,
        amount: ThinkingAmount?,
        stream: Boolean? = null,
        thinking: AnthropicThinking? = null,
    ): AnthropicMessageRequest {
        val outputConfig = amount?.effort()?.let(::AnthropicOutputConfig)
        val prefix = prompt.stablePrefix.trim()
        val rest = prompt.dynamicSuffix.trim()
        if (prefix.isEmpty() || rest.isEmpty()) {
            return AnthropicMessageRequest(
                model = model,
                maxTokens = maxTokens,
                messages = listOf(AnthropicInputMessage(role = "user", content = prompt.text)),
                stream = stream,
                thinking = thinking,
                outputConfig = outputConfig,
            )
        }
        val cacheControl = when (prompt.reusePolicy) {
            PromptReusePolicy.PreferCache -> AnthropicCacheControl(type = "ephemeral")
            PromptReusePolicy.ProviderDefault, PromptReusePolicy.DisableCache -> null
        }
        return AnthropicMessageRequest(
            model = model,
            maxTokens = maxTokens,
            system = listOf(AnthropicTextBlock(type = "text", text = prefix, cacheControl = cacheControl)),
            messages = listOf(AnthropicInputMessage(role = "user", content = rest)),
            stream = stream,
            thinking = thinking,
            outputConfig = outputConfig,
        )
    }

    /**
     * Thinking modes tried in order until the model accepts one: adaptive with summarized display
     * (current models), a fixed budget (Haiku 4.5 and older), then none.
     */
    private var thinkingMode = 0
    private val thinkingModeLock = Mutex()

    /**
     * Moves past [rejected], the mode a refusal came from, and only if nobody has already: two streams refused at once for
     * the same mode must advance one step between them, not two (which skipped the budget mode straight to none).
     */
    private suspend fun advancePast(rejected: Int) = thinkingModeLock.withLock {
        if (thinkingMode == rejected) thinkingMode = rejected + 1
    }

    override suspend fun stream(prompt: String, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult =
        stream(CacheablePrompt(dynamicSuffix = prompt), onChunk)

    override suspend fun stream(prompt: CacheablePrompt, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult =
        thinking.ask { amount ->
            if (amount == ThinkingAmount.Off) streamOnce(prompt, DISABLED, amount, onChunk)
            else inThinkingMode { mode -> streamOnce(prompt, mode, amount, onChunk) }
        }

    /** [attempt] in the first thinking mode the model takes. */
    private suspend fun <T> inThinkingMode(attempt: suspend (AnthropicThinking?) -> T): T {
        while (true) {
            val index = thinkingModeLock.withLock { thinkingMode }
            val mode = THINKING_MODES.getOrNull(index)
            try {
                return attempt(mode)
            } catch (rejected: StreamRejected) {
                // A refusal of the amount is not one of the mode: it goes to the option, which asks again without it.
                if (mode == null || !rejected.rejectsReasoning() || thinking.refuses(rejected)) throw rejected
                advancePast(index)
            }
        }
    }

    private suspend fun streamOnce(
        prompt: CacheablePrompt,
        thinking: AnthropicThinking?,
        amount: ThinkingAmount?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): TextGenerationResult {
        val url = "$baseUrl/messages"
        val operation = "stream Claude response"
        val request = messageRequest(prompt, STREAM_MAX_TOKENS, amount, stream = true, thinking = thinking)
        if (streamTransport == HostedStreamTransport.Native) {
            val headers = mapOf("x-api-key" to apiKeyProvider.requireKey("Anthropic"), "anthropic-version" to "2023-06-01")
            return streamNatively(NativeStreamFormat.Anthropic, url, operation, headers, promptBodyBytes(ImageWire.Anthropic, prompt.text, request), onChunk)
        }
        val onChunk = onChunk.cappedOutput("Claude")
        val text = StringBuilder()
        val reasoning = StringBuilder()
        var inputUsage: AnthropicUsage? = null
        var outputTokens: Long? = null
        var stopReason: String? = null
        var stopped = false
        client.postServerSentEvents(
            url = url,
            operation = operation,
            configure = {
                header("x-api-key", apiKeyProvider.requireKey("Anthropic"))
                header("anthropic-version", "2023-06-01")
                contentType(ContentType.Application.Json)
                setPromptBody(ImageWire.Anthropic, prompt.text, request)
            },
        ) { _, data ->
            val event = streamJson.decodeFromString<AnthropicStreamEvent>(data)
            when (event.type) {
                "message_start" -> inputUsage = event.message?.usage
                "content_block_start" -> if (event.contentBlock?.type == "thinking" && reasoning.isNotEmpty()) {
                    reasoning.append("\n\n")
                    onChunk(TextGenerationChunk.Thinking("\n\n"))
                }
                "content_block_delta" -> when (event.delta?.type) {
                    "thinking_delta" -> event.delta.thinking?.takeIf(String::isNotEmpty)?.let {
                        reasoning.append(it)
                        onChunk(TextGenerationChunk.Thinking(it))
                    }
                    "text_delta" -> event.delta.text?.takeIf(String::isNotEmpty)?.let {
                        text.append(it)
                        onChunk(TextGenerationChunk.Text(it))
                    }
                }
                "message_delta" -> {
                    event.delta?.stopReason?.let { stopReason = it }
                    event.usage?.outputTokens?.let { outputTokens = it }
                }
                "message_stop" -> stopped = true
                "error" -> error("Claude stream error: ${event.error?.message ?: data.take(300)}")
            }
        }
        requireStreamTerminated(stopped, "Claude")
        when (stopReason) {
            "max_tokens" -> throw OutputTruncatedException(
                "Claude response was truncated at the token limit; output is incomplete",
                inputUsage?.promptTokens(), outputTokens, inputUsage?.cacheReadInputTokens, partialText = text.toString(),
            )
            "refusal" -> throw SpentGenerationFailure(
                "Claude declined this request", null,
                inputUsage?.promptTokens(), outputTokens, inputUsage?.cacheReadInputTokens,
            )
        }
        if (text.isBlank()) {
            throw SpentGenerationFailure(
                "Claude response did not contain text", null,
                inputUsage?.promptTokens(), outputTokens, inputUsage?.cacheReadInputTokens,
            )
        }
        return TextGenerationResult(
            text = text.toString(),
            inputTokens = inputUsage?.promptTokens(),
            outputTokens = outputTokens,
            thinking = reasoning.toString().trim().ifEmpty { null },
            cachedInputTokens = inputUsage?.cacheReadInputTokens,
        )
    }

    companion object {
        const val DEFAULT_MODEL: String = "claude-sonnet-5"
        private const val STREAM_MAX_TOKENS = 32_000
        private const val DEFAULT_MAX_TOKENS = 8_192
        private val EFFORT_REFUSAL = Regex("effort|output_config", RegexOption.IGNORE_CASE)
        private val SWITCH_REFUSAL = Regex("thinking|disabled", RegexOption.IGNORE_CASE)
        private val DISABLED = AnthropicThinking(type = "disabled")
        private val THINKING_MODES = listOf(
            AnthropicThinking(type = "adaptive", display = "summarized"),
            AnthropicThinking(type = "enabled", budgetTokens = 8_000),
        )
    }
}

class GeminiGenerateContentApi(
    private val apiKeyProvider: LlmApiKeyProvider,
    private val model: String = DEFAULT_MODEL,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    client: HttpClient = sharedLlmHttpClient(),
    /** How much to think; null leaves it to the model. */
    thinking: ThinkingAmount? = null,
    /** Called when the model turned [thinking] down and the request went without it. */
    onThinkingRefused: () -> Unit = {},
    /** What carries a streamed answer; only streams have a choice. */
    private val streamTransport: HostedStreamTransport = HOSTED_STREAM_TRANSPORT,
) : ToolCallingTextGenerationApi {
    companion object {
        const val DEFAULT_MODEL: String = "gemini-3.8-flash"
        private val THINKING_REFUSAL = Regex("thinking|budget", RegexOption.IGNORE_CASE)
    }

    private val thinking = ThinkingOption(thinking, THINKING_REFUSAL, onThinkingRefused)

    /** The 2.5 models count thinking in tokens; every later one takes a level, the lowest being "minimal". Sending both is an error. */
    private fun thinkingConfig(amount: ThinkingAmount?, thoughts: Boolean = false): GeminiThinkingConfig? {
        val shown = true.takeIf { thoughts }
        return when {
            amount == null -> shown?.let { GeminiThinkingConfig(includeThoughts = it) }
            model.startsWith("gemini-2.5") -> GeminiThinkingConfig(
                shown,
                thinkingBudget = when (amount) {
                    ThinkingAmount.Off -> 0
                    ThinkingAmount.Minimal -> 512
                    ThinkingAmount.Low -> 2_048
                    ThinkingAmount.Medium -> 8_192
                    ThinkingAmount.High, ThinkingAmount.XHigh, ThinkingAmount.Max -> 24_576
                },
            )
            else -> GeminiThinkingConfig(
                shown,
                thinkingLevel = when (amount) {
                    ThinkingAmount.Off -> ThinkingAmount.Minimal.word
                    ThinkingAmount.Max -> ThinkingAmount.XHigh.word
                    else -> amount.word
                },
            )
        }
    }

    private val client = client.config { followRedirects = false }

    override val modelId: String get() = model

    /** Gemini caches repeated prompt prefixes implicitly and reports `cachedContentTokenCount`. */
    override val promptCaching: PromptCacheCapabilities get() = IMPLICIT_PREFIX_CACHING

    override suspend fun converse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
    ): ToolTurn {
        val key = apiKeyProvider.requireKey("Gemini")
        val body = GeminiToolWire.request(prompt, tools, rounds, allowTools)
            .withImages(ImageWire.Gemini, PromptImages.inPrompt(prompt))
        val response = thinking.ask { amount ->
            val config = thinkingConfig(amount)?.let { mapOf("generationConfig" to streamJson.encodeToJsonElement(GeminiGenerationConfig(it))) }.orEmpty()
            client.postJson("$baseUrl/models/$model:generateContent", body.with(config), "generate Gemini response") {
                header("x-goog-api-key", key)
            }
        }
        return GeminiToolWire.turn(response)
    }

    override val streamsToolTurns: Boolean get() = true

    /** Streams over Kotlin's client whatever [streamTransport] says: the native one reads only reasoning and text. */
    override suspend fun streamConverse(
        prompt: String,
        tools: List<com.hereliesaz.geministrator.mcp.McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
        cached: CacheablePrompt?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): ToolTurn {
        val key = apiKeyProvider.requireKey("Gemini")
        val body = GeminiToolWire.request(prompt, tools, rounds, allowTools)
            .withImages(ImageWire.Gemini, PromptImages.inPrompt(prompt))
        val chunks = onChunk.cappedOutput("Gemini")
        val response = withReasoningFallback(requestThoughts, { requestThoughts = false }) { thoughts ->
            thinking.ask { amount ->
                val config = thinkingConfig(amount, thoughts)?.let { mapOf("generationConfig" to streamJson.encodeToJsonElement(GeminiGenerationConfig(it))) }.orEmpty()
                val url = "$baseUrl/models/$model:streamGenerateContent?alt=sse"
                client.streamToolTurn(url, body.with(config), "stream Gemini response", GeminiTurnAssembler(chunks)) {
                    header("x-goog-api-key", key)
                }
            }
        }
        return GeminiToolWire.turn(response)
    }

    init {
        // The model id becomes a URL path segment, so it may not carry '/', '?', '#' or '..'.
        require(model.matches(Regex("[A-Za-z0-9._-]+")) && model != "." && model != "..") {
            "Gemini model id contains characters that are not allowed"
        }
    }

    override val outputTokenCap: Int get() = PlanOutputBudget.NATIVE_CAP

    // The documented input token limit; maxOutputTokens counts thoughts too, and the usage reports them beside the answer.
    // https://aistudio.google.com/docs/models/gemini-3.8-flash, https://aistudio.google.com/docs/thinking
    override val advisoryInputUpperBound: Long? get() =
        1_048_576L.takeIf { model == "gemini-3.8-flash" && baseUrl == "https://generativelanguage.googleapis.com/v1beta" }

    override suspend fun generateRunAccounted(prompt: String, maxOutputTokens: Int): TextGenerationResult {
        require(advisoryInputUpperBound != null && maxOutputTokens in 1..minOf(outputTokenCap, 512))
        return generateOnce(prompt, maxOutputTokens, ThinkingAmount.Low)
    }

    override suspend fun generate(prompt: String): TextGenerationResult = generate(prompt, maxOutputTokens = null)

    override suspend fun generateWithBudget(prompt: String, maxOutputTokens: Int): TextGenerationResult =
        generate(prompt, maxOutputTokens = minOf(maxOutputTokens, outputTokenCap))

    private suspend fun generate(prompt: String, maxOutputTokens: Int?): TextGenerationResult =
        thinking.ask { amount -> generateOnce(prompt, maxOutputTokens, amount) }

    private suspend fun generateOnce(prompt: String, maxOutputTokens: Int?, amount: ThinkingAmount?): TextGenerationResult {
        val response = client.post("$baseUrl/models/$model:generateContent") {
            header("x-goog-api-key", apiKeyProvider.requireKey("Gemini"))
            contentType(ContentType.Application.Json)
            setPromptBody(
                ImageWire.Gemini, prompt,
                GeminiGenerateContentRequest(
                    contents = listOf(
                        GeminiContent(parts = listOf(GeminiPart(text = prompt))),
                    ),
                    generationConfig = if (maxOutputTokens == null && amount == null) null else GeminiGenerationConfig(thinkingConfig(amount), maxOutputTokens),
                ),
            )
        }
        response.requireSuccess("generate Gemini response")
        val payload = response.body<GeminiGenerateContentResponse>()
        // The first candidate's parts, all of them; thought summaries are not the answer.
        val answered = payload.candidates.firstOrNull()?.content?.parts.orEmpty()
            .filter { it.thought != true }
            .joinToString("") { it.text.orEmpty() }
        payload.candidates.firstOrNull()?.finishReason?.let { requireCompleteGeminiFinish(it, payload.usageMetadata, answered) }
        val text = answered
            .takeIf { it.isNotBlank() }
            ?: throw SpentGenerationFailure(
                "Gemini response did not contain text", null,
                payload.usageMetadata?.promptTokenCount, payload.usageMetadata?.billedOutputTokens, payload.usageMetadata?.cachedContentTokenCount,
            )
        return TextGenerationResult(
            text = text,
            inputTokens = payload.usageMetadata?.promptTokenCount,
            outputTokens = payload.usageMetadata?.billedOutputTokens,
            cachedInputTokens = payload.usageMetadata?.cachedContentTokenCount,
        )
    }

    /** Asks for thought summaries until the model refuses them once. */
    private var requestThoughts = true

    override suspend fun stream(prompt: String, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult =
        withReasoningFallback(requestThoughts, { requestThoughts = false }) { thoughts ->
            thinking.ask { amount -> streamOnce(prompt, thoughts, amount, onChunk) }
        }

    private suspend fun streamOnce(
        prompt: String,
        thoughts: Boolean,
        amount: ThinkingAmount?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): TextGenerationResult {
        val url = "$baseUrl/models/$model:streamGenerateContent?alt=sse"
        val operation = "stream Gemini response"
        val request = GeminiGenerateContentRequest(
            contents = listOf(GeminiContent(parts = listOf(GeminiPart(text = prompt)))),
            generationConfig = thinkingConfig(amount, thoughts)?.let { GeminiGenerationConfig(it) },
        )
        if (streamTransport == HostedStreamTransport.Native) {
            val headers = mapOf("x-goog-api-key" to apiKeyProvider.requireKey("Gemini"))
            return streamNatively(NativeStreamFormat.Gemini, url, operation, headers, promptBodyBytes(ImageWire.Gemini, prompt, request), onChunk)
        }
        val onChunk = onChunk.cappedOutput("Gemini")
        val text = StringBuilder()
        val reasoning = StringBuilder()
        var usage: GeminiUsageMetadata? = null
        var finishReason: String? = null
        client.postServerSentEvents(
            url = url,
            operation = operation,
            configure = {
                header("x-goog-api-key", apiKeyProvider.requireKey("Gemini"))
                contentType(ContentType.Application.Json)
                setPromptBody(ImageWire.Gemini, prompt, request)
            },
        ) { _, data ->
            val chunk = streamJson.decodeFromString<GeminiGenerateContentResponse>(data)
            chunk.error?.let { error("Gemini stream error: ${it.message ?: data.take(300)}") }
            chunk.usageMetadata?.let { usage = it }
            chunk.candidates.firstOrNull()?.finishReason?.let { finishReason = it }
            chunk.candidates.flatMap { it.content?.parts.orEmpty() }.forEach { part ->
                val piece = part.text?.takeIf(String::isNotEmpty) ?: return@forEach
                if (part.thought == true) {
                    reasoning.append(piece)
                    onChunk(TextGenerationChunk.Thinking(piece))
                } else {
                    text.append(piece)
                    onChunk(TextGenerationChunk.Text(piece))
                }
            }
        }
        // The last chunk carries the finish reason; a stream without one was cut off.
        requireStreamTerminated(finishReason != null, "Gemini")
        finishReason?.let { requireCompleteGeminiFinish(it, usage, text.toString()) }
        if (text.isBlank()) {
            throw SpentGenerationFailure(
                "Gemini response did not contain text", null,
                usage?.promptTokenCount, usage?.billedOutputTokens, usage?.cachedContentTokenCount,
            )
        }
        return TextGenerationResult(
            text = text.toString(),
            inputTokens = usage?.promptTokenCount,
            outputTokens = usage?.billedOutputTokens,
            thinking = reasoning.toString().trim().ifEmpty { null },
            cachedInputTokens = usage?.cachedContentTokenCount,
        )
    }
}

/** Lenient decoding for stream events, whose shapes carry many fields this client does not read. */
internal val streamJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

private suspend fun io.ktor.client.request.HttpRequestBuilder.bearer(apiKeyProvider: LlmApiKeyProvider) {
    val key = apiKeyProvider.requireKey("OpenAI-compatible")
    header(HttpHeaders.Authorization, "Bearer $key")
}

private suspend fun LlmApiKeyProvider.requireKey(providerName: String): String =
    getApiKey().trim().takeIf(String::isNotEmpty)
        ?: error("$providerName API key is not configured")

private suspend fun HttpResponse.requireSuccess(operation: String) {
    if (status.value in 200..299) return
    val responseBody = boundedBodyText().redactSecrets().take(800)
    throw HttpStatusFailure(
        status = status.value,
        message = "Unable to $operation: HTTP ${status.value}" +
            responseBody.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty(),
        retryAfterMillis = parseRetryAfterMillis(headers[HttpHeaders.RetryAfter]),
    )
}

@Serializable
private data class OpenAiResponseRequest(
    val model: String,
    val input: String,
    val stream: Boolean? = null,
    val reasoning: OpenAiReasoning? = null,
    @SerialName("max_output_tokens") val maxOutputTokens: Int? = null,
)

@Serializable
private data class OpenAiReasoning(val summary: String? = null, val effort: String? = null)

@Serializable
private data class OpenAiStreamEvent(
    val type: String = "",
    val delta: String? = null,
    val message: String? = null,
    val response: OpenAiStreamResponse? = null,
)

@Serializable
private data class OpenAiStreamResponse(
    val usage: OpenAiUsage? = null,
    val error: OpenAiStreamError? = null,
    @SerialName("incomplete_details") val incompleteDetails: OpenAiIncompleteDetails? = null,
)

@Serializable
private data class OpenAiStreamError(val message: String? = null)

@Serializable
private data class OpenAiIncompleteDetails(val reason: String? = null)

@Serializable
private data class OpenAiResponse(
    val output: List<OpenAiOutputItem> = emptyList(),
    val usage: OpenAiUsage? = null,
    val status: String? = null,
    val error: OpenAiStreamError? = null,
    @SerialName("incomplete_details") val incompleteDetails: OpenAiIncompleteDetails? = null,
)

@Serializable
private data class OpenAiOutputItem(
    val type: String? = null,
    val content: List<OpenAiOutputContent> = emptyList(),
)

@Serializable
private data class OpenAiOutputContent(
    val type: String? = null,
    val text: String? = null,
)

@Serializable
private data class OpenAiUsage(
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("input_tokens_details") val inputTokensDetails: OpenAiInputTokensDetails? = null,
)

@Serializable
private data class OpenAiInputTokensDetails(@SerialName("cached_tokens") val cachedTokens: Long? = null)

@Serializable
private data class AnthropicMessageRequest(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int,
    val messages: List<AnthropicInputMessage>,
    val system: List<AnthropicTextBlock>? = null,
    val stream: Boolean? = null,
    val thinking: AnthropicThinking? = null,
    @SerialName("output_config") val outputConfig: AnthropicOutputConfig? = null,
)

/** How much of its tokens a Claude model spends on a request, thinking included. */
@Serializable
private data class AnthropicOutputConfig(val effort: String)

/** A text content block. `type` has no default value, so it is always encoded. */
@Serializable
private data class AnthropicTextBlock(
    val type: String,
    val text: String,
    @SerialName("cache_control") val cacheControl: AnthropicCacheControl? = null,
)

@Serializable
private data class AnthropicCacheControl(val type: String)

@Serializable
private data class AnthropicThinking(
    val type: String,
    val display: String? = null,
    @SerialName("budget_tokens") val budgetTokens: Int? = null,
)

@Serializable
private data class AnthropicStreamEvent(
    val type: String = "",
    val message: AnthropicStreamMessage? = null,
    @SerialName("content_block") val contentBlock: AnthropicContentBlock? = null,
    val delta: AnthropicStreamDelta? = null,
    val usage: AnthropicUsage? = null,
    val error: AnthropicStreamError? = null,
)

@Serializable
private data class AnthropicStreamMessage(val usage: AnthropicUsage? = null)

@Serializable
private data class AnthropicStreamDelta(
    val type: String? = null,
    val text: String? = null,
    val thinking: String? = null,
    @SerialName("stop_reason") val stopReason: String? = null,
)

@Serializable
private data class AnthropicStreamError(val message: String? = null)

@Serializable
private data class AnthropicInputMessage(
    val role: String,
    val content: String,
)

@Serializable
private data class AnthropicMessageResponse(
    val content: List<AnthropicContentBlock> = emptyList(),
    val usage: AnthropicUsage? = null,
    @SerialName("stop_reason") val stopReason: String? = null,
)

@Serializable
private data class AnthropicContentBlock(
    val type: String? = null,
    val text: String? = null,
)

@Serializable
private data class AnthropicUsage(
    /** Input after the last cache breakpoint only; cache reads and writes are counted apart. */
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("cache_creation_input_tokens") val cacheCreationInputTokens: Long? = null,
    @SerialName("cache_read_input_tokens") val cacheReadInputTokens: Long? = null,
)

/** The whole prompt: uncached input plus the tokens written to and read from the cache. */
private fun AnthropicUsage.promptTokens(): Long? =
    inputTokens?.let { it + (cacheCreationInputTokens ?: 0L) + (cacheReadInputTokens ?: 0L) }

@Serializable
private data class GeminiGenerateContentRequest(
    val contents: List<GeminiContent>,
    val generationConfig: GeminiGenerationConfig? = null,
)

@Serializable
private data class GeminiGenerationConfig(
    val thinkingConfig: GeminiThinkingConfig? = null,
    val maxOutputTokens: Int? = null,
)

@Serializable
private data class GeminiThinkingConfig(
    val includeThoughts: Boolean? = null,
    val thinkingLevel: String? = null,
    val thinkingBudget: Int? = null,
)

@Serializable
private data class GeminiError(val message: String? = null)

@Serializable
private data class GeminiContent(
    val parts: List<GeminiPart> = emptyList(),
)

@Serializable
private data class GeminiPart(
    val text: String? = null,
    val thought: Boolean? = null,
)

@Serializable
private data class GeminiGenerateContentResponse(
    val candidates: List<GeminiCandidate> = emptyList(),
    val usageMetadata: GeminiUsageMetadata? = null,
    val error: GeminiError? = null,
)

@Serializable
private data class GeminiCandidate(
    val content: GeminiContent? = null,
    val finishReason: String? = null,
)

/** Only a natural stop is a complete answer; MAX_TOKENS, SAFETY, RECITATION and the like are not. */
private fun requireCompleteGeminiFinish(finishReason: String, usage: GeminiUsageMetadata?, answered: String) {
    when (finishReason) {
        "STOP", "FINISH_REASON_UNSPECIFIED" -> Unit
        "MAX_TOKENS" -> throw OutputTruncatedException(
            "Gemini response was truncated at the token limit; output is incomplete",
            usage?.promptTokenCount, usage?.billedOutputTokens, usage?.cachedContentTokenCount, partialText = answered,
        )
        else -> throw SpentGenerationFailure(
            "Gemini response stopped early ($finishReason); output is incomplete", null,
            usage?.promptTokenCount, usage?.billedOutputTokens, usage?.cachedContentTokenCount, partialText = answered,
        )
    }
}

@Serializable
private data class GeminiUsageMetadata(
    /** The whole prompt, [cachedContentTokenCount] included. */
    val promptTokenCount: Long? = null,
    val candidatesTokenCount: Long? = null,
    /** Thinking, which is billed as output and not part of [candidatesTokenCount]. */
    val thoughtsTokenCount: Long? = null,
    val cachedContentTokenCount: Long? = null,
) {
    /** Everything billed as output: the answer and the thinking. Null when neither was reported. */
    val billedOutputTokens: Long?
        get() = if (candidatesTokenCount == null && thoughtsTokenCount == null) null else (candidatesTokenCount ?: 0L) + (thoughtsTokenCount ?: 0L)
}

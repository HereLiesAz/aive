package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ModelChoice
import com.hereliesaz.geministrator.ModelChoiceProblem
import com.hereliesaz.geministrator.ModelChoices
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.mcp.McpToolOffer
import com.hereliesaz.geministrator.providers.PromptCacheCapabilities
import kotlin.concurrent.Volatile

/**
 * The text API of Source [sourceId] with the model and thinking the keeper chose for it ([ModelChoices]). The choice is read when a
 * generation begins, so a change needs no restart; work of several requests takes [pinned] once and keeps it, so that no run changes
 * models half way or is priced as another model.
 */
class ChosenModelApi internal constructor(
    private val sourceId: String,
    private val choice: () -> ModelChoice = { ModelChoices.of(sourceId) },
    private val build: (ModelChoice) -> ToolCallingTextGenerationApi,
) : ToolCallingTextGenerationApi {
    private class Built(val choice: ModelChoice, val api: ToolCallingTextGenerationApi)

    // Built at once, so a Source that cannot be used (no key, a bad address) says so where it is made and not at its first request.
    @Volatile
    private var built: Built = choice().let { Built(it, build(it)) }

    /** The API for the choice as it stands; the same one while the choice is, so what a model refused is asked of it once. */
    override fun pinned(): ToolCallingTextGenerationApi {
        val now = choice()
        built.let { if (it.choice == now) return it.api }
        return build(now).also { built = Built(now, it) }
    }

    /**
     * With nothing chosen by the keeper: the usual model, then those of this Source that are listed at no higher a price. A dearer one
     * is never the app's to choose, nor one whose price is unknown.
     */
    override val choosableModels: List<String>
        get() {
            val usual = modelId?.takeIf { choice().isDefault } ?: return emptyList()
            return listOf(usual) + com.hereliesaz.geministrator.providers.ModelPriceTable.Default.noDearerThan(sourceId, usual)
        }

    override fun pinned(model: String?): ToolCallingTextGenerationApi =
        if (model == null || model == modelId || model !in choosableModels) pinned() else build(ModelChoice(model))

    override val modelId: String? get() = pinned().modelId
    override val billsPerToken: Boolean get() = pinned().billsPerToken
    override val promptCaching: PromptCacheCapabilities get() = pinned().promptCaching
    override val outputTokenCap: Int? get() = pinned().outputTokenCap
    override val advisoryInputUpperBound: Long? get() = pinned().advisoryInputUpperBound

    override suspend fun generateRunAccounted(prompt: String, maxOutputTokens: Int): TextGenerationResult =
        pinned().generateRunAccounted(prompt, maxOutputTokens)

    override suspend fun generate(prompt: String): TextGenerationResult = pinned().generate(prompt)

    override suspend fun generateWithBudget(prompt: String, maxOutputTokens: Int): TextGenerationResult =
        pinned().generateWithBudget(prompt, maxOutputTokens)

    override suspend fun generate(prompt: CacheablePrompt): TextGenerationResult = pinned().generate(prompt)

    override suspend fun stream(prompt: CacheablePrompt, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult =
        pinned().stream(prompt, onChunk)

    override suspend fun stream(prompt: String, onChunk: suspend (TextGenerationChunk) -> Unit): TextGenerationResult =
        pinned().stream(prompt, onChunk)

    override suspend fun converse(prompt: String, tools: List<McpToolOffer>, rounds: List<ToolRound>, allowTools: Boolean): ToolTurn =
        pinned().converse(prompt, tools, rounds, allowTools)

    override val streamsToolTurns: Boolean get() = pinned().streamsToolTurns

    override suspend fun streamConverse(
        prompt: String,
        tools: List<McpToolOffer>,
        rounds: List<ToolRound>,
        allowTools: Boolean,
        cached: CacheablePrompt?,
        onChunk: suspend (TextGenerationChunk) -> Unit,
    ): ToolTurn = pinned().streamConverse(prompt, tools, rounds, allowTools, cached, onChunk)
}

/** What a request says when a model refuses the amount of thinking chosen for [sourceId]. */
internal fun thinkingRefused(sourceId: String): () -> Unit = { ModelChoices.note(sourceId, ModelChoiceProblem.ThinkingRefused) }

/**
 * The four services with an API of their own. With no `model`, each uses what the keeper chose on its Source's page; a caller that names
 * one (a memory stage set to a model) gets that model, and the page's thinking, which was chosen for another, is left out.
 */
object NativeLlmApis {
    fun openAi(key: LlmApiKeyProvider, model: String? = null): ToolCallingTextGenerationApi =
        if (model != null) OpenAiResponsesApi(key, model) else chosen(ProviderCatalog.OPENAI_ID) { choice, refused ->
            OpenAiResponsesApi(key, choice.model ?: OpenAiResponsesApi.DEFAULT_MODEL, thinking = choice.amount, onThinkingRefused = refused)
        }

    fun anthropic(key: LlmApiKeyProvider, model: String? = null): ToolCallingTextGenerationApi =
        if (model != null) AnthropicMessagesApi(key, model) else chosen(ProviderCatalog.ANTHROPIC_ID) { choice, refused ->
            AnthropicMessagesApi(key, choice.model ?: AnthropicMessagesApi.DEFAULT_MODEL, thinking = choice.amount, onThinkingRefused = refused)
        }

    fun gemini(key: LlmApiKeyProvider, model: String? = null): ToolCallingTextGenerationApi =
        if (model != null) GeminiGenerateContentApi(key, model) else chosen(ProviderCatalog.GEMINI_ID) { choice, refused ->
            GeminiGenerateContentApi(key, choice.model ?: GeminiGenerateContentApi.DEFAULT_MODEL, thinking = choice.amount, onThinkingRefused = refused)
        }

    fun xai(key: LlmApiKeyProvider, model: String? = null): ToolCallingTextGenerationApi =
        if (model != null) XaiResponsesApi(key, model) else chosen(ProviderCatalog.XAI_ID) { choice, refused ->
            XaiResponsesApi(key, choice.model ?: XaiResponsesApi.DEFAULT_MODEL, thinking = choice.amount, onThinkingRefused = refused)
        }

    /** The model [sourceId] uses when none is chosen, or null when it is not one of the four. */
    fun usualModel(sourceId: String): String? = when (sourceId) {
        ProviderCatalog.OPENAI_ID -> OpenAiResponsesApi.DEFAULT_MODEL
        ProviderCatalog.ANTHROPIC_ID -> AnthropicMessagesApi.DEFAULT_MODEL
        ProviderCatalog.GEMINI_ID -> GeminiGenerateContentApi.DEFAULT_MODEL
        ProviderCatalog.XAI_ID -> XaiResponsesApi.DEFAULT_MODEL
        else -> null
    }

    private fun chosen(sourceId: String, build: (ModelChoice, () -> Unit) -> ToolCallingTextGenerationApi) =
        ChosenModelApi(sourceId) { build(it, thinkingRefused(sourceId)) }
}

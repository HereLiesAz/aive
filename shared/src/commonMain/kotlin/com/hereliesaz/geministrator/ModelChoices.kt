package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.geministrator.azphalt.StoreLlmProviders
import com.hereliesaz.geministrator.providers.MyEndpoints
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile

/** How much a model thinks before it answers, least to most, by the word most services use for it. Each wire says it its own way. */
enum class ThinkingAmount(val word: String) {
    Off("none"), Minimal("minimal"), Low("low"), Medium("medium"), High("high"), XHigh("xhigh"), Max("max");

    companion object {
        fun of(word: String?): ThinkingAmount? = entries.firstOrNull { it.word == word }
    }
}

/**
 * What the keeper chose for one Source. Null means "as it comes": the app's usual model, the service's usual thinking. [thinking] is a word
 * rather than a [ThinkingAmount] because a command-line agent may have words of its own and a chat site shows names.
 */
data class ModelChoice(val model: String? = null, val thinking: String? = null) {
    val amount: ThinkingAmount? get() = ThinkingAmount.of(thinking)
    val isDefault: Boolean get() = model == null && thinking == null

    companion object {
        val AsItComes = ModelChoice()
    }
}

/** How a Source is asked for a model: in an API request, with a command-line flag, or by its name on the chat site's own page. */
enum class ModelChoiceKind { Api, Cli, Web }

/** Why the last ask did not go the way it was chosen. The ask itself went ahead without the choice. */
enum class ModelChoiceProblem { ThinkingRefused, ModelNotOnPage, ThinkingNotOnPage }

/**
 * The model and the amount of thinking the keeper chose for each Source, by Source id. Kept in the app's durable UI state, like
 * [ProviderEnablement], and read the same careful way: a store that cannot be reached reads as "nothing chosen". A run keeps the choice it
 * began with; a change is used from the next one.
 */
object ModelChoices {
    private const val KEY = "sources.models"
    private const val MAX_CHARS = 200

    private var override: DurableUiStateStore? = null
    private var loaded = false
    private var choices: Map<String, ModelChoice> by mutableStateOf(emptyMap())
    private var problems: Map<String, ModelChoiceProblem> by mutableStateOf(emptyMap())

    private fun store(): DurableUiStateStore? = override ?: runCatching { DurableUiState.store }.getOrNull()

    private fun load() {
        if (loaded) return
        loaded = true
        choices = runCatching { store()?.getString(KEY)?.let(::decode) }.getOrNull().orEmpty()
    }

    /** Tests: read [store] (null: the app's own) and forget what was loaded. */
    internal fun useStore(store: DurableUiStateStore?) {
        override = store
        loaded = false
        choices = emptyMap()
        problems = emptyMap()
    }

    /** What was chosen for [sourceId]. Read in composition, it recomposes when the choice changes. */
    fun of(sourceId: String): ModelChoice {
        load()
        return choices[sourceId] ?: ModelChoice.AsItComes
    }

    /** Chooses [model] for [sourceId], or its usual one with null. False, and nothing kept, when it is not a name that Source could take. */
    fun setModel(sourceId: String, model: String?): Boolean {
        val clean = model?.let { cleanModel(sourceId, it) ?: return false }
        change(sourceId, of(sourceId).copy(model = clean))
        return true
    }

    /** Chooses the amount of thinking for [sourceId], or its usual one with null. False when it is not a word that Source could take. */
    fun setThinking(sourceId: String, thinking: String?): Boolean {
        val clean = thinking?.let { cleanThinking(sourceId, it) ?: return false }
        change(sourceId, of(sourceId).copy(thinking = clean))
        return true
    }

    /** Forgets what was chosen for [sourceId]: it was removed. */
    fun clear(sourceId: String) = change(sourceId, ModelChoice.AsItComes)

    private fun change(sourceId: String, choice: ModelChoice) {
        load()
        problems = problems - sourceId
        val next = if (choice.isDefault) choices - sourceId else choices + (sourceId to choice)
        if (next == choices) return
        choices = next
        runCatching { store()?.putString(KEY, encode(next)) }
    }

    /** What went wrong with [sourceId]'s choice the last time it was used; cleared when the choice changes. */
    fun problem(sourceId: String): ModelChoiceProblem? = problems[sourceId]

    /** Notes [problem] for [sourceId]'s page (null: it worked) and, when it is new, says it in the log. */
    fun note(sourceId: String, problem: ModelChoiceProblem?) {
        if (problems[sourceId] == problem) return
        problems = if (problem == null) problems - sourceId else problems + (sourceId to problem)
        if (problem == null) return
        val name = runCatching { ProviderCatalog.entry(sourceId)?.displayName }.getOrNull() ?: sourceId
        val choice = of(sourceId)
        val said = when (problem) {
            ModelChoiceProblem.ThinkingRefused -> "$name does not take the thinking amount chosen for it (${choice.thinking}) with this model, so it was asked without one."
            ModelChoiceProblem.ModelNotOnPage -> "$name's page showed no model named ${choice.model}, so its own choice answered."
            ModelChoiceProblem.ThinkingNotOnPage -> "$name's page showed nothing named ${choice.thinking}, so it thought as it usually does."
        }
        runCatching { com.hereliesaz.geministrator.log.AppLog.record("Sources", said) }
    }

    private val API_MODEL = Regex("\\S+")
    private val GEMINI_MODEL = Regex("[A-Za-z0-9._-]+")
    /** A flag's value: plain id characters, and never something a program could read as another flag. */
    private val CLI_MODEL = Regex("[A-Za-z0-9@~][A-Za-z0-9@~._:/+-]*")
    private val WORD = Regex("[a-z][a-z0-9-]{0,31}")

    internal fun cleanModel(sourceId: String, text: String): String? {
        val typed = text.trim()
        if (typed.isEmpty() || typed.length > MAX_CHARS || typed.any(Char::isISOControl)) return null
        return when (modelChoiceKind(sourceId)) {
            ModelChoiceKind.Web -> typed
            ModelChoiceKind.Cli -> typed.takeIf(CLI_MODEL::matches)
            ModelChoiceKind.Api ->
                // Google's list names a model "models/<id>"; the id alone goes in the address.
                if (sourceId == ProviderCatalog.GEMINI_ID) typed.removePrefix("models/").takeIf { GEMINI_MODEL.matches(it) && it.any { c -> c != '.' } }
                else typed.takeIf(API_MODEL::matches)
            null -> null
        }
    }

    internal fun cleanThinking(sourceId: String, text: String): String? {
        val typed = text.trim()
        return when (modelChoiceKind(sourceId)) {
            ModelChoiceKind.Web -> typed.takeIf { it.isNotEmpty() && it.length <= MAX_CHARS && it.none(Char::isISOControl) }
            ModelChoiceKind.Cli -> typed.takeIf(WORD::matches)
            ModelChoiceKind.Api -> ThinkingAmount.of(typed)?.word
            null -> null
        }
    }

    private fun encode(choices: Map<String, ModelChoice>): String = buildJsonObject {
        choices.entries.sortedBy { it.key }.forEach { (id, choice) ->
            put(id, buildJsonObject {
                choice.model?.let { put("model", it) }
                choice.thinking?.let { put("thinking", it) }
            })
        }
    }.toString()

    /** Read back through the same checks as a new choice: the text ends up in addresses and command lines. */
    private fun decode(text: String): Map<String, ModelChoice> =
        (Json.parseToJsonElement(text) as JsonObject).mapNotNull { (id, value) ->
            val saved = value as? JsonObject ?: return@mapNotNull null
            fun field(name: String) = (saved[name] as? JsonPrimitive)?.contentOrNull
            val choice = ModelChoice(field("model")?.let { cleanModel(id, it) }, field("thinking")?.let { cleanThinking(id, it) })
            (id to choice).takeUnless { choice.isDefault }
        }.toMap()
}

/** OpenCode run on GitHub Actions: no Source of its own, so its model is chosen beside the OpenCode program's. */
const val OPENCODE_ACTIONS_ID: String = "opencode"

/** The hosted services that speak the common chat format and serve more than one model. */
private val CHAT_SERVICES: Set<String> = with(ProviderCatalog) {
    setOf(
        DEEPSEEK_ID, GROQ_ID, CEREBRAS_ID, MISTRAL_ID, HUGGING_FACE_ID, OPENROUTER_ID, TOGETHER_ID, FIREWORKS_ID, PERPLEXITY_ID, COHERE_ID,
        NVIDIA_ID, SAMBANOVA_ID, LIQUID_ID, OLLAMA_CLOUD_ID, ZAI_ID, META_ID, CLOUDFLARE_ID, KILO_ID, LLM7_ID, OVHCLOUD_ID, BLOCKRUN_ID,
    )
}

private val NATIVE_SERVICES: Set<String> =
    setOf(ProviderCatalog.OPENAI_ID, ProviderCatalog.ANTHROPIC_ID, ProviderCatalog.GEMINI_ID, ProviderCatalog.XAI_ID)

/** How [sourceId] is asked for a model, or null where there is nothing to choose (one fixed agent, a visitor's page, a model on this device). */
fun modelChoiceKind(sourceId: String): ModelChoiceKind? = when {
    sourceId == OPENCODE_ACTIONS_ID || CliAgentSpecs.byId(sourceId) != null -> ModelChoiceKind.Cli
    WebVendor.byProviderId(sourceId) != null -> ModelChoiceKind.Web
    sourceId in NATIVE_SERVICES || sourceId in CHAT_SERVICES || MyEndpoints.isMyEndpoint(sourceId) -> ModelChoiceKind.Api
    runCatching { StoreLlmProviders.all().any { it.providerId == sourceId && "openai-chat" in it.protocols } }.getOrDefault(false) -> ModelChoiceKind.Api
    else -> null
}

/**
 * The words to offer for the amount of thinking. [documented] is false where the service does not say whether it takes one: it may then
 * ignore the choice without a word, and the page says so.
 */
data class ThinkingOffer(val words: List<String>, val documented: Boolean = true)

/** What to offer for [sourceId], given what its own list said of the chosen model ([listed], null when it said nothing). */
fun thinkingOffer(sourceId: String, listed: ListedModel? = null): ThinkingOffer {
    listed?.thinking?.let { return ThinkingOffer(it) }
    fun offer(vararg amounts: ThinkingAmount) = ThinkingOffer(amounts.map(ThinkingAmount::word))
    if (modelChoiceKind(sourceId) == ModelChoiceKind.Cli) return ThinkingOffer(CliAgentSpecs.byId(sourceId)?.models?.thinkingWords.orEmpty())
    if (modelChoiceKind(sourceId) != ModelChoiceKind.Api) return ThinkingOffer(emptyList())
    return when (sourceId) {
        ProviderCatalog.OPENAI_ID, ProviderCatalog.ANTHROPIC_ID, ProviderCatalog.OPENROUTER_ID ->
            offer(ThinkingAmount.Off, ThinkingAmount.Low, ThinkingAmount.Medium, ThinkingAmount.High, ThinkingAmount.XHigh, ThinkingAmount.Max)
        ProviderCatalog.XAI_ID -> offer(ThinkingAmount.Low, ThinkingAmount.Medium, ThinkingAmount.High, ThinkingAmount.XHigh)
        ProviderCatalog.GEMINI_ID, ProviderCatalog.GROQ_ID, ProviderCatalog.CEREBRAS_ID, ProviderCatalog.MISTRAL_ID,
        ProviderCatalog.TOGETHER_ID, ProviderCatalog.FIREWORKS_ID,
        -> offer(ThinkingAmount.Low, ThinkingAmount.Medium, ThinkingAmount.High)
        ProviderCatalog.OLLAMA_CLOUD_ID -> offer(ThinkingAmount.Off, ThinkingAmount.Low, ThinkingAmount.Medium, ThinkingAmount.High)
        ProviderCatalog.DEEPSEEK_ID -> offer(ThinkingAmount.Off, ThinkingAmount.Low, ThinkingAmount.High, ThinkingAmount.Max)
        ProviderCatalog.COHERE_ID -> offer(ThinkingAmount.Off, ThinkingAmount.High)
        // Z.ai has a switch, not amounts: it thinks unless told not to.
        ProviderCatalog.ZAI_ID -> offer(ThinkingAmount.Off)
        else -> offer(ThinkingAmount.Low, ThinkingAmount.Medium, ThinkingAmount.High).copy(documented = false)
    }
}

/** A model a Source listed. [thinking] holds the amounts it takes, empty for none, null when the list does not say. */
data class ListedModel(val id: String, val name: String = id, val thinking: List<String>? = null)

/** Asks a hosted Source which models its key can use, and says which one it uses when none is chosen. */
interface ModelLister {
    fun usualModel(sourceId: String): String?

    /** The models [sourceId] serves now. Throws when it could not be asked. */
    suspend fun models(sourceId: String): List<ListedModel>
}

/** The platform's [ModelLister], set at start-up; null where there is none (a model is then typed). */
object ModelListHost {
    @Volatile
    var lister: ModelLister? = null
}

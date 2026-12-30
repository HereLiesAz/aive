package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.ThinkingAmount
import com.hereliesaz.geministrator.net.HttpStatusFailure
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile

/**
 * The amount of thinking [chosen] for one API's requests. Models differ in the amounts they take, and a list in the app would age, so the
 * service is asked: when it refuses a request over the option itself (the refusal matches [names]), the request goes once more without it.
 * If that works, the option was the trouble: it is not sent again, and [onRefused] says so. Nested inside [withReasoningFallback], whose
 * own option (a summary of the thinking) is a separate matter.
 */
internal class ThinkingOption(
    chosen: ThinkingAmount?,
    private val names: Regex,
    private val onRefused: () -> Unit,
) {
    @Volatile
    private var amount: ThinkingAmount? = chosen

    suspend fun <T> ask(attempt: suspend (ThinkingAmount?) -> T): T {
        val asked = amount ?: return attempt(null)
        try {
            return attempt(asked)
        } catch (refused: IllegalStateException) {
            if (!refuses(refused)) throw refused
        }
        val result = attempt(null)
        amount = null
        onRefused()
        return result
    }

    /** True when [failure] is a refusal of the amount of thinking, and one was being asked for. */
    fun refuses(failure: Throwable): Boolean {
        val status = (failure as? HttpStatusFailure)?.status ?: (failure as? StreamRejected)?.status
        return amount != null && (status == 400 || status == 422) && names.containsMatchIn(failure.message.orEmpty())
    }
}

/** [this] request with [fields] added, or replaced. */
internal fun JsonObject.with(fields: Map<String, JsonElement>): JsonObject = if (fields.isEmpty()) this else JsonObject(this + fields)

/** How an OpenAI-compatible service is told how much to think: the common format has no one way. */
enum class ThinkingWire {
    /** `reasoning_effort`, a word. */
    Effort,

    /** OpenRouter's `reasoning: {effort}`. */
    Nested,

    /** `reasoning_effort`, with `thinking: {type: disabled}` for none (DeepSeek). */
    EffortOrSwitch,

    /** Only `thinking: {type}`, on or off (Z.ai). */
    Switch,
    ;

    internal fun fields(amount: ThinkingAmount?): Map<String, JsonElement> {
        if (amount == null) return emptyMap()
        fun switch(on: Boolean) = mapOf("thinking" to buildJsonObject { put("type", if (on) "enabled" else "disabled") })
        val effort = mapOf("reasoning_effort" to JsonPrimitive(amount.word))
        return when (this) {
            Effort -> effort
            Nested -> mapOf("reasoning" to buildJsonObject { put("effort", amount.word) })
            EffortOrSwitch -> if (amount == ThinkingAmount.Off) switch(false) else effort
            Switch -> switch(amount != ThinkingAmount.Off)
        }
    }

    companion object {
        fun of(sourceId: String): ThinkingWire = when (sourceId) {
            ProviderCatalog.OPENROUTER_ID -> Nested
            ProviderCatalog.DEEPSEEK_ID -> EffortOrSwitch
            ProviderCatalog.ZAI_ID -> Switch
            else -> Effort
        }
    }
}

package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.Sha256
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Text replay (docs/architecture/PROCEDURAL_MEMORY.md, section 11). A replayable habit is a text template
 * generalised, with no model, from several accepted runs of one task class. Everything here is pure.
 */

/** One text input to a task, by the label it arrives under (an upstream artifact). */
@Serializable
data class ReplayContextItem(val label: String, val text: String)

/** What a task is given: the three things a slot may be bound from. */
@Serializable
data class ReplayInputs(
    val objective: String,
    val criteria: List<String> = emptyList(),
    val context: List<ReplayContextItem> = emptyList(),
)

/** One earlier, accepted, text-only run of a task class: what it was given and what it produced. */
@Serializable
data class ReplaySourceRun(
    val workflowRunId: String,
    val taskRunId: String,
    val attempt: Int,
    val roleId: String,
    val inputs: ReplayInputs,
    val artifactKind: String,
    val output: String,
    val promptTokens: Long,
    val outputTokens: Long,
    val atEpochMillis: Long,
) {
    val shape: String get() = ReplayShape.parse(inputs.objective).shape
    val criteriaShape: String get() = ReplayShape.criteriaShape(inputs.criteria)

    /** Runs of one class share a role, an objective shape and a set of criteria shapes. */
    val classId: String get() = ReplayShape.classId(roleId, inputs)
}

/** Reads a task objective as a shape (its fixed words) and spans (the parts that vary). */
object ReplayShape {
    data class Parsed(val shape: String, val spans: List<String>)

    private val white = Regex("\\s+")

    /**
     * A word is a varying span when it has a digit, an underscore, a dot, a slash or an at sign, is
     * quoted, or is capitalised away from the start of a sentence. Neighbouring such words are one
     * span. The shape is the other words in lower case with `_` where a span was.
     */
    fun parse(objective: String): Parsed {
        val tokens = objective.trim().split(white).filter { it.isNotEmpty() }
        val shape = ArrayList<String>()
        val spans = ArrayList<String>()
        var run = ArrayList<String>()
        fun flush() {
            if (run.isNotEmpty()) {
                spans += run.joinToString(" ")
                shape += "_"
                run = ArrayList()
            }
        }
        var sentenceStart = true
        for (raw in tokens) {
            val core = raw.trim('"', '\'', '(', ')', '[', ']').trimEnd('.', ',', ';', ':', '!', '?')
            val variable = core.isNotEmpty() && (
                core.any { it.isDigit() } || core.contains('_') || core.contains('@') ||
                    core.contains('/') || core.contains('.') || raw.startsWith("\"") ||
                    (core[0].isUpperCase() && !sentenceStart)
                )
            if (variable) {
                run += core
            } else {
                flush()
                shape += raw.lowercase().trimEnd('.', ',', ';', ':', '!', '?')
            }
            sentenceStart = raw.endsWith(".") || raw.endsWith("!") || raw.endsWith("?")
        }
        flush()
        return Parsed(shape.joinToString(" "), spans)
    }

    /** The criteria with numbers masked, sorted: two tasks with the same checks have the same shape. */
    fun criteriaShape(criteria: List<String>): String =
        criteria.map { it.lowercase().replace(Regex("[0-9]+"), "#").trim() }.sorted().joinToString("|")

    fun classId(roleId: String, inputs: ReplayInputs): String =
        "replay-" + roleId + "-" +
            Sha256.hex((parse(inputs.objective).shape + "|" + criteriaShape(inputs.criteria)).encodeToByteArray()).take(12)
}

@Serializable
enum class ReplaySlotType {
    Number,
    Date,
    Identifier,
    Phrase,
    ;

    fun accepts(value: String): Boolean = when (this) {
        Number -> NUMBER.matches(value)
        Date -> DATE.matches(value)
        Identifier -> IDENTIFIER.matches(value)
        Phrase -> value.isNotBlank() && !value.contains('\n') && value.trim().split(Regex("\\s+")).size <= MAX_PHRASE_WORDS
    }

    companion object {
        const val MAX_PHRASE_WORDS = 12
        private val NUMBER = Regex("-?\\d+(?:[.,]\\d+)*%?")
        private val DATE = Regex("\\d{4}-\\d{2}-\\d{2}|\\d{1,2}/\\d{1,2}/\\d{2,4}")
        private val IDENTIFIER = Regex("[A-Za-z0-9_.:#@/-]+")

        /** The most specific type every value fits. */
        fun inferred(values: List<String>): ReplaySlotType =
            entries.first { type -> values.all { type.accepts(it) } }
    }
}

/** Where a slot's value comes from in a new task. A binder is kept only if it reproduces every source run. */
@Serializable
sealed interface ReplayBinder {
    @Serializable
    @SerialName("objective")
    data class ObjectiveSpan(val index: Int) : ReplayBinder

    @Serializable
    @SerialName("criterion")
    data class CriterionToken(val criterion: Int, val token: Int) : ReplayBinder

    @Serializable
    @SerialName("context")
    data class ContextField(val label: String, val key: String) : ReplayBinder

    @Serializable
    @SerialName("literal")
    data class Literal(val value: String) : ReplayBinder
}

internal fun criterionTokens(text: String): List<String> =
    text.split(Regex("\\s+")).map { it.trim('"', '\'', '(', ')').trimEnd('.', ',', ';', ':', '!', '?') }.filter { it.isNotEmpty() }

internal fun contextFieldKeys(text: String): List<String> =
    Regex("(?m)^\\s*([A-Za-z][A-Za-z0-9 _-]{0,30}?)\\s*:\\s*\\S").findAll(text).map { it.groupValues[1].trim() }.distinct().toList()

/** The value [this] binder names in [inputs], or null when the new task has none. */
fun ReplayBinder.resolve(inputs: ReplayInputs): String? = when (this) {
    is ReplayBinder.ObjectiveSpan -> ReplayShape.parse(inputs.objective).spans.getOrNull(index)
    is ReplayBinder.CriterionToken -> inputs.criteria.getOrNull(criterion)?.let(::criterionTokens)?.getOrNull(token)
    is ReplayBinder.ContextField -> inputs.context.firstOrNull { it.label == label }?.text?.let { text ->
        Regex("(?im)^\\s*" + Regex.escape(key) + "\\s*:\\s*(.+)$").find(text)?.groupValues?.get(1)?.trim()
    }
    is ReplayBinder.Literal -> value
}

@Serializable
data class ReplaySlot(val index: Int, val type: ReplaySlotType, val binder: ReplayBinder)

/**
 * The text skeleton of a task class. [parts] has one more element than [slots]: the text before the first
 * slot, between slots, and after the last.
 */
@Serializable
data class ReplayTemplate(
    val id: String,
    val roleId: String,
    val shape: String,
    val criteriaShape: String,
    val artifactKind: String,
    val parts: List<String>,
    val slots: List<ReplaySlot>,
    val sourceRuns: Int,
    val avgPromptTokens: Long,
    val avgOutputTokens: Long,
    val digest: String,
) {
    /** The estimate of what one replay saves: an average run's prompt plus its output. */
    val tokensAvoided: Long get() = avgPromptTokens + avgOutputTokens

    fun digestNow(): String = digestOf(id, roleId, shape, criteriaShape, artifactKind, parts, slots)

    /** The text for [inputs], or null when a slot has no value or one of the wrong type. */
    fun render(inputs: ReplayInputs): String? {
        val out = StringBuilder(parts.first())
        for (slot in slots) {
            val value = slot.binder.resolve(inputs)?.trim() ?: return null
            if (!slot.type.accepts(value)) return null
            out.append(value).append(parts[slot.index + 1])
        }
        return out.toString()
    }

    companion object {
        fun digestOf(
            id: String,
            roleId: String,
            shape: String,
            criteriaShape: String,
            artifactKind: String,
            parts: List<String>,
            slots: List<ReplaySlot>,
        ): String = Sha256.hex(
            listOf(id, roleId, shape, criteriaShape, artifactKind, parts.joinToString("\u0002"), slots.joinToString("\u0002") { "${it.index}:${it.type}:${it.binder}" })
                .joinToString("\u0001").encodeToByteArray(),
        )
    }
}

enum class ReplayRejectionReason {
    TooFewRuns,
    MixedRuns,
    NotTextOnly,
    TooLong,
    OptionalSpan,
    FreeFormSpan,
    SkeletonTooSmall,
    UnboundSlot,
    CodeOrCommand,
    UrlNotNamed,
    SecretLooking,
    SlashCommand,
}

sealed interface ReplayGeneralization {
    data class Made(val template: ReplayTemplate) : ReplayGeneralization
    data class Rejected(val reason: ReplayRejectionReason, val detail: String) : ReplayGeneralization
}

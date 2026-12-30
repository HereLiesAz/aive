package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.characterCount
import com.hereliesaz.geministrator.memory.stableHash
import kotlinx.serialization.Serializable

/**
 * [Verification] receipts are written after the fact, one per verified or rejected execution, as
 * new records beside the original receipt. A receipt is never rewritten. A [Flag] receipt carries a
 * model's or the keeper's own words about the habit named by its operation (see [ProcedureTraceFlag]);
 * it records no execution and is never counted as a use. A [Deliberation] receipt is the conscious
 * layer's written decision about a habit (see [ProcedureTraceDeliberation]); it too is never a use.
 */
@Serializable
enum class ProcedureTracePhase { Dispatch, Reconcile, Verification, Flag, Deliberation }

/** Who wrote a flag: the model that used the habit, a model that handled its results, or the keeper. */
@Serializable
enum class ProcedureFlagSource { Used, Handled, Keeper }

/** What a deliberation decided about a habit. */
@Serializable
enum class ProcedureDeliberationOutcome {
    /** The habit stands. The contrast that prompted this is answered, and only new evidence reopens it. */
    Stands,

    /**
     * The habit stays, and wherever its cue appears the offer shows this decision and its
     * alternative first. It only informs and redirects; it never hides or blocks the habit
     * (docs/architecture/HABITS_AS_MEMORY.md, section 5). When the alternative names an operation,
     * the offer also says how often that operation has been used since.
     */
    Overrides,
}

/**
 * A model's or the keeper's written decision about a habit, in its own words and kept as data. It
 * is how a contrast is answered (docs/architecture/HABITS_AS_MEMORY.md, section 4): nothing
 * answers one without it, and it never edits the habit in place.
 */
@Serializable
data class ProcedureTraceDeliberation(
    val outcome: ProcedureDeliberationOutcome,
    /** The author's role id, or `keeper`. */
    val author: String,
    val text: String,
    /** What to do instead, in the author's words. Required for [ProcedureDeliberationOutcome.Overrides]. */
    val alternative: String? = null,
    /** The alternative as a named operation, when it is one (for example `github-action:ci-v2.yml`). */
    val alternativeOperation: String? = null,
) {
    init {
        require(author.isNotBlank() && author.characterCount() <= 128) { "Invalid deliberation author" }
        require(text.isNotBlank()) { "A deliberation says something" }
        if (outcome == ProcedureDeliberationOutcome.Overrides) {
            require(!alternative.isNullOrBlank()) { "An override names its alternative" }
            require(alternativeOperation == null || alternativeOperation.matches(ProcedureTrace.OPERATION)) {
                "Invalid alternative operation"
            }
        } else {
            require(alternative == null && alternativeOperation == null) { "Only an override has an alternative" }
        }
    }
}

/**
 * A warning in the author's own words, kept as data. It is never an instruction, never changes what
 * a habit may do, and is shown quoted with its author (docs/architecture/HABITS_AS_MEMORY.md, 5.2).
 */
@Serializable
data class ProcedureTraceFlag(
    val source: ProcedureFlagSource,
    /** The author's role id, or `keeper`. */
    val author: String,
    val text: String,
    /** The author had untrusted content in front of it when it wrote this. */
    val tainted: Boolean = false,
) {
    init {
        require(author.isNotBlank() && author.characterCount() <= 128) { "Invalid flag author" }
        require(text.isNotBlank()) { "A flag says something" }
    }
}

@Serializable
enum class ProcedureTraceOutcome { Running, Verifying, Completed, Failed, Threw }

/**
 * Whether an independent reviewer later approved the work. An executor reporting Completed is
 * never verification: a receipt is born [Unknown] and only a verifying task's verdict changes it
 * (workflow/ProcedureVerification.kt).
 */
@Serializable
enum class ProcedureTraceVerification { Unknown, Verified, Rejected }

/**
 * One allowlisted, typed value the executor was configured with: a number, a flag, or a single
 * short token. Free text, paths and anything key-shaped are never captured, so a slot can only be
 * the kind of varying filler that repeated runs of one operation share a frame around.
 */
@Serializable
data class ProcedureTraceSlot(
    val name: String,
    val type: ProcedureParameterType,
    val value: String,
) {
    init {
        require(name.matches(NAME)) { "Invalid slot name" }
        when (type) {
            ProcedureParameterType.Integer -> require(value.matches(INTEGER)) { "Invalid integer slot" }
            ProcedureParameterType.Boolean -> require(value == "true" || value == "false") { "Invalid boolean slot" }
            ProcedureParameterType.Identifier ->
                require(value.matches(IDENTIFIER) && !looksLikeKey(value)) { "Invalid identifier slot" }
            else -> throw IllegalArgumentException("Slot type $type is not captured")
        }
    }

    companion object {
        val NAME = Regex("[a-z][a-z0-9_]{0,63}")
        val INTEGER = Regex("-?[0-9]{1,18}")
        val IDENTIFIER = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,39}")
        const val MAX_SLOTS = 16

        /** A long run with no separator reads as a key, not a name. */
        fun looksLikeKey(value: String): Boolean =
            value.characterCount() >= 20 && value.none { it == '.' || it == '-' || it == '_' || it == '/' }
    }
}

/** The steps done one after another after a folded run, in the order they finished. */
@Serializable
data class ProcedureFoldSteps(
    val operations: List<String>,
    /** How many of them, from the first, went without one failing or being turned back: the most of any time they were done. */
    val clean: Int,
    /** When each last finished. */
    val at: List<Long>,
)

/**
 * The runs a receipt stands for, when it stands for more than itself: every one the same operation with the same values, ended the
 * same way. The receipt itself is the newest run's; its verification is every run's. The native core folds runs as they are written
 * (`aive_memory::habits::fold`; docs/architecture/HABITS_AS_MEMORY.md, section 10) and checks what is stored; Kotlin only carries it.
 */
@Serializable
data class ProcedureTraceFold(
    val uses: Int,
    val firstAtEpochMillis: Long,
    /** When the newest runs finished, newest first. */
    val newestAtEpochMillis: List<Long>,
    /** What followed these runs, the same operations in the same order once. */
    val followedBy: List<ProcedureFoldSteps> = emptyList(),
) {
    init {
        require(uses >= 1 && newestAtEpochMillis.isNotEmpty()) { "A folded receipt stands for runs" }
    }
}

@Serializable
data class ProcedureTrace(
    val workflowId: String,
    val projectId: String,
    val taskRunId: String,
    val taskDefinitionId: String,
    val attempt: Int,
    val phase: ProcedureTracePhase,
    val executorKind: String,
    val outcome: ProcedureTraceOutcome,
    val artifactKinds: List<String> = emptyList(),
    val artifactCount: Int = 0,
    val recordedAtEpochMillis: Long,
    /**
     * The executor's configured target by name (for example `github-action:ci.yml`), or null when it
     * has none that is safe to keep. Never a command, script source or input text.
     */
    val operation: String? = null,
    /** Allowlisted typed values the executor was configured with, sorted by name. */
    val slots: List<ProcedureTraceSlot> = emptyList(),
    val verification: ProcedureTraceVerification = ProcedureTraceVerification.Unknown,
    /** Present exactly on a [ProcedureTracePhase.Flag] receipt. */
    val flag: ProcedureTraceFlag? = null,
    /** Present exactly on a [ProcedureTracePhase.Deliberation] receipt. */
    val deliberation: ProcedureTraceDeliberation? = null,
    /**
     * Where the work was done, as the repository's `owner/name`, or null when the project has none
     * or it is not a plain name. A fact for the offer ("done in these repositories"); nothing
     * decides on it.
     */
    val environment: String? = null,
    /** Present exactly on a receipt that stands for folded runs. */
    val folded: ProcedureTraceFold? = null,
) {
    init {
        require((phase == ProcedureTracePhase.Flag) == (flag != null)) {
            "A flag is carried by, and only by, a Flag receipt"
        }
        require((phase == ProcedureTracePhase.Deliberation) == (deliberation != null)) {
            "A deliberation is carried by, and only by, a Deliberation receipt"
        }
        require(workflowId.isNotBlank() && projectId.isNotBlank())
        require(taskRunId.isNotBlank() && taskDefinitionId.isNotBlank())
        require(attempt >= 0 && artifactCount >= 0 && artifactKinds.size <= 32)
        require(operation == null || operation.matches(OPERATION)) { "Invalid operation name" }
        require(environment == null || environment.matches(ENVIRONMENT)) { "Invalid environment name" }
        require(slots.size <= ProcedureTraceSlot.MAX_SLOTS && slots.map { it.name }.distinct().size == slots.size) {
            "Slots must be unique and bounded"
        }
    }

    /** What an agent says of a habit is one receipt per habit and text: the same words about two habits are two receipts. */
    val receiptKey: String
        get() = "$workflowId:$taskRunId:$attempt:${phase.name}:${outcome.name}" +
            when (phase) {
                ProcedureTracePhase.Verification -> ":${verification.name}"
                ProcedureTracePhase.Flag -> ":${flag?.source?.name}:${operation.orEmpty()}:${stableHash(flag?.text.orEmpty())}"
                ProcedureTracePhase.Deliberation ->
                    ":${deliberation?.outcome?.name}:${operation.orEmpty()}:${stableHash(deliberation?.text.orEmpty())}"
                else -> ""
            }

    /** How many runs the receipt stands for. */
    val uses: Int get() = folded?.uses ?: 1

    /** The receipt as its own run wrote it, before that run was reviewed or others were folded into it: what its episode was made from. */
    fun asWritten(): ProcedureTrace =
        if (folded == null) this else copy(verification = ProcedureTraceVerification.Unknown, folded = null)

    /**
     * The text banked as the receipt's episode. Memory consolidates episodes whose frame matches and
     * whose fillers differ or agree, so the operation is the frame and the slot values are the
     * fillers. A receipt with neither reads exactly as it always did.
     */
    fun contextualSummary(): String =
        if (flag != null) {
            "Flag on ${operation ?: executorKind} (${flag.source.name.lowercase()}) by ${flag.author}: \"${flag.text}\""
        } else if (deliberation != null) {
            "Deliberation on ${operation ?: executorKind} (${deliberation.outcome.name.lowercase()}) by " +
                "${deliberation.author}: \"${deliberation.text}\"" +
                (deliberation.alternative?.let { " Instead: \"$it\"" } ?: "")
        } else "System executor $executorKind ${phase.name.lowercase()} reported ${outcome.name.lowercase()}. " +
            (operation?.let { "Operation: $it. " } ?: "") +
            (environment?.let { "Environment: $it. " } ?: "") +
            (slots.takeIf { it.isNotEmpty() }
                ?.let { "Slots: ${it.joinToString("; ") { slot -> "${slot.name}=${slot.value}" }}. " } ?: "") +
            "Verification: ${verification.name.lowercase()}. " +
            "Artifact count: $artifactCount; kinds: ${artifactKinds.joinToString(", ")}."

    companion object {
        val OPERATION = Regex("[a-z][a-z-]*:[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")
        val ENVIRONMENT = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}/[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
    }
}

fun interface ProcedureTraceSink {
    suspend fun record(trace: ProcedureTrace)
}

object NoOpProcedureTraceSink : ProcedureTraceSink {
    override suspend fun record(trace: ProcedureTrace) = Unit
}

/** Read-only view of a workflow bank's recorded receipts; empty when the workflow has no bank. */
fun interface ProcedureTraceReader {
    suspend fun traces(workflowId: String): List<ProcedureTrace>
}

object NoOpProcedureTraceReader : ProcedureTraceReader {
    override suspend fun traces(workflowId: String): List<ProcedureTrace> = emptyList()
}

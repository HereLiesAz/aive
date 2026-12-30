package com.hereliesaz.geministrator.workflow.improvement

import kotlinx.serialization.Serializable

/**
 * Where a Queen score line came from (docs/architecture/REWARD_LEARNING.md).
 * Only signals the agent cannot write itself may score.
 */
@Serializable
enum class ScoreArea {
    /** The Queen's plan: started as written, edited, or declined. */
    Plan,

    /** Her choice of worker for a step: passed, retried, or failed. */
    WorkerChoice,

    /** Her ruling on an Antagonist's plea, once its outcome shows. */
    AntagonistPlea,

    /** A mid-run suggestion: accepted ("Go ahead") or dismissed ("No thanks"). */
    Suggestion,

    /** End of the run: finished or not, total cost, and the keeper's verdict. */
    RunEnd,
}

@Serializable
enum class ScoreSignalSource {
    PlanDecision,
    TaskOutcome,
    AntagonistRulingOutcome,
    SuggestionDecision,
    KeeperVerdict,
    RunOutcome,
    Correction,
}

/**
 * One append-only score line for the Queen.
 * A line later proved wrong is never rewritten or deleted; instead, a new line
 * with [correctsId] set carries the delta.
 */
@Serializable
data class QueenScoreEntry(
    val id: String,
    val runId: String,
    val area: ScoreArea,
    val signal: ScoreSignalSource,
    /** Signed points; negative values penalise retries, failures, declines or wasted spend. */
    val points: Int,
    val atEpochMillis: Long,
    /** Identifier of the choice this score belongs to (e.g. task id, suggestion id, plea id). */
    val choiceRef: String,
    /** Short factual explanation shown in the breakdown. */
    val reason: String,
    /** When non-null, this entry adjusts an earlier entry without modifying or deleting it. */
    val correctsId: String? = null,
    /** Optional worker key (role/provider) scored separately for the app's own learning; never reduces the Queen's score. */
    val workerRef: String? = null,
    /** What makes this line one of a kind, so scoring the same thing again appends nothing. */
    val key: String? = null,
    /** The version of values [points] were given under ([ScoreValueEpoch]); 0 is the initial values. */
    val valuesVersion: Int = 0,
    /** On a run's outcome line: whether it finished (true) or failed (false); null on a stopped run, a run a provider's failure ended, and every other line. */
    val finished: Boolean? = null,
    /** On a run's outcome line: its retries, the provider's faults left out. */
    val retries: Int? = null,
    /** On the keeper's verdict line: whether they approved the result. */
    val approved: Boolean? = null,
)

/** Breakdown of a run's (or the Queen's overall) score, showing how and where it was earned. */
@Serializable
data class QueenScoreBreakdown(
    val runId: String?,
    val totalPoints: Int,
    val byArea: Map<ScoreArea, Int>,
    val entries: List<QueenScoreEntry>,
) {
    /** Human-readable breakdown for the Queen or keeper. */
    fun formatSummary(): String = buildString {
        append(if (runId == null) "Overall score: $totalPoints" else "Run $runId score: $totalPoints")
        if (byArea.isNotEmpty()) {
            append(" (")
            append(
                ScoreArea.entries
                    .filter { it in byArea }
                    .joinToString(", ") { "${it.name}: ${byArea.getValue(it)}" },
            )
            append(")")
        }
    }
}

/**
 * Append-only ledger of Queen score lines (docs/architecture/REWARD_LEARNING.md).
 * Nothing is rewritten or removed. Memory recall never reads or gates on this ledger.
 */
class QueenScoreLedger(initial: List<QueenScoreEntry> = emptyList()) {
    private val mutableEntries = initial.toMutableList()
    private var nextSeq: Long = initial.size.toLong() + 1L

    val entries: List<QueenScoreEntry> get() = mutableEntries.toList()

    fun record(
        runId: String,
        area: ScoreArea,
        signal: ScoreSignalSource,
        points: Int,
        atEpochMillis: Long,
        choiceRef: String,
        reason: String,
        workerRef: String? = null,
    ): QueenScoreEntry {
        val entry = QueenScoreEntry(
            id = "qs-${nextSeq++}",
            runId = runId,
            area = area,
            signal = signal,
            points = points,
            atEpochMillis = atEpochMillis,
            choiceRef = choiceRef,
            reason = reason.take(MAX_REASON_CHARS),
            workerRef = workerRef,
        )
        mutableEntries += entry
        return entry
    }

    /** Appends a correction line adjusting [originalId] by [deltaPoints] without modifying history. */
    fun correct(
        originalId: String,
        deltaPoints: Int,
        atEpochMillis: Long,
        reason: String,
    ): QueenScoreEntry? {
        val original = mutableEntries.firstOrNull { it.id == originalId } ?: return null
        val entry = QueenScoreEntry(
            id = "qs-${nextSeq++}",
            runId = original.runId,
            area = original.area,
            signal = ScoreSignalSource.Correction,
            points = deltaPoints,
            atEpochMillis = atEpochMillis,
            choiceRef = original.choiceRef,
            reason = reason.take(MAX_REASON_CHARS),
            correctsId = original.id,
            workerRef = original.workerRef,
        )
        mutableEntries += entry
        return entry
    }

    fun breakdownForRun(runId: String): QueenScoreBreakdown =
        buildBreakdown(runId, mutableEntries.filter { it.runId == runId })

    fun overallBreakdown(): QueenScoreBreakdown =
        buildBreakdown(null, mutableEntries.toList())

    private fun buildBreakdown(runId: String?, list: List<QueenScoreEntry>): QueenScoreBreakdown {
        val byArea = linkedMapOf<ScoreArea, Int>()
        var total = 0
        for (e in list) {
            total += e.points
            byArea[e.area] = (byArea[e.area] ?: 0) + e.points
        }
        return QueenScoreBreakdown(runId = runId, totalPoints = total, byArea = byArea, entries = list)
    }

    companion object {
        const val MAX_REASON_CHARS: Int = 240
    }
}

/** How a choice of worker is named in the record: the role, then the provider and the model that did it, as far as known. */
internal fun workerChoiceKey(roleId: String?, providerId: String?, model: String? = null): String =
    listOfNotNull(roleId?.let { "role:$it" }, providerId?.let { "provider:$it" }, model?.let { "$MODEL_PART$it" })
        .joinToString("|").ifEmpty { "worker:unknown" }

private const val MODEL_PART = "model:"

private const val ROLE_PART = "role:"
private const val HABIT_PART = "habit:"
private const val PROCEDURE_PART = "procedure:"

/** How a formed habit is named in the record: by the one operation it does again. */
internal fun habitChoiceKey(operation: String): String = HABIT_PART + operation

/** How a procedure (several formed habits in order) is named in the record. */
internal fun procedureChoiceKey(operations: List<String>): String = PROCEDURE_PART + operations.joinToString(">")

/** Whether two records of one step's outcome say it of the same thing: who did it, the habit it was, or the procedure it ended. */
internal fun sameKindOfChoice(one: String, other: String): Boolean =
    listOf(HABIT_PART, PROCEDURE_PART).all { one.startsWith(it) == other.startsWith(it) }

/** What the app is picking between, and so which part of a recorded choice it is picked by. One record serves them all. */
enum class ChoicePart {
    /** The role and the Source, whatever its model: a Source answers for all of its models. */
    Source,

    /** The role, whichever Source and model did its work. */
    Role,

    /** The choice as recorded: a model of a Source in a role, a habit, a procedure. */
    Whole;

    /** [choiceKey] as this part reads it, or null when it says nothing about it. */
    internal fun of(choiceKey: String): String? {
        val worker = !choiceKey.startsWith(HABIT_PART) && !choiceKey.startsWith(PROCEDURE_PART)
        return when (this) {
            Source -> choiceKey.substringBefore("|$MODEL_PART").takeIf { worker }
            Role -> choiceKey.substringBefore('|').takeIf { it.startsWith(ROLE_PART) }
            Whole -> choiceKey
        }
    }
}

/**
 * One task-choice outcome record for the app's side of reward learning
 * (docs/architecture/REWARD_LEARNING.md §"The app's side").
 */
@Serializable
data class ChoiceOutcomeRecord(
    val choiceKey: String,
    val runId: String,
    val taskId: String,
    val succeeded: Boolean,
    val retries: Int = 0,
    val costUsd: Double? = null,
    val atEpochMillis: Long,
    /** This step's earlier successes in [runId] no longer stand (it was tried again, or the keeper ran it again). They stay in the record. */
    val withdraws: Boolean = false,
    /** False for a finish only the agent reports, which says nothing until the keeper judges the run. */
    val checked: Boolean = true,
)

/**
 * The outcomes in [this] as they are believed now, to pick by [part]. Worked out from the whole record at every reading, never
 * kept: a success that was withdrawn later stops counting at once. While the keeper's latest verdict calls a run a poor result,
 * its successes count as failures; a finish no test or CI step checked counts only once its run has a verdict, as that verdict
 * says. A change of mind changes the reading.
 */
internal fun QueenScoreState.standingOutcomes(part: ChoicePart = ChoicePart.Source): ChoiceOutcomeLedger {
    val verdicts = scores.filter { it.approved != null }.associate { it.runId to it.approved }
    val standing = mutableListOf<ChoiceOutcomeRecord>()
    for (record in choices) {
        if (record.withdraws) {
            // A procedure is taken back alone when an earlier step of it is done again; a step takes back all that was said of it.
            val procedureOnly = record.choiceKey.startsWith(PROCEDURE_PART)
            standing.removeAll {
                it.succeeded && it.runId == record.runId && it.taskId == record.taskId &&
                    (!procedureOnly || it.choiceKey.startsWith(PROCEDURE_PART))
            }
        } else {
            part.of(record.choiceKey)?.let { standing += record.copy(choiceKey = it) }
        }
    }
    // A step a later test or CI step confirmed has two records; the checked one is the one that counts.
    val confirmed = standing.filter { it.checked && it.succeeded }.mapTo(hashSetOf()) { it.runId to it.taskId }
    return ChoiceOutcomeLedger(
        standing.mapNotNull { record ->
            val approved = verdicts[record.runId]
            when {
                !record.checked && (approved == null || (record.runId to record.taskId) in confirmed) -> null
                record.succeeded && approved == false -> record.copy(succeeded = false)
                else -> record
            }
        },
    )
}

/**
 * How one creature's closed results stand: [held] of [results] still stand as successes, after [retries]. [expected] is what is expected
 * of its next result, 0 to 1. Worked out from the whole record at every reading; it is for the app and the keeper, never for a prompt.
 */
internal data class WorkerReliability(val choiceKey: String, val held: Int, val results: Int, val retries: Int, val expected: Double) {
    val roleId: String? get() = choiceKey.split('|').firstOrNull { it.startsWith("role:") }?.removePrefix("role:")
    val providerId: String? get() = choiceKey.split('|').firstOrNull { it.startsWith("provider:") }?.removePrefix("provider:")
}

/**
 * Joins choices (role, model/provider, procedure, habit) to observed outcomes so the app
 * can favour what works while occasionally exploring alternatives.
 */
class ChoiceOutcomeLedger(initial: List<ChoiceOutcomeRecord> = emptyList()) {
    private val mutableRecords = initial.toMutableList()

    val records: List<ChoiceOutcomeRecord> get() = mutableRecords.toList()

    fun record(outcome: ChoiceOutcomeRecord) {
        mutableRecords += outcome
    }

    fun count(choiceKey: String): Int = mutableRecords.count { it.choiceKey == choiceKey }

    /** Observed success rate in `0.0..1.0`, or null when [choiceKey] has no recorded outcomes. */
    fun successRate(choiceKey: String): Double? {
        val matching = mutableRecords.filter { it.choiceKey == choiceKey }
        if (matching.isEmpty()) return null
        return matching.count { it.succeeded }.toDouble() / matching.size
    }

    /**
     * What is expected of [choiceKey]: its successes among its attempts, a retry counting as an attempt that failed, with one of
     * each added, so nothing known is an even chance and one lucky success does not outrank a long good record.
     */
    private fun expected(choiceKey: String): Double {
        val matching = mutableRecords.filter { it.choiceKey == choiceKey }
        val succeeded = matching.count { it.succeeded }
        val attempts = matching.size + matching.sumOf { it.retries }
        return (succeeded + 1.0) / (attempts + 2.0)
    }

    /** Every creature with at least [minimum] closed results, the most reliable first. One with fewer is unknown, not unreliable, so it is left out. */
    internal fun reliabilityRanking(minimum: Int = MIN_CLOSED_RESULTS): List<WorkerReliability> =
        mutableRecords.groupBy { it.choiceKey }.filterValues { it.size >= minimum }.map { (key, matching) ->
            WorkerReliability(key, matching.count { it.succeeded }, matching.size, matching.sumOf { it.retries }, expected(key))
        }.sortedWith(compareByDescending<WorkerReliability> { it.expected }.thenBy { it.choiceKey })

    /** Ranks [candidates] by what is [expected] of them. Ties preserve the caller's order. */
    fun rankedCandidates(candidates: List<String>): List<String> = candidates.sortedByDescending(::expected)

    /**
     * Picks the best-ranked candidate when [exploreRoll] >= [epsilon]; otherwise picks an alternative
     * (preferring an unseen candidate if one exists) so new choices get tried.
     */
    fun selectCandidate(
        candidates: List<String>,
        exploreRoll: Double,
        epsilon: Double = DEFAULT_EPSILON,
    ): String? {
        val ranked = rankedCandidates(candidates)
        if (ranked.isEmpty()) return null
        if (ranked.size == 1 || exploreRoll >= epsilon) return ranked.first()
        val alternatives = ranked.drop(1)
        return alternatives.firstOrNull { successRate(it) == null } ?: alternatives.first()
    }

    /**
     * The one rule by which the app picks by its own record: [selectCandidate] among [candidates], or null, which leaves the choice to
     * the caller's own order, when there is nothing to choose between or nothing recorded for any of them.
     */
    fun choose(candidates: List<String>, exploreRoll: Double): String? =
        if (candidates.size < 2 || candidates.none { count(it) > 0 }) null else selectCandidate(candidates, exploreRoll)

    companion object {
        const val DEFAULT_EPSILON: Double = 0.15

        /** Closed results before a creature's record says anything about how reliable it is. */
        const val MIN_CLOSED_RESULTS: Int = 3
    }
}

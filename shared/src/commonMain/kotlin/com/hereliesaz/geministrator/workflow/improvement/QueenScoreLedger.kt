package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.queen.askQueenRules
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

@Serializable
private data class NewScoreLine(
    val seq: Long,
    val runId: String,
    val area: ScoreArea,
    val signal: ScoreSignalSource,
    val points: Int,
    val atEpochMillis: Long,
    val choiceRef: String,
    val reason: String,
    val workerRef: String?,
)

@Serializable
private data class CorrectionAsk(
    val seq: Long,
    val entries: List<QueenScoreEntry>,
    val originalId: String,
    val deltaPoints: Int,
    val atEpochMillis: Long,
    val reason: String,
)

@Serializable
private data class BreakdownAsk(val runId: String?, val entries: List<QueenScoreEntry>)

/** Where the points came from; [entries] are places in the list asked about. */
@Serializable
private data class BreakdownSum(val totalPoints: Int, val byArea: Map<ScoreArea, Int>, val entries: List<Int>)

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
        val entry = askQueenRules<NewScoreLine, QueenScoreEntry>(
            "scoring.record",
            NewScoreLine(nextSeq, runId, area, signal, points, atEpochMillis, choiceRef, reason, workerRef),
        )
        nextSeq++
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
        val entry = askQueenRules<CorrectionAsk, QueenScoreEntry?>(
            "scoring.correct",
            CorrectionAsk(nextSeq, mutableEntries, originalId, deltaPoints, atEpochMillis, reason),
        ) ?: return null
        nextSeq++
        mutableEntries += entry
        return entry
    }

    fun breakdownForRun(runId: String): QueenScoreBreakdown = buildBreakdown(runId)

    fun overallBreakdown(): QueenScoreBreakdown = buildBreakdown(null)

    private fun buildBreakdown(runId: String?): QueenScoreBreakdown {
        val sum = askQueenRules<BreakdownAsk, BreakdownSum>("scoring.breakdown", BreakdownAsk(runId, mutableEntries))
        return QueenScoreBreakdown(runId, sum.totalPoints, sum.byArea, sum.entries.map { mutableEntries[it] })
    }
}

@Serializable
private data class WorkerKey(val roleId: String?, val providerId: String?, val model: String?)

/** How a choice of worker is named in the record: the role, then the provider and the model that did it, as far as known. */
internal fun workerChoiceKey(roleId: String?, providerId: String?, model: String? = null): String =
    askQueenRules("scoring.workerKey", WorkerKey(roleId, providerId, model))

/** How a formed habit is named in the record: by the one operation it does again. */
internal fun habitChoiceKey(operation: String): String = askQueenRules("scoring.habitKey", operation)

/** How a procedure (several formed habits in order) is named in the record. */
internal fun procedureChoiceKey(operations: List<String>): String = askQueenRules("scoring.procedureKey", operations)

/** What the app is picking between, and so which part of a recorded choice it is picked by. One record serves them all. */
@Serializable
enum class ChoicePart {
    /** The role and the Source, whatever its model: a Source answers for all of its models. */
    Source,

    /** The role, whichever Source and model did its work. */
    Role,

    /** The choice as recorded: a model of a Source in a role, a habit, a procedure. */
    Whole,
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

@Serializable
private data class StandingAsk(val part: ChoicePart, val verdicts: List<RunVerdict>, val choices: List<ChoiceOutcomeRecord>)

/** A record that stands: its place in the list asked about, and how it is read now. */
@Serializable
private data class StandingRecord(val from: Int, val choiceKey: String, val succeeded: Boolean)

/**
 * The outcomes in [this] as they are believed now, to pick by [part]. Worked out from the whole record at every reading, never
 * kept: a success that was withdrawn later stops counting at once. While the keeper's latest verdict calls a run a poor result,
 * its successes count as failures; a finish no test or CI step checked counts only once its run has a verdict, as that verdict
 * says. A change of mind changes the reading.
 */
internal fun QueenScoreState.standingOutcomes(part: ChoicePart = ChoicePart.Source): ChoiceOutcomeLedger =
    ChoiceOutcomeLedger(
        askQueenRules<StandingAsk, List<StandingRecord>>("scoring.standing", StandingAsk(part, verdicts(), choices))
            .map { choices[it.from].copy(choiceKey = it.choiceKey, succeeded = it.succeeded) },
    )

/**
 * How one creature's closed results stand: [held] of [results] still stand as successes, after [retries]. [expected] is what is expected
 * of its next result, 0 to 1. Worked out from the whole record at every reading; it is for the app and the keeper, never for a prompt.
 */
@Serializable
internal data class WorkerReliability(
    val choiceKey: String,
    val held: Int,
    val results: Int,
    val retries: Int,
    val expected: Double,
    val roleId: String? = null,
    val providerId: String? = null,
)

/** What ranking reads of a record. */
@Serializable
private data class ChoiceMark(val choiceKey: String, val succeeded: Boolean, val retries: Int)

@Serializable
private data class RateAsk(val records: List<ChoiceMark>, val choiceKey: String)

@Serializable
private data class RankingAsk(val records: List<ChoiceMark>, val minimum: Int)

@Serializable
private data class RankedAsk(val records: List<ChoiceMark>, val candidates: List<String>)

@Serializable
private data class SelectAsk(
    val records: List<ChoiceMark>,
    val candidates: List<String>,
    val exploreRoll: Double,
    val epsilon: Double,
)

@Serializable
private data class ChooseAsk(
    val records: List<ChoiceMark>,
    val candidates: List<String>,
    val exploreRoll: Double,
    /** How often to try another than the best, when an agent queen has set it. */
    val epsilon: Double? = null,
)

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
    fun successRate(choiceKey: String): Double? = askQueenRules("scoring.successRate", RateAsk(marks(), choiceKey))

    /** Every creature with at least [minimum] closed results, the most reliable first. One with fewer is unknown, not unreliable, so it is left out. */
    internal fun reliabilityRanking(
        minimum: Int = EcologyValueBook.now().choiceMinResults ?: MIN_CLOSED_RESULTS,
    ): List<WorkerReliability> =
        askQueenRules("scoring.ranking", RankingAsk(marks(), minimum))

    /**
     * Ranks [candidates] by what is expected of them: successes among attempts, a retry counting as an attempt that failed,
     * with one of each added. Ties preserve the caller's order.
     */
    fun rankedCandidates(candidates: List<String>): List<String> =
        askQueenRules<RankedAsk, List<Int>>("scoring.ranked", RankedAsk(marks(), candidates)).map { candidates[it] }

    /**
     * Picks the best-ranked candidate when [exploreRoll] >= [epsilon]; otherwise picks an alternative
     * (preferring an unseen candidate if one exists) so new choices get tried.
     */
    fun selectCandidate(
        candidates: List<String>,
        exploreRoll: Double,
        epsilon: Double = DEFAULT_EPSILON,
    ): String? = askQueenRules<SelectAsk, Int?>("scoring.select", SelectAsk(marks(), candidates, exploreRoll, epsilon))
        ?.let { candidates[it] }

    /**
     * The one rule by which the app picks by its own record: [selectCandidate] among [candidates], or null, which leaves the choice to
     * the caller's own order, when there is nothing to choose between or nothing recorded for any of them.
     */
    fun choose(candidates: List<String>, exploreRoll: Double): String? =
        askQueenRules<ChooseAsk, Int?>(
            "scoring.choose",
            ChooseAsk(marks(), candidates, exploreRoll, EcologyValueBook.now().choiceExplorePercent?.let { it / 100.0 }),
        )?.let { candidates[it] }

    private fun marks(): List<ChoiceMark> = mutableRecords.map { ChoiceMark(it.choiceKey, it.succeeded, it.retries) }

    companion object {
        val DEFAULT_EPSILON: Double get() = scoreLimits.epsilon

        /** Closed results before a creature's record says anything about how reliable it is. */
        val MIN_CLOSED_RESULTS: Int get() = scoreLimits.minClosedResults
    }
}

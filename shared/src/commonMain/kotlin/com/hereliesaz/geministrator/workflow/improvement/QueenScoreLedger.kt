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
    fun successRate(choiceKey: String): Double? {
        val matching = mutableRecords.filter { it.choiceKey == choiceKey }
        if (matching.isEmpty()) return null
        return matching.count { it.succeeded }.toDouble() / matching.size
    }

    /**
     * Ranks [candidates] by observed success rate (unknown candidates keep a neutral 0.5 prior
     * so they are tried rather than starved). Ties preserve the caller's order.
     */
    fun rankedCandidates(candidates: List<String>): List<String> =
        candidates.withIndex()
            .sortedByDescending { (_, key) -> successRate(key) ?: UNKNOWN_PRIOR }
            .map { it.value }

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

    companion object {
        private const val UNKNOWN_PRIOR: Double = 0.5
        const val DEFAULT_EPSILON: Double = 0.15
    }
}

/**
 * Default point rules matching docs/architecture/REWARD_LEARNING.md:
 * clean work outscores rescued work, retries and failures cost points, and the keeper's verdict weighs most.
 */
object QueenScoringPolicy {
    suspend fun recordTaskOutcome(
        store: QueenScoreStore,
        runId: String,
        taskId: String,
        roleId: String?,
        providerId: String?,
        succeeded: Boolean,
        attempts: Int,
        costUsd: Double? = null,
        atEpochMillis: Long,
    ): QueenScoreEntry {
        val retries = (attempts - 1).coerceAtLeast(0)
        val workerKey = listOfNotNull(
            roleId?.let { "role:$it" },
            providerId?.let { "provider:$it" },
        ).joinToString("|").ifEmpty { "worker:unknown" }
        val points = when {
            succeeded && retries == 0 -> 2
            succeeded -> (2 - retries).coerceAtLeast(0)
            else -> -2 - retries
        }
        val reason = when {
            succeeded && retries == 0 -> "Step passed on first attempt"
            succeeded -> "Step passed after $retries retr${if (retries == 1) "y" else "ies"}"
            else -> "Step failed after $attempts attempt${if (attempts == 1) "" else "s"}"
        }
        store.recordChoice(
            ChoiceOutcomeRecord(
                choiceKey = workerKey,
                runId = runId,
                taskId = taskId,
                succeeded = succeeded,
                retries = retries,
                costUsd = costUsd,
                atEpochMillis = atEpochMillis,
            ),
        )
        return store.recordScore(
            runId = runId,
            area = ScoreArea.WorkerChoice,
            signal = ScoreSignalSource.TaskOutcome,
            points = points,
            atEpochMillis = atEpochMillis,
            choiceRef = taskId,
            reason = reason,
            workerRef = workerKey,
        )
    }

    suspend fun recordRunEnd(
        store: QueenScoreStore,
        runId: String,
        completed: Boolean,
        totalRetries: Int,
        keeperApproved: Boolean? = null,
        atEpochMillis: Long,
    ): QueenScoreEntry {
        val base = if (completed) 5 else -5
        val retryPenalty = totalRetries.coerceAtLeast(0)
        val verdictBonus = when (keeperApproved) {
            true -> 4
            false -> -4
            null -> 0
        }
        val points = base - retryPenalty + verdictBonus
        val reason = buildString {
            append(if (completed) "Run completed" else "Run did not complete")
            if (retryPenalty > 0) append("; $retryPenalty retr${if (retryPenalty == 1) "y" else "ies"}")
            when (keeperApproved) {
                true -> append("; keeper approved")
                false -> append("; keeper rejected")
                null -> Unit
            }
        }
        return store.recordScore(
            runId = runId,
            area = ScoreArea.RunEnd,
            signal = if (keeperApproved != null) ScoreSignalSource.KeeperVerdict else ScoreSignalSource.RunOutcome,
            points = points,
            atEpochMillis = atEpochMillis,
            choiceRef = runId,
            reason = reason,
        )
    }

    suspend fun recordAntagonistRuling(
        store: QueenScoreStore,
        runId: String,
        pleaRef: String,
        approved: Boolean,
        atEpochMillis: Long,
    ): QueenScoreEntry = store.recordScore(
        runId = runId,
        area = ScoreArea.AntagonistPlea,
        signal = ScoreSignalSource.AntagonistRulingOutcome,
        points = if (approved) 2 else -2,
        atEpochMillis = atEpochMillis,
        choiceRef = pleaRef,
        reason = if (approved) "Antagonist takeover plea approved" else "Antagonist takeover plea declined",
    )
}

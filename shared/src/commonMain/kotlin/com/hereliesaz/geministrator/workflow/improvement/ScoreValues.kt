package com.hereliesaz.geministrator.workflow.improvement

import kotlinx.serialization.Serializable

/*
 * What each outcome is worth, and how the app tunes it (docs/architecture/REWARD_LEARNING.md, the owner's ruling of 2026-12-25).
 * The app alone sets values: nothing here takes a value from the queen, an agent or a model. A change of values is judged only
 * by what the runs came to (finished, retries, the keeper's verdict), never by score totals, which the values themselves move.
 * A verdict can change later, so what was kept or dropped is judged again on what is known now.
 */

/**
 * One tunable value. [sign] is fixed for good; only the size moves, inside [ScoreValues.MIN_SIZE]..[ScoreValues.MAX_SIZE],
 * starting at [initial] (the values first merged). Outcomes worth nothing (an unchecked finish, a provider's fault, a stopped
 * run, an unreviewed plan) have no entry and stay nothing.
 */
@Serializable
enum class ScoreValue(val sign: Int, val initial: Int) {
    PlanStartedAsWritten(1, 3),
    PlanEdited(1, 1),
    PlanDeclined(-1, 2),
    StepPassedCheck(1, 2),
    /** One retry, taken off the step and again off the run. */
    StepRetried(-1, 1),
    /** A step that failed, on top of what its retries already cost. */
    StepFailed(-1, 2),
    PleaHeld(1, 2),
    PleaFailed(-1, 2),
    SuggestionTaken(1, 1),
    SuggestionDeclined(-1, 1),
    RunFinished(1, 5),
    RunFailed(-1, 5),
    KeeperVerdict(1, 4),
}

/** The values in force: a size per [ScoreValue], its [ScoreValue.initial] where [sizes] has none. */
data class ScoreValues(val sizes: Map<ScoreValue, Int> = emptyMap()) {
    /** The size of [value], always within bounds, whatever was stored. */
    fun size(value: ScoreValue): Int = (sizes[value] ?: value.initial).coerceIn(MIN_SIZE, MAX_SIZE)

    /** The signed points [value] is worth. */
    operator fun get(value: ScoreValue): Int = value.sign * size(value)

    /** What a confirmed pass adds after [retries]: with those already taken off, the step comes to the pass less them, never below 0. */
    fun stepPass(retries: Int): Int = maxOf(size(ScoreValue.StepPassedCheck), retries * size(ScoreValue.StepRetried))

    /** A run that finished or failed: the base, less each retry. The keeper's verdict is a line of its own. */
    fun runEnd(completed: Boolean, retries: Int): Int =
        get(if (completed) ScoreValue.RunFinished else ScoreValue.RunFailed) + retries * get(ScoreValue.StepRetried)

    companion object {
        const val MIN_SIZE: Int = 1
        const val MAX_SIZE: Int = 10
    }
}

/**
 * One set of values that was in force, appended when the tuning rule changed them and never rewritten. Version 0 is the
 * initial values; version n is the n-th epoch. A run's lines are all scored with the version on its plan line.
 */
@Serializable
data class ScoreValueEpoch(
    /** The sizes in force during this epoch. */
    val sizes: Map<ScoreValue, Int> = emptyMap(),
    /** The sizes a trial that does not help returns to. */
    val accepted: Map<ScoreValue, Int> = emptyMap(),
    /** The run quality a trial has to beat; null when this epoch is measuring the accepted sizes. */
    val baseline: Int? = null,
    /** Which move of the fixed rotation is on trial, or comes next. */
    val cursor: Int = 0,
    /** The swarms whose outcomes closed the epoch before this one and led to it; empty where a changed verdict did. */
    val judged: List<String> = emptyList(),
)

/** How many finished runs each set of values is judged over. */
internal const val TUNING_WINDOW = 8

/** Every change the rule can try, in order: each value one up, then one down. */
private val MOVES: List<Pair<ScoreValue, Int>> = ScoreValue.entries.flatMap { listOf(it to 1, it to -1) }

/**
 * How good one run was, from its outcome alone: the keeper's verdict first (good 4, none 2, poor 0), then finishing (2), then
 * doing so without retries (2, less one a retry). No score or value enters into it.
 */
internal fun runQuality(finished: Boolean, retries: Int, approved: Boolean?): Int {
    val verdict = when (approved) {
        true -> 4
        null -> 2
        false -> 0
    }
    return verdict + if (finished) 2 + maxOf(0, 2 - retries) else 0
}

internal val QueenScoreState.valuesVersion: Int get() = epochs.size

internal fun QueenScoreState.values(version: Int = valuesVersion): ScoreValues =
    ScoreValues(epochs.getOrNull(version - 1)?.sizes.orEmpty())

/** The version of values [runId] was planned under; the one in force for a run with no plan line. */
internal fun QueenScoreState.versionFor(runId: String): Int =
    scores.firstOrNull { it.key == planKey(runId) }?.valuesVersion ?: valuesVersion

/** The quality of each ended swarm as it is known now, by swarm. A stopped one is not judged. */
private fun QueenScoreState.qualities(): Map<String, Int> =
    scores.filter { it.area == ScoreArea.RunEnd }.groupBy { it.runId }
        .mapNotNull { (runId, lines) ->
            val end = lines.lastOrNull { it.signal != ScoreSignalSource.KeeperVerdict } ?: return@mapNotNull null
            val finished = end.finished ?: return@mapNotNull null
            runId to runQuality(finished, end.retries ?: 0, lines.lastOrNull { it.approved != null }?.approved)
        }.toMap()

/** The judged swarms planned under the values in force, in the order planned. */
private fun QueenScoreState.judgedRuns(qualities: Map<String, Int>): List<String> =
    scores.filter { it.area == ScoreArea.Plan && it.valuesVersion == valuesVersion && it.runId in qualities }.map { it.runId }

/**
 * The accepted sizes as the verdicts now stand: every move that was tried and judged is judged again on the swarms that judged
 * it, and counts only if they still come out strictly better with it. A trial that a changed verdict cut short counts for
 * nothing.
 */
private fun QueenScoreState.acceptedNow(qualities: Map<String, Int>): Map<ScoreValue, Int> {
    fun total(runs: List<String>) = runs.sumOf { qualities[it] ?: 0 }
    var accepted = emptyMap<ScoreValue, Int>()
    for ((trial, after) in epochs.zipWithNext()) {
        if (trial.baseline == null || after.judged.isEmpty() || total(after.judged) <= total(trial.judged)) continue
        val (value, step) = MOVES[trial.cursor % MOVES.size]
        val size = (ScoreValues(accepted).size(value) + step).coerceIn(ScoreValues.MIN_SIZE, ScoreValues.MAX_SIZE)
        accepted = accepted + (value to size)
    }
    return accepted
}

/** The first move at or after [cursor] that stays within bounds, applied to [accepted], to be judged against [baseline]. */
private fun trial(accepted: Map<ScoreValue, Int>, cursor: Int, baseline: Int): ScoreValueEpoch {
    val values = ScoreValues(accepted)
    var at = cursor % MOVES.size
    while (true) {
        val (value, step) = MOVES[at]
        val size = values.size(value) + step
        if (size in ScoreValues.MIN_SIZE..ScoreValues.MAX_SIZE) {
            return ScoreValueEpoch(accepted + (value to size), accepted, baseline, at)
        }
        at = (at + 1) % MOVES.size
    }
}

/**
 * The tuning rule, a one-value-at-a-time hill climb: deterministic, and null until [TUNING_WINDOW] runs planned under the
 * values in force have ended. The accepted values are measured, then one value is moved by one and measured the same way. The
 * move is kept only if the runs came out strictly better, and then tried once more; otherwise the accepted values return, are
 * measured afresh (so each trial is compared with recent runs), and the next move follows.
 *
 * Where a changed verdict means a move was kept or dropped wrongly, the accepted sizes are put right first, at once, and are
 * measured afresh. Lines already written keep their points.
 */
internal fun nextEpoch(state: QueenScoreState): ScoreValueEpoch? {
    val now = state.epochs.lastOrNull() ?: ScoreValueEpoch()
    val qualities = state.qualities()
    val accepted = state.acceptedNow(qualities)
    if (ScoreValue.entries.any { ScoreValues(accepted).size(it) != ScoreValues(now.accepted).size(it) }) {
        return ScoreValueEpoch(accepted, accepted, null, now.cursor)
    }
    val window = state.judgedRuns(qualities).take(TUNING_WINDOW)
    if (window.size < TUNING_WINDOW) return null
    val quality = window.sumOf { qualities.getValue(it) }
    if (now.baseline == null) return trial(now.accepted, now.cursor, quality).copy(judged = window)
    // The bar is what its swarms are worth now, not what they were worth when the trial began.
    val baseline = if (now.judged.isEmpty()) now.baseline else now.judged.sumOf { qualities[it] ?: 0 }
    return if (quality > baseline) {
        trial(now.sizes, now.cursor, quality).copy(judged = window)
    } else {
        ScoreValueEpoch(now.accepted, now.accepted, null, (now.cursor + 1) % MOVES.size, window)
    }
}

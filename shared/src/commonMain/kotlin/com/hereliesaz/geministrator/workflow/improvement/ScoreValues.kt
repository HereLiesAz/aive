package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/*
 * What each outcome is worth, and how the app tunes it (docs/architecture/REWARD_LEARNING.md, the owner's ruling of 2026-12-25).
 * The app alone sets values: nothing here takes a value from the queen, an agent or a model. A change of values is judged only
 * by what the runs came to (finished, retries, the keeper's verdict), never by score totals, which the values themselves move.
 * A verdict can change later, so what was kept or dropped is judged again on what is known now. The numbers and the rules are
 * in Rust (`rust/crates/aive-queen`, `scoring`).
 */

/**
 * One tunable value. [sign] is fixed for good; only the size moves, inside [ScoreValues.MIN_SIZE]..[ScoreValues.MAX_SIZE],
 * starting at the values first merged. Outcomes worth nothing (an unchecked finish, a provider's fault, a stopped run, an
 * unreviewed plan) have no entry and stay nothing.
 */
@Serializable
enum class ScoreValue {
    PlanStartedAsWritten,
    PlanEdited,
    PlanDeclined,
    StepPassedCheck,
    /** One retry, taken off the step and again off the run. */
    StepRetried,
    /** A step that failed, on top of what its retries already cost. */
    StepFailed,
    PleaHeld,
    PleaFailed,
    SuggestionTaken,
    SuggestionDeclined,
    RunFinished,
    RunFailed,
    KeeperVerdict;

    val sign: Int get() = scoreLimits.signs.getValue(this)
}

/** The fixed numbers of scoring and of the app's choices. */
@Serializable
internal data class ScoreLimits(
    val minSize: Int,
    val maxSize: Int,
    val tuningWindow: Int,
    val epsilon: Double,
    val minClosedResults: Int,
    val signs: Map<ScoreValue, Int>,
)

internal val scoreLimits: ScoreLimits by lazy { askQueenRules<Unit, ScoreLimits>("scoring.limits", Unit) }

@Serializable
private data class ValueOf(val sizes: Map<ScoreValue, Int>, val value: ScoreValue)

@Serializable
private data class ValueWorth(val size: Int, val points: Int)

@Serializable
private data class StepPassWorth(val sizes: Map<ScoreValue, Int>, val retries: Int)

@Serializable
private data class RunEndWorth(val sizes: Map<ScoreValue, Int>, val completed: Boolean, val retries: Int)

/** The values in force: a size per [ScoreValue], its initial one where [sizes] has none. */
data class ScoreValues(val sizes: Map<ScoreValue, Int> = emptyMap()) {
    /** The size of [value], always within bounds, whatever was stored. */
    fun size(value: ScoreValue): Int = worth(value).size

    /** The signed points [value] is worth. */
    operator fun get(value: ScoreValue): Int = worth(value).points

    /** What a confirmed pass adds after [retries]: with those already taken off, the step comes to the pass less them, never below 0. */
    fun stepPass(retries: Int): Int = askQueenRules("scoring.stepPass", StepPassWorth(sizes, retries))

    /** A run that finished or failed: the base, less each retry. The keeper's verdict is a line of its own. */
    fun runEnd(completed: Boolean, retries: Int): Int = askQueenRules("scoring.runEnd", RunEndWorth(sizes, completed, retries))

    private fun worth(value: ScoreValue): ValueWorth = askQueenRules("scoring.value", ValueOf(sizes, value))

    companion object {
        val MIN_SIZE: Int get() = scoreLimits.minSize
        val MAX_SIZE: Int get() = scoreLimits.maxSize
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
internal val TUNING_WINDOW: Int get() = scoreLimits.tuningWindow

@Serializable
private data class QualityAsk(val finished: Boolean, val retries: Int, val approved: Boolean?)

/**
 * How good one run was, from its outcome alone: the keeper's verdict first (good 4, none 2, poor 0), then finishing (2), then
 * doing so without retries (2, less one a retry). No score or value enters into it.
 */
internal fun runQuality(finished: Boolean, retries: Int, approved: Boolean?): Int =
    askQueenRules("scoring.quality", QualityAsk(finished, retries, approved))

/** What the rules read of the stored ledger; the choice records only where a rule needs them. */
@Serializable
internal data class ScoringState(
    val scores: List<QueenScoreEntry>,
    val choices: List<ChoiceOutcomeRecord>,
    val epochs: List<ScoreValueEpoch>,
)

internal fun QueenScoreState.scoring(withChoices: Boolean = false): ScoringState =
    ScoringState(scores, if (withChoices) choices else emptyList(), epochs)

/**
 * The tuning rule, a one-value-at-a-time hill climb: deterministic, and null until [TUNING_WINDOW] runs planned under the
 * values in force have ended. The accepted values are measured, then one value is moved by one and measured the same way. The
 * move is kept only if the runs came out strictly better, and then tried once more; otherwise the accepted values return, are
 * measured afresh (so each trial is compared with recent runs), and the next move follows.
 *
 * Where a changed verdict means a move was kept or dropped wrongly, the accepted sizes are put right first, at once, and are
 * measured afresh. Lines already written keep their points.
 */
internal fun nextEpoch(state: QueenScoreState): ScoreValueEpoch? = askQueenRules("scoring.nextEpoch", state.scoring())

package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/*
 * The collective-evaluation harness's records and figures; the figures are worked out in Rust (`aive-queen`, module `eval`).
 * No model calls, no clock, no storage. A live run feeds it like this: for each task and each mode, a runner spends
 * a stated budget, collects every agent's initial answer and the final recorded answers, a deterministic verifier
 * (a test, a checksum, a Keeper ruling) sets [verified], and the runner appends one [Trial]. Metrics use only
 * verified outcomes: an unverified trial is counted separately and never as success or failure.
 */

@Serializable
enum class EvalMode { Isolated, Centralized, Collective }

/** Tri-state verification: only Pass and Fail enter quality and correlation figures. */
@Serializable
enum class Verified { Pass, Fail, Unverified }

@Serializable
data class AgentAnswer(val agentId: String, val answer: String, val correct: Boolean?)

/**
 * One trial. [initialAnswers] are the agents' separate first answers; [finalPositions] are the distinct positions still
 * present in the final record (dissent kept, not merged away). [budgetSpent] is in whatever single unit the run fixed.
 */
@Serializable
data class Trial(
    val taskId: String,
    val mode: EvalMode,
    val budgetSpent: Double,
    val verified: Verified,
    val initialAnswers: List<AgentAnswer>,
    val finalPositions: Set<String> = emptySet(),
)

/** Trials of one task grouped across modes, kept only when every mode spent within [tolerance] of the same budget. */
data class MatchedGroup(val taskId: String, val trials: Map<EvalMode, Trial>)

@Serializable
private data class EvalMatching(val trials: List<Trial>, val tolerance: Double)

/** A grouped trial, by its place in the list that was asked about. */
@Serializable
private data class EvalPick(val mode: EvalMode, val index: Int)

@Serializable
private data class EvalGroup(val taskId: String, val trials: List<EvalPick>)

@Serializable
private data class EvalCorrelating(val trials: List<Trial>, val a: String, val b: String)

@Serializable
private data class EvalHeld(val mode: EvalMode, val trial: Trial)

fun matchedBudgetGroups(trials: List<Trial>, tolerance: Double = 0.1): List<MatchedGroup> =
    askQueenRules<EvalMatching, List<EvalGroup>>("eval.matched", EvalMatching(trials, tolerance))
        .map { group -> MatchedGroup(group.taskId, group.trials.associate { it.mode to trials[it.index] }) }

/** Share of verified trials that passed; null when none were verified (never a made-up zero). */
fun qualityRate(trials: List<Trial>): Double? = askQueenRules("eval.qualityRate", trials)

/** Total budget over verified successes; null with no successes. */
fun costPerVerifiedSuccess(trials: List<Trial>): Double? = askQueenRules("eval.costPerSuccess", trials)

/**
 * Pearson correlation of two agents' error indicators over trials where both answered with known correctness.
 * Null with fewer than 2 shared trials or zero variance in either agent.
 */
fun errorCorrelation(trials: List<Trial>, a: String, b: String): Double? =
    askQueenRules("eval.errorCorrelation", EvalCorrelating(trials, a, b))

/**
 * Disagreement retention: among trials whose initial answers disagreed, the share whose final record still holds more
 * than one position. Null when no trial began with disagreement.
 */
fun disagreementRetention(trials: List<Trial>): Double? = askQueenRules("eval.disagreementRetention", trials)

@Serializable
data class ModeReport(
    val mode: EvalMode,
    val trials: Int,
    val unverified: Int,
    val quality: Double?,
    val costPerSuccess: Double?,
    val disagreementRetention: Double?,
)

/** Per-mode report over matched groups only, so modes are compared at comparable budgets. */
fun reportByMode(groups: List<MatchedGroup>): List<ModeReport> =
    askQueenRules("eval.reportByMode", groups.map { group -> group.trials.map { (mode, trial) -> EvalHeld(mode, trial) } })

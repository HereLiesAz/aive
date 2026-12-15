package com.hereliesaz.geministrator.queen

import kotlin.math.sqrt

/*
 * Pure core of the collective-evaluation harness (docs/roadmap.md, "Research-informed collective evaluation").
 * No model calls, no clock, no storage. A live run feeds it like this: for each task and each mode, a runner spends
 * a stated budget, collects every agent's initial answer and the final recorded answers, a deterministic verifier
 * (a test, a checksum, a Keeper ruling) sets [verified], and the runner appends one [Trial]. Metrics use only
 * verified outcomes: an unverified trial is counted separately and never as success or failure.
 */

enum class EvalMode { Isolated, Centralized, Collective }

/** Tri-state verification: only Pass and Fail enter quality and correlation figures. */
enum class Verified { Pass, Fail, Unverified }

data class AgentAnswer(val agentId: String, val answer: String, val correct: Boolean?)

/**
 * One trial. [initialAnswers] are the agents' separate first answers; [finalPositions] are the distinct positions still
 * present in the final record (dissent kept, not merged away). [budgetSpent] is in whatever single unit the run fixed.
 */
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

fun matchedBudgetGroups(trials: List<Trial>, tolerance: Double = 0.1): List<MatchedGroup> =
    trials.groupBy { it.taskId }.mapNotNull { (task, ts) ->
        val byMode = ts.groupBy { it.mode }.mapValues { it.value.first() }
        if (byMode.keys.size < 2) return@mapNotNull null
        val budgets = byMode.values.map { it.budgetSpent }
        val hi = budgets.max()
        val lo = budgets.min()
        if (hi <= 0.0 || (hi - lo) / hi > tolerance) null else MatchedGroup(task, byMode)
    }.sortedBy { it.taskId }

/** Share of verified trials that passed; null when none were verified (never a made-up zero). */
fun qualityRate(trials: List<Trial>): Double? {
    val v = trials.filter { it.verified != Verified.Unverified }
    return if (v.isEmpty()) null else v.count { it.verified == Verified.Pass }.toDouble() / v.size
}

/** Total budget over verified successes; null with no successes. */
fun costPerVerifiedSuccess(trials: List<Trial>): Double? {
    val wins = trials.count { it.verified == Verified.Pass }
    return if (wins == 0) null else trials.sumOf { it.budgetSpent } / wins
}

/**
 * Pearson correlation of two agents' error indicators over trials where both answered with known correctness.
 * Null with fewer than 2 shared trials or zero variance in either agent.
 */
fun errorCorrelation(trials: List<Trial>, a: String, b: String): Double? {
    val pairs = trials.filter { it.verified != Verified.Unverified }.mapNotNull { t ->
        val x = t.initialAnswers.firstOrNull { it.agentId == a }?.correct
        val y = t.initialAnswers.firstOrNull { it.agentId == b }?.correct
        if (x == null || y == null) null else (if (x) 0.0 else 1.0) to (if (y) 0.0 else 1.0)
    }
    if (pairs.size < 2) return null
    val mx = pairs.sumOf { it.first } / pairs.size
    val my = pairs.sumOf { it.second } / pairs.size
    val sx = sqrt(pairs.sumOf { (it.first - mx) * (it.first - mx) })
    val sy = sqrt(pairs.sumOf { (it.second - my) * (it.second - my) })
    if (sx == 0.0 || sy == 0.0) return null
    return pairs.sumOf { (it.first - mx) * (it.second - my) } / (sx * sy)
}

/**
 * Disagreement retention: among trials whose initial answers disagreed, the share whose final record still holds more
 * than one position. Null when no trial began with disagreement.
 */
fun disagreementRetention(trials: List<Trial>): Double? {
    val disagreed = trials.filter { t -> t.initialAnswers.map { it.answer.trim().lowercase() }.toSet().size > 1 }
    return if (disagreed.isEmpty()) null else disagreed.count { it.finalPositions.size > 1 }.toDouble() / disagreed.size
}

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
    EvalMode.entries.mapNotNull { mode ->
        val ts = groups.mapNotNull { it.trials[mode] }
        if (ts.isEmpty()) null else ModeReport(
            mode, ts.size, ts.count { it.verified == Verified.Unverified },
            qualityRate(ts), costPerVerifiedSuccess(ts), disagreementRetention(ts),
        )
    }

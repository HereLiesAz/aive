package com.hereliesaz.geministrator.memory

/*
 * Whether to hold a whole-bank pass that is due now, so that a second one expected soon can be merged into it, with everything that lies
 * between them going first (docs/architecture/SCHEDULING.md). A cost comparison, not a rule of thumb: it estimates the times, adds up both
 * plans and says whether the saving is worth the wait. Pure, so every number can be read and tested.
 */

/** What the plan is told. All times are in milliseconds. */
internal data class MergeInputs(
    /** [cA] How long the pass that is due now would take on its own. */
    val firstPassMillis: Long,
    /** How long until the second pass is ready (an open session closing, or the next arrival): [tB]. */
    val untilSecondReadyMillis: Long,
    /** How long the second pass would take on its own. */
    val secondPassMillis: Long,
    /** How long one pass covering both would take: the first plus what the second adds. */
    val mergedPassMillis: Long,
    /** [TI] How long everything that would run between them takes: what is queued now plus what is expected before the second is ready. */
    val interveningMillis: Long,
    /** How many such intervening jobs there are: each of them finishes earlier if the first pass is held back. */
    val interveningCount: Int,
    /** How likely the second pass really arrives, 0..1: high for an open session, lower for an arrival rate alone. */
    val secondArrivesProbability: Double,
    /** The longest a pass may be held. */
    val maxHoldMillis: Long,
)

internal data class MergeDecision(
    /** Hold the first pass and merge it with the second. */
    val merge: Boolean,
    /** Expected milliseconds saved by merging (negative when it costs). */
    val expectedSavingMillis: Long,
    /** Total time to finish all of it if the first pass runs now, and if the plans are merged. */
    val runNowTotalMillis: Long,
    val mergedTotalMillis: Long,
    val reason: String,
)

internal object MemoryMergePlan {
    /** A merge must save at least this much, and at least this share of the run-now total, to be worth the wait. */
    const val MINIMUM_SAVING_MILLIS: Long = 1_000L
    const val MINIMUM_SAVING_SHARE: Double = 0.10

    fun decide(i: MergeInputs): MergeDecision {
        val readyAt = i.untilSecondReadyMillis.coerceAtLeast(0L)
        // Plan one: the first pass now, then the small jobs, then the second pass when it is ready (it cannot start before then).
        val runNowTotal = maxOf(i.firstPassMillis + i.interveningMillis, readyAt) + i.secondPassMillis
        // Plan two: the small jobs first, then one pass covering both, once the second is ready.
        val mergedTotal = maxOf(i.interveningMillis, readyAt) + i.mergedPassMillis
        // The small jobs also finish earlier by one first-pass each, in plan two.
        val interveningGain = i.firstPassMillis * i.interveningCount
        val savingIfItArrives = runNowTotal - mergedTotal + interveningGain
        // If the second never comes, holding only cost a wait up to the limit, for nothing: the first pass still has to run.
        val p = i.secondArrivesProbability.coerceIn(0.0, 1.0)
        val wastedWait = (minOf(i.maxHoldMillis, readyAt) - i.interveningMillis).coerceAtLeast(0L)
        val expected = (p * savingIfItArrives - (1.0 - p) * wastedWait).toLong()
        val long = readyAt > i.maxHoldMillis
        val enough = expected >= MINIMUM_SAVING_MILLIS && expected >= MINIMUM_SAVING_SHARE * runNowTotal
        val merge = enough && !long
        val reason = when {
            long -> "the second pass is more than ${i.maxHoldMillis / 1000}s away, longer than a pass may be held"
            !enough -> "merging saves about ${expected / 1000.0}s, not enough to be worth the wait"
            else -> "merging saves about ${expected / 1000.0}s of ${runNowTotal / 1000.0}s"
        }
        return MergeDecision(merge, expected, runNowTotal, mergedTotal, reason)
    }
}

/**
 * How long each kind of work takes on this device: a running average of what was measured, so the plan's times are the machine's own. A kind with
 * no measurement yet answers its [fallback].
 */
internal class WorkCostModel(private val smoothing: Double = 0.3) {
    private val averages = HashMap<String, Double>()

    fun record(kind: String, millis: Long) {
        if (millis < 0) return
        val previous = averages[kind]
        averages[kind] = if (previous == null) millis.toDouble() else previous + smoothing * (millis - previous)
    }

    fun estimate(kind: String, fallback: Long): Long = averages[kind]?.toLong() ?: fallback
}

/**
 * What a live session is expected to bring, recalculated from how long it has run. Within a typical session's length the packet is expected at the
 * end of it, with probability [baseProbability]. Past it, the expectation is not dropped but redone: the longer it is overdue, the less likely the
 * packet is to come at all, and the later it is expected (about half as long again as it has already run, the usual guess for something that has
 * outlived its typical length). The merge plan and the planner's negative weights both read the new figures, so a hold that stops paying simply
 * stops being chosen, and one that still pays goes on.
 */
internal data class SessionExpectation(val untilReadyMillis: Long, val probability: Double) {
    /** The expected wait weighted by how likely it is: what the planner's negative weight is made from. */
    val weightedMillis: Long get() = (untilReadyMillis * probability).toLong()

    companion object {
        fun of(elapsedMillis: Long, typicalMillis: Long, baseProbability: Double, minimumUntilReadyMillis: Long): SessionExpectation {
            val typical = typicalMillis.coerceAtLeast(1L)
            val overdue = elapsedMillis - typical
            if (overdue <= 0) return SessionExpectation((typical - elapsedMillis).coerceAtLeast(minimumUntilReadyMillis), baseProbability)
            return SessionExpectation(
                untilReadyMillis = (elapsedMillis / 2).coerceAtLeast(minimumUntilReadyMillis),
                probability = baseProbability / (1.0 + overdue.toDouble() / typical),
            )
        }
    }
}

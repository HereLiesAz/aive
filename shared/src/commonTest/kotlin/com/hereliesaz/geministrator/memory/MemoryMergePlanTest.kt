package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemoryMergePlanTest {
    private fun inputs(
        first: Long = 10_000, until: Long = 5_000, second: Long = 10_000, merged: Long = 12_000,
        between: Long = 2_000, count: Int = 4, p: Double = 0.9, hold: Long = 300_000,
    ) = MergeInputs(first, until, second, merged, between, count, p, hold)

    @Test
    fun aSecondPassSoonMakesMergingWorthIt() {
        val d = MemoryMergePlan.decide(inputs())
        // Run now: max(10+2, 5) + 10 = 22s. Merged: max(2, 5) + 12 = 17s. Four small jobs each finish 10s sooner: 40s. Saving 45s.
        assertEquals(22_000, d.runNowTotalMillis)
        assertEquals(17_000, d.mergedTotalMillis)
        assertTrue(d.merge, d.reason)
        assertTrue(d.expectedSavingMillis > 30_000)
    }

    @Test
    fun aSecondPassFarAwayIsNotWaitedFor() {
        val d = MemoryMergePlan.decide(inputs(until = 600_000))
        assertFalse(d.merge)
        assertTrue("held" in d.reason)
    }

    @Test
    fun aSecondPassThatMightNotComeCostsTheWait() {
        val sure = MemoryMergePlan.decide(inputs(p = 1.0, count = 0, between = 0, merged = 19_000, until = 20_000))
        val unsure = MemoryMergePlan.decide(inputs(p = 0.2, count = 0, between = 0, merged = 19_000, until = 20_000))
        assertTrue(sure.expectedSavingMillis > unsure.expectedSavingMillis)
        assertFalse(unsure.merge)
    }

    @Test
    fun aTinySavingIsNotWorthTheWait() {
        val d = MemoryMergePlan.decide(inputs(first = 500, second = 500, merged = 900, until = 100, between = 0, count = 0))
        assertFalse(d.merge)
    }

    @Test
    fun noSmallJobsAndASlowSecondPassStillSavesTheSharedWork() {
        val d = MemoryMergePlan.decide(inputs(count = 0, between = 0, until = 2_000, first = 20_000, second = 20_000, merged = 24_000))
        assertTrue(d.merge, d.reason)
    }

    @Test
    fun theCostModelLearnsFromWhatItMeasures() {
        val model = WorkCostModel()
        assertEquals(7_000, model.estimate("upkeep", fallback = 7_000))
        model.record("upkeep", 10_000)
        assertEquals(10_000, model.estimate("upkeep", 1))
        model.record("upkeep", 20_000)
        assertTrue(model.estimate("upkeep", 1) in 10_001..19_999)
    }

    @Test
    fun anOverdueSessionIsRecalculatedNotDropped() {
        val within = SessionExpectation.of(elapsedMillis = 30_000, typicalMillis = 120_000, baseProbability = 0.9, minimumUntilReadyMillis = 1_000)
        assertEquals(90_000, within.untilReadyMillis)
        assertEquals(0.9, within.probability)
        val overdue = SessionExpectation.of(elapsedMillis = 240_000, typicalMillis = 120_000, baseProbability = 0.9, minimumUntilReadyMillis = 1_000)
        assertEquals(120_000, overdue.untilReadyMillis) // half as long again as it has run
        assertEquals(0.45, overdue.probability, 1e-9)    // overdue by one typical length: half as likely
        assertTrue(overdue.weightedMillis < within.weightedMillis * 2)
    }
}

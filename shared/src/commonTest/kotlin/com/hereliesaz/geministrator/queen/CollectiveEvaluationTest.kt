package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CollectiveEvaluationTest {
    private fun t(task: String, mode: EvalMode, budget: Double, v: Verified, a: Pair<String, Boolean?>, b: Pair<String, Boolean?>, fin: Set<String> = emptySet()) =
        Trial(task, mode, budget, v, listOf(AgentAnswer("a", a.first, a.second), AgentAnswer("b", b.first, b.second)), fin)

    @Test fun matchedGroupingDropsUnmatchedBudgets() {
        val ts = listOf(
            t("t1", EvalMode.Isolated, 10.0, Verified.Pass, "x" to true, "x" to true),
            t("t1", EvalMode.Collective, 10.5, Verified.Pass, "x" to true, "x" to true),
            t("t2", EvalMode.Isolated, 10.0, Verified.Pass, "x" to true, "x" to true),
            t("t2", EvalMode.Collective, 30.0, Verified.Pass, "x" to true, "x" to true),
        )
        assertEquals(listOf("t1"), matchedBudgetGroups(ts).map { it.taskId })
    }

    @Test fun unverifiedNeverCountsAsSuccessOrFailure() {
        val ts = listOf(
            t("1", EvalMode.Isolated, 4.0, Verified.Pass, "x" to true, "x" to true),
            t("2", EvalMode.Isolated, 6.0, Verified.Unverified, "x" to true, "x" to true),
        )
        assertEquals(1.0, qualityRate(ts))
        assertEquals(10.0, costPerVerifiedSuccess(ts))
        assertNull(qualityRate(listOf(ts[1])))
        assertNull(costPerVerifiedSuccess(listOf(ts[1])))
    }

    @Test fun errorCorrelationDetectsSharedErrors() {
        val same = listOf(
            t("1", EvalMode.Isolated, 1.0, Verified.Fail, "x" to false, "x" to false),
            t("2", EvalMode.Isolated, 1.0, Verified.Pass, "y" to true, "y" to true),
        )
        assertEquals(1.0, errorCorrelation(same, "a", "b")!!, 1e-9)
        val opposite = listOf(
            t("1", EvalMode.Isolated, 1.0, Verified.Pass, "x" to false, "y" to true),
            t("2", EvalMode.Isolated, 1.0, Verified.Pass, "y" to true, "x" to false),
        )
        assertEquals(-1.0, errorCorrelation(opposite, "a", "b")!!, 1e-9)
        assertNull(errorCorrelation(same.take(1), "a", "b"))
    }

    @Test fun disagreementRetentionCountsOnlyInitialDisagreements() {
        val ts = listOf(
            t("1", EvalMode.Collective, 1.0, Verified.Pass, "x" to true, "y" to false, setOf("x", "y")),
            t("2", EvalMode.Collective, 1.0, Verified.Pass, "x" to true, "y" to false, setOf("x")),
            t("3", EvalMode.Collective, 1.0, Verified.Pass, "x" to true, "X " to true, setOf("x")),
        )
        assertEquals(0.5, disagreementRetention(ts))
        assertNull(disagreementRetention(ts.drop(2)))
    }

    @Test fun reportUsesOnlyMatchedGroups() {
        val ts = listOf(
            t("t1", EvalMode.Isolated, 10.0, Verified.Fail, "x" to false, "x" to false),
            t("t1", EvalMode.Collective, 10.0, Verified.Pass, "x" to true, "y" to false, setOf("x", "y")),
            t("t9", EvalMode.Isolated, 10.0, Verified.Pass, "x" to true, "x" to true),
        )
        val r = reportByMode(matchedBudgetGroups(ts))
        assertEquals(2, r.size)
        assertTrue(r.all { it.trials == 1 })
        assertEquals(1.0, r.first { it.mode == EvalMode.Collective }.quality)
    }
}

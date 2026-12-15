package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MemoryResponsibilitiesTest {
    private fun r(id: String, last: Long? = null, heavy: Boolean = false, budget: Int = 100) =
        MemoryResponsibility(id, "review $id", intervalMillis = 60_000L, budgetUnits = budget, heavy = heavy, lastRunAtEpochMillis = last)

    @Test
    fun neverDuringAwake() {
        val d = MemoryResponsibilityScheduler.decide(listOf(r("a")), SleepState.Awake, 1_000_000, 50)
        assertIs<ResponsibilityDecision.Wait>(d)
    }

    @Test
    fun heavyWaitsForSleepButLightRunsWhileNapping() {
        val all = listOf(r("heavy", heavy = true), r("light", last = 0))
        val nap = MemoryResponsibilityScheduler.decide(all, SleepState.Napping, 1_000_000, 50)
        assertEquals("light", assertIs<ResponsibilityDecision.Run>(nap).responsibility.id)
        val sleep = MemoryResponsibilityScheduler.decide(all, SleepState.Sleeping, 1_000_000, 50)
        assertEquals("heavy", assertIs<ResponsibilityDecision.Run>(sleep).responsibility.id)
    }

    @Test
    fun notDueUntilTheIntervalHasPassedAndBudgetIsCapped() {
        val all = listOf(r("a", last = 1_000_000, budget = 100))
        assertIs<ResponsibilityDecision.Wait>(MemoryResponsibilityScheduler.decide(all, SleepState.Sleeping, 1_030_000, 50))
        val run = assertIs<ResponsibilityDecision.Run>(MemoryResponsibilityScheduler.decide(all, SleepState.Sleeping, 1_060_000, 30))
        assertEquals(30, run.budgetUnits)
        assertIs<ResponsibilityDecision.Wait>(MemoryResponsibilityScheduler.decide(all, SleepState.Sleeping, 1_060_000, 0))
    }

    @Test
    fun theMostOverdueGoesFirst() {
        val all = listOf(r("newer", last = 500_000), r("older", last = 100_000))
        val d = assertIs<ResponsibilityDecision.Run>(MemoryResponsibilityScheduler.decide(all, SleepState.DeepRem, 2_000_000, 10))
        assertEquals("older", d.responsibility.id)
    }

    @Test
    fun ledgerPersistsIsBoundedAndKeepsLastRunOnRedefine() {
        var stored: String? = null
        val l = MemoryResponsibilityLedger({ stored }, { stored = it })
        assertTrue(l.define(r("a")))
        l.recordRun("a", 77, 12)
        assertTrue(l.define(r("a", budget = 5)))
        assertEquals(77L, l.all.single().lastRunAtEpochMillis)
        assertEquals(5, l.all.single().budgetUnits)
        assertEquals(77L, MemoryResponsibilityLedger({ stored }, { }).all.single().lastRunAtEpochMillis)
        repeat(MemoryResponsibilityLedger.MAX - 1) { assertTrue(l.define(r("x$it"))) }
        assertFalse(l.define(r("overflow")))
        assertEquals(0, MemoryResponsibilityLedger({ "garbage" }, { }).all.size)
        assertFailsWith<IllegalArgumentException> { MemoryResponsibility("a", "d", 1L, 1) }
    }
}

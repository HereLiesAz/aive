package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.ReplayInputs
import com.hereliesaz.geministrator.memory.procedural.ReplaySourceRun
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

class MemoryResponsibilityRunnerTest {
    private var clock = 1_000_000L
    private fun ledger(vararg ids: String): MemoryResponsibilityLedger {
        val l = MemoryResponsibilityLedger({ null }, { })
        ids.forEach { l.define(MemoryResponsibility(it, "review $it", 60_000L, 100)) }
        return l
    }

    @Test
    fun runsDueOnceThenWaitsForTheInterval() = kotlinx.coroutines.test.runTest {
        val l = ledger("a")
        var calls = 0
        val runner = MemoryResponsibilityRunner(l, mapOf("a" to { _: Int -> calls++; 7 }), { clock })
        assertTrue(runner.runOne(SleepState.Sleeping, 50))
        assertFalse(runner.runOne(SleepState.Sleeping, 50))
        clock += 60_000
        assertTrue(runner.runOne(SleepState.Sleeping, 50))
        assertEquals(2, calls)
        assertEquals(7, l.all.single().lastUnitsSpent)
    }

    @Test
    fun awakeNeverRunsAndUnknownIdsAreSkipped() = kotlinx.coroutines.test.runTest {
        val l = ledger("a", "removed")
        var calls = 0
        val runner = MemoryResponsibilityRunner(l, mapOf("a" to { _: Int -> calls++; 1 }), { clock })
        assertFalse(runner.runOne(SleepState.Awake, 50))
        assertTrue(runner.runOne(SleepState.Napping, 50))
        assertFalse(runner.runOne(SleepState.Napping, 50))
        assertEquals(1, calls)
        assertEquals(null, l.all.single { it.id == "removed" }.lastRunAtEpochMillis)
    }

    @Test
    fun aThrowingActionIsLoggedAndMarkedRunSoItCannotLoop() = kotlinx.coroutines.test.runTest {
        val l = ledger("a")
        val failures = mutableListOf<String>()
        val runner = MemoryResponsibilityRunner(l, mapOf("a" to { _: Int -> error("boom") }), { clock }, { id, _ -> failures += id })
        assertTrue(runner.runOne(SleepState.Sleeping, 50))
        assertFalse(runner.runOne(SleepState.Sleeping, 50))
        assertEquals(listOf("a"), failures)
        assertEquals(clock, l.all.single().lastRunAtEpochMillis)
    }

    @Test
    fun defaultsAreAddedOnceAndHabitReviewListsOnlyWhatIsSetAside() {
        val l = MemoryResponsibilityLedger({ null }, { })
        MemoryResponsibilityDefaults.ensure(l)
        l.recordRun(MemoryResponsibilityDefaults.HABIT_REVIEW, 5, 1)
        MemoryResponsibilityDefaults.ensure(l)
        assertEquals(MemoryResponsibilityDefaults.all.size, l.all.size)
        assertEquals(MemoryResponsibilityDefaults.all.map { it.id }.toSet(), l.all.map { it.id }.toSet())
        assertEquals(5L, l.all.single { it.id == MemoryResponsibilityDefaults.HABIT_REVIEW }.lastRunAtEpochMillis)
        // The legacy quarantine list flags nothing: no operation is set aside for good.
        val state = com.hereliesaz.geministrator.memory.procedural.ReplayLedgerState(quarantinedOperations = listOf("github-action:ci.yml"))
        assertEquals(emptyList(), HabitReview.flagged(state))
        assertEquals(null, HabitReview.note(HabitReview.flagged(com.hereliesaz.geministrator.memory.procedural.ReplayLedgerState())))
    }
}

class MemoryResponsibilityPersistenceTest {
    @Test
    fun theSettingsBackedLedgerRoundTripsAndClearErasesIt() {
        val settings = com.russhwolf.settings.MapSettings()
        val first = MemoryLayerSettingsStore(settings).responsibilities
        MemoryResponsibilityDefaults.ensure(first)
        first.recordRun(MemoryResponsibilityDefaults.HABIT_REVIEW, 42L, 3)
        val reloaded = MemoryLayerSettingsStore(settings).responsibilities
        assertEquals(42L, reloaded.all.single { it.id == MemoryResponsibilityDefaults.HABIT_REVIEW }.lastRunAtEpochMillis)
        reloaded.clear()
        assertEquals(0, reloaded.all.size)
        assertEquals(null, settings.getStringOrNull(MemoryLayerSettingsStore.RESPONSIBILITIES_KEY))
        assertEquals(0, MemoryLayerSettingsStore(settings).responsibilities.all.size)
    }
}

class HabitReviewRevocationTest {
    @Test
    fun aHabitTheKeeperSwitchedOffIsFlagged() {
        val made = run {
            val runs = listOf("Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7").mapIndexed { i, n ->
                ReplaySourceRun("w$i", "t$i", 1, "writer", ReplayInputs("Write the status update for $n", listOf("Keep it under 40 words")),
                    "Research", "Status update for $n - all checks passed and the team approved the rollout plan for this release.", 100, 40, i.toLong())
            }
            var stored: String? = null
            HabitReplayLedger({ stored }, { stored = it }).also { l -> runs.forEach(l::recordSource) }
        }
        val id = made.state.value.habits.single().id
        assertEquals(emptyList(), HabitReview.flagged(made.state.value))
        made.revoke(id)
        val flagged = HabitReview.flagged(made.state.value)
        assertEquals(1, flagged.size)
        assertTrue("switched off" in flagged.single())
    }
}

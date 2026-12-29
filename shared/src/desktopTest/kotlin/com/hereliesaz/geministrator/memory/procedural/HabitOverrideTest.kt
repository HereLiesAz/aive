package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.rustMemoryStore
import com.hereliesaz.geministrator.memory.rustMemoryBanks
import com.hereliesaz.geministrator.memory.MemoryBanks
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HabitOverrideTest {
    private val old = "github-action:ci.yml"
    private val new = "github-action:ci-v2.yml"

    private fun use(run: String, at: Long, operation: String = old) = ProcedureTrace(
        workflowId = run, projectId = "project", taskRunId = "tr-$run", taskDefinitionId = "build", attempt = 1,
        phase = ProcedureTracePhase.Reconcile, executorKind = "GitHubAction",
        outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = at, operation = operation,
    )

    private fun decision(
        at: Long,
        outcome: ProcedureDeliberationOutcome,
        alternative: String? = null,
        alternativeOperation: String? = null,
    ) = ProcedureTrace(
        workflowId = "w-d", projectId = "project", taskRunId = "deliberation", taskDefinitionId = "habit-deliberation",
        attempt = 0, phase = ProcedureTracePhase.Deliberation, executorKind = "Deliberation",
        outcome = ProcedureTraceOutcome.Running, recordedAtEpochMillis = at, operation = old,
        deliberation = ProcedureTraceDeliberation(outcome, "keeper", "It deploys to the wrong stage.", alternative, alternativeOperation),
    )

    private val oldUses = listOf(use("a", 1), use("b", 2), use("c", 3))
    private fun anOverride(alternativeOperation: String? = new) =
        decision(10, ProcedureDeliberationOutcome.Overrides, "Use the v2 job.", alternativeOperation)

    /** The facts the offer states for the habit of [old] over [traces], at time 20. */
    private fun describeOld(traces: List<ProcedureTrace>): String =
        describeHabitsNatively(traces, 20L).single { it.startsWith("- $old:") }

    private fun habit(traces: List<ProcedureTrace>, operation: String = old) =
        formHabitsNatively(traces).first { it.operation == operation }

    @Test
    fun anOverrideIsRequiredToNameItsAlternativeAndOnlyAnOverrideMay() {
        assertFailsToBuild { ProcedureTraceDeliberation(ProcedureDeliberationOutcome.Overrides, "keeper", "No.") }
        assertFailsToBuild {
            ProcedureTraceDeliberation(ProcedureDeliberationOutcome.Overrides, "keeper", "No.", "Use v2.", "Not A Name")
        }
        assertFailsToBuild { ProcedureTraceDeliberation(ProcedureDeliberationOutcome.Stands, "keeper", "No.", "Use v2.") }
    }

    private fun assertFailsToBuild(block: () -> Unit) {
        val failed = try {
            block()
            false
        } catch (_: IllegalArgumentException) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun usesOfTheAlternativeAreCountedAndNeverRetireTheOverride() {
        val start = habit(oldUses + anOverride())
        assertEquals(0, start.habitOverride?.usesSince)
        assertEquals(0, start.habitOverride?.alternativeUses)
        // The habit is not hidden or blocked by its override.
        assertTrue(start.offered)

        val failed = use("g", 13, new).copy(outcome = ProcedureTraceOutcome.Failed)
        val used = habit(oldUses + anOverride() + use("d", 11, new) + use("e", 12, new) + failed + use("f", 14))
        assertEquals(3, used.habitOverride?.alternativeUses)
        assertEquals(2, used.habitOverride?.alternativeCompletedUses)
        assertEquals(1, used.habitOverride?.usesSince)
        assertEquals("Use the v2 job.", used.habitOverride?.alternative)
    }

    @Test
    fun usesBeforeTheOverrideDoNotCountAndWithoutANamedAlternativeThereIsNoCount() {
        val before = habit(oldUses + use("x", 5, new) + use("y", 6, new) + use("z", 7, new) + anOverride())
        assertEquals(0, before.habitOverride?.alternativeUses)
        val unnamed = habit(oldUses + anOverride(alternativeOperation = null) + use("d", 11, new))
        assertNull(unnamed.habitOverride?.alternativeUses)
        assertNull(unnamed.habitOverride?.alternativeCompletedUses)
    }

    @Test
    fun anOverrideIsShownWhereTheCueAppearsEvenBeforeTheHabitIsOffered() {
        val forming = habit(listOf(use("a", 1)) + anOverride())
        assertFalse(forming.offered)
        assertEquals(listOf(old), HabitOffers.select(listOf(forming), "run CI").map { it.habit.operation })
        assertTrue(HabitOffers.select(listOf(habit(listOf(use("a", 1)))), "run CI").isEmpty())
    }

    @Test
    fun theOfferStatesTheOverrideAndItsPassesAsDataAndNeverHidesTheHabit() {
        val text = describeOld(oldUses + anOverride() + use("d", 11, new) + use("e", 12))
        assertTrue(old + ": used 4 times" in text)
        assertTrue("Override by keeper: \"It deploys to the wrong stage.\" Instead: \"Use the v2 job.\"." in text)
        assertTrue("Since it was written this habit has been used 1 time and $new 1 time (1 completed; any operation is offered as a habit at 3 uses)." in text)

        val later = describeOld(oldUses + anOverride() + use("d", 11, new) + use("e", 12, new) + use("g", 13, new))
        assertTrue("Instead: \"Use the v2 job.\"." in later, "three uses of the alternative take nothing away")
    }

    @Test
    fun theControllerRecordsAnOverrideOnlyWithItsAlternative() = runBlocking {
        val lineage = MemoryLineage()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("w1" to rustMemoryStore(), "w2" to rustMemoryStore(), "w3" to rustMemoryStore())),
            procedureCatalog = ProcedureBankCatalog(lineage),
            lineage = lineage,
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 100L },
        )
        controller.drainHeld = true
        listOf("w1", "w2", "w3").forEachIndexed { index, run -> controller.procedureTraceSink.record(use(run, 10L + index)) }
        val overrides = ProcedureDeliberationOutcome.Overrides
        assertFalse(controller.deliberateHabit("w3", old, overrides, "keeper", "Wrong stage."))
        assertFalse(controller.deliberateHabit("w3", old, ProcedureDeliberationOutcome.Stands, "keeper", "Fine.", alternative = "Use v2."))
        assertFalse(controller.deliberateHabit("w3", old, overrides, "keeper", "Wrong stage.", "Use v2.", "Not A Name"))
        assertTrue(controller.deliberateHabit("w3", old, overrides, "keeper", "Wrong stage.", "Use v2.", new))

        val habit = controller.formedHabits("w3").single { it.operation == old }
        assertEquals("Use v2.", habit.habitOverride?.alternative)
        assertEquals(new, habit.habitOverride?.alternativeOperation)
        assertTrue(habit.offered)
    }
}

package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.procedural.ProcedureKind
import com.hereliesaz.geministrator.memory.procedural.ProcedurePattern
import com.hereliesaz.geministrator.memory.procedural.ProcedurePatternStep
import com.hereliesaz.geministrator.memory.procedural.ProcedureSideEffect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemoryHabitsPanelLogicTest {
    private fun pattern(vararg ids: String, failed: Int = 0) = ProcedurePattern(
        workflowId = "w",
        kind = ProcedureKind.Habit,
        steps = ids.map { ProcedurePatternStep(it, "Shell", emptyList(), emptySet()) },
        reportedCompletions = 3,
        conflictingOrFailedAttempts = failed,
        observedOrderOnly = true,
    )

    @Test
    fun slugKeepsOnlyIdentifierCharactersAndStartsWithALetter() {
        assertEquals("read-docs", MemoryHabitsPanelLogic.slug("Read Docs"))
        assertEquals("a1", MemoryHabitsPanelLogic.slug("123 a1"))
        assertEquals("", MemoryHabitsPanelLogic.slug("123"))
    }

    @Test
    fun taskIdHasOnlyLettersDigitsAndDashes() {
        assertEquals("habit-shell-read-1", MemoryHabitsPanelLogic.taskIdFor("shell:read 1"))
    }

    @Test
    fun suggestedNameIsAlwaysValid() {
        assertTrue(MemoryHabitsPanelLogic.validName(MemoryHabitsPanelLogic.suggestedName(pattern("Read Docs", "Summarise"))))
        assertEquals("pattern", MemoryHabitsPanelLogic.suggestedName(pattern("123")))
        assertFalse(MemoryHabitsPanelLogic.validName("Bad Name"))
    }

    @Test
    fun aPatternWithAFailedAttemptIsNotProposable() {
        assertTrue(MemoryHabitsPanelLogic.proposable(pattern("a")))
        assertFalse(MemoryHabitsPanelLogic.proposable(pattern("a", failed = 1)))
    }

    @Test
    fun descriptorsAreReadOnlyOnePerStepOrNull() {
        val descriptors = assertNotNull(MemoryHabitsPanelLogic.descriptorsFor(pattern("Read Docs", "b")))
        assertEquals(setOf("Read Docs", "b"), descriptors.keys)
        assertTrue(descriptors.values.all { it.sideEffect == ProcedureSideEffect.ReadOnly })
        assertEquals("read-docs", descriptors.getValue("Read Docs").operationId)
        assertNull(MemoryHabitsPanelLogic.descriptorsFor(pattern("123")))
    }

    @Test
    fun stepsLineJoinsTheStepsInOrder() {
        assertEquals("a then b", MemoryHabitsPanelLogic.stepsLine(pattern("a", "b")))
    }

    private fun learnedLedger(): com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger {
        var stored: String? = null
        val ledger = com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger({ stored }, { stored = it })
        listOf("Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7").forEachIndexed { i, n ->
            ledger.recordSource(com.hereliesaz.geministrator.memory.procedural.ReplaySourceRun(
                workflowRunId = "w$i", taskRunId = "t$i", attempt = 1, roleId = "writer",
                inputs = com.hereliesaz.geministrator.memory.procedural.ReplayInputs("Write the status update for $n", listOf("Keep it under 40 words")),
                artifactKind = "Research", output = "Status update for $n - all checks passed and the team approved the rollout plan for this release.",
                promptTokens = 100, outputTokens = 40, atEpochMillis = i.toLong(),
            ))
        }
        return ledger
    }

    @Test
    fun theLifecycleLineSaysWhereAHabitStandsAndWhyItCannotMoveUpYet() {
        val ledger = learnedLedger()
        val habit = ledger.state.value.habits.single()
        val life = MemoryHabitsPanelLogic.lifecycleOf(habit)
        assertEquals("procedure", life.rung)
        assertEquals(0, life.earlierVersions)
        assertEquals(null, life.lastChange)
        // Not approved yet: the ladder refuses the step up and says why; demotion to deliberation is open (it is above that rung).
        assertFalse(life.canPromote)
        assertNotNull(life.promoteRefusal)
        assertTrue(life.canDemote)
        ledger.approve(habit.id)
        // Approving a procedure is the Keeper's habit gate: it lifts the habit to the habit rung itself (HabitReplayLedger.approve).
        // The step above that, reflex, is still refused because this habit is not bounded to read-only.
        val approved = MemoryHabitsPanelLogic.lifecycleOf(ledger.state.value.habits.single())
        assertEquals("habit", approved.rung)
        assertFalse(approved.canPromote)
        assertEquals("a reflex must be bounded to read-only", approved.promoteRefusal)
        ledger.demote(habit.id, "a check failed", 5L)
        val back = MemoryHabitsPanelLogic.lifecycleOf(ledger.state.value.habits.single())
        assertEquals("deliberation", back.rung)
        assertFalse(back.canDemote)
        assertTrue(back.lastChange!!.contains("a check failed"))
    }
}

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
}

package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.workflow.RunAmend
import com.hereliesaz.geministrator.workflow.RunAmendment
import com.hereliesaz.geministrator.workflow.RunPlanAmendment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** An approved plan's new steps join a started run; the run keeps its own copy of the definition and the original is never changed. */
class RunPlanAmendmentTest {
    private val definition = qDefinition(qTask("a"), qTask("b"))
    private val run = qRun(qTaskRun("a", TaskRunStatus.Running), qTaskRun("b", TaskRunStatus.Blocked))

    @Test
    fun existingTasksAreKeptAsTheyAreAndOnlyNewOnesAreAdded() {
        val rebuilt = qDefinition(qTask("a").copy(objective = "rewritten"), qTask("b"), qTask("c"))
        val tasks = RunPlanAmendment.tasksFor(definition, rebuilt)
        assertEquals(listOf("a", "b", "c"), tasks.map { it.id.value })
        assertEquals(definition.tasks, tasks.take(2))
    }

    @Test
    fun theRunOwnsItsAmendedCopyAndTheBaseDefinitionIsUntouched() {
        val before = definition.copy()
        val tasks = RunPlanAmendment.tasksFor(definition, qDefinition(qTask("a"), qTask("b"), qTask("c")))
        val amended = assertIs<RunAmendment.Amended>(RunAmend.amend(definition, run, tasks, emptyList(), 10L))
        assertEquals(amended.definition, amended.run.definitionSnapshot)
        assertEquals(before, definition)
        assertEquals(2, definition.tasks.size)
        assertEquals(3, amended.run.definitionSnapshot!!.tasks.size)
    }
}

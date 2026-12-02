package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CreatureFactsTest {
    private fun run(vararg tasks: TaskRun) = WorkflowRun(
        id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("d"), objective = "o",
        status = WorkflowRunStatus.Running, taskRuns = tasks.associateBy { it.taskDefinitionId },
        createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )

    private fun taskRun(id: String, status: TaskRunStatus, message: String? = null) = TaskRun(
        id = TaskRunId("r-$id"), taskDefinitionId = TaskDefinitionId(id), status = status,
        assignedRoleId = BuiltInRoles.Researcher.id, progressMessage = message,
    )

    @Test
    fun theInspectorReadsTheRolesDescriptionTheFocusAndTheStatusFromTheRun() {
        val facts = creatureFacts(run(taskRun("t1", TaskRunStatus.Running, "\n  Reading the brick survey\nsecond line")), "t1")
        assertEquals(BuiltInRoles.Researcher.description, facts.about)
        assertEquals("Reading the brick survey", facts.focus)
        assertEquals(TaskRunStatus.Running, facts.status)
    }

    @Test
    fun aCreatureTheRunHoldsNoRecordOfSaysNothingRatherThanInventingIt() {
        val facts = creatureFacts(run(), "ghost")
        assertEquals("", facts.about)
        assertEquals("", facts.focus)
        assertNull(facts.status)
    }

    @Test
    fun aRoleSnapshotOutranksTheBuiltInDescription() {
        val custom = BuiltInRoles.Researcher.copy(description = "Counts every brick twice.")
        val facts = creatureFacts(run(taskRun("t1", TaskRunStatus.Completed)).copy(roleSnapshot = listOf(custom)), "t1")
        assertEquals("Counts every brick twice.", facts.about)
    }
}

package com.hereliesaz.geministrator.persistence

import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.workflow.ApprovalGate
import com.hereliesaz.geministrator.workflow.ApprovalGateKind
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What matches is discarded, what differs is added beside what is held, and nothing held is touched. */
class ImportMergeTest {
    private val project = Project(ProjectId("hive"), "Hive", createdAtEpochMillis = 1L, updatedAtEpochMillis = 2L)
    private val definition = WorkflowDefinition(
        id = WorkflowDefinitionId("swarm"),
        name = "Swarm",
        tasks = listOf(TaskDefinition(TaskDefinitionId("t"), "T", "o", BuiltInRoles.ImplementationEngineer.id)),
    )
    private val run = WorkflowRunFactory.create(
        definition = definition,
        workflowRunId = WorkflowRunId("run"),
        projectId = project.id,
        objective = "o",
        nowEpochMillis = 3L,
        taskRunIdFactory = { TaskRunId("task-run") },
    )
    private val held = PersistenceSnapshot(
        projects = listOf(project),
        definitions = listOf(definition),
        runs = listOf(run),
        events = listOf(TaskStarted(run.id, TaskDefinitionId("t"), 1, 4L)),
    )

    private operator fun PersistenceSnapshot.plus(other: PersistenceSnapshot) = copy(
        projects = projects + other.projects,
        definitions = definitions + other.definitions,
        runs = runs + other.runs,
        events = events + other.events,
    )

    @Test
    fun whatMatchesIsDiscarded() {
        val records = additionsBeside(held, held).records
        assertTrue(records.projects.isEmpty())
        assertTrue(records.definitions.isEmpty())
        assertTrue(records.runs.isEmpty())
        assertTrue(records.events.isEmpty())
    }

    @Test
    fun whatIsAlteredIsAddedBesideTheHeldOneAndOnlyOnce() {
        val altered = held.copy(
            definitions = listOf(definition.copy(name = "Rewritten")),
            runs = listOf(run.copy(objective = "Rewritten")),
        )
        val records = additionsBeside(altered, held).records

        val copy = records.definitions.single()
        assertTrue(copy.id != definition.id)
        assertEquals("Rewritten", copy.name)
        val swarm = records.runs.single()
        assertTrue(swarm.id != run.id)
        assertEquals(copy.id, swarm.workflowDefinitionId)
        assertEquals(WorkflowRunStatus.Cancelled, swarm.status)
        assertTrue(swarm.taskRuns.values.none { it.id == TaskRunId("task-run") })
        assertEquals(listOf(swarm.id), records.events.map { it.workflowRunId })
        assertTrue(records.projects.isEmpty())

        val again = additionsBeside(altered, held + records).records
        assertTrue(again.definitions.isEmpty())
        assertTrue(again.runs.isEmpty())
        assertTrue(again.events.isEmpty())
    }

    @Test
    fun aLaterSaveOfTheSameSwarmWithAnOpenGateMatches() {
        val gate = ApprovalGate(
            id = ApprovalGateId("gate"),
            workflowRunId = run.id,
            taskDefinitionId = TaskDefinitionId("t"),
            kind = ApprovalGateKind.PlanApproval,
            reason = "Review",
            requiresHuman = true,
            createdAtEpochMillis = 5L,
        )
        val saved = held.copy(approvalGates = listOf(gate))
        val first = saved.copy(runs = listOf(run.stoppedByImport()), approvalGates = listOf(gate.stoppedByImport(10L)))
        val later = saved.copy(runs = listOf(run.stoppedByImport()), approvalGates = listOf(gate.stoppedByImport(20L)))
        assertTrue(additionsBeside(saved, first, arriving = later).records.runs.isEmpty())
    }
}

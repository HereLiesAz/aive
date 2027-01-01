package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.TaskRerunRequested
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.workflow.improvement.QueenScoreState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class FossilsTest {
    private fun step(id: String, on: Set<String> = emptySet()) = TaskDefinition(
        id = TaskDefinitionId(id), name = id, objective = "secret words", roleId = null,
        dependsOn = on.map { TaskDefinitionId(it) }.toSet(),
    )

    private fun state(id: String, status: TaskRunStatus, failed: List<AgentProviderId> = emptyList()) =
        TaskDefinitionId(id) to TaskRun(
            id = TaskRunId("run:$id"), taskDefinitionId = TaskDefinitionId(id), status = status, assignedRoleId = null,
            failedProviders = failed,
        )

    @Test
    fun aRealFailureIsReadAsItsShapeAlone() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        val definition = WorkflowDefinition(
            WorkflowDefinitionId("d"), "work", tasks = listOf(step("first"), step("second", setOf("first"))),
        )
        persistence.projects.put(Project(ProjectId("p"), "hive", createdAtEpochMillis = 1, updatedAtEpochMillis = 1))
        persistence.runs.put(
            WorkflowRun(
                id = WorkflowRunId("r"), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "secret words",
                status = WorkflowRunStatus.Failed,
                taskRuns = mapOf(
                    state("first", TaskRunStatus.Completed),
                    state("second", TaskRunStatus.Failed, listOf(AgentProviderId("gone"))),
                ),
                createdAtEpochMillis = 1, updatedAtEpochMillis = 2, definitionSnapshot = definition,
            ),
        )
        assertEquals(listOf(Fossil("step", 1, "drought")), wildFossils(listOf(persistence), QueenScoreState()))
    }

    @Test
    fun aStepLostAfterYouChangedWhatWasAskedIsASeason() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        val definition = WorkflowDefinition(WorkflowDefinitionId("d"), "work", tasks = listOf(step("first")))
        persistence.projects.put(Project(ProjectId("p"), "hive", createdAtEpochMillis = 1, updatedAtEpochMillis = 1))
        persistence.runs.put(
            WorkflowRun(
                id = WorkflowRunId("again"), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o",
                status = WorkflowRunStatus.Failed, taskRuns = mapOf(state("first", TaskRunStatus.Failed)),
                createdAtEpochMillis = 1, updatedAtEpochMillis = 2, definitionSnapshot = definition,
            ),
        )
        persistence.events.append(
            TaskRerunRequested(
                WorkflowRunId("again"), TaskDefinitionId("first"), WorkflowRunId("before"), listOf(TaskDefinitionId("first")),
                editedObjective = "something else", occurredAtEpochMillis = 1,
            ),
        )
        assertEquals(listOf(Fossil("step", 0, "season")), wildFossils(listOf(persistence), QueenScoreState()))
    }

    @Test
    fun theFailuresOfEveryRecordAreReadAndASwarmHeldTwiceOnce() = runTest {
        suspend fun record(id: String) = InMemoryWorkflowPersistence().also { persistence ->
            val definition = WorkflowDefinition(WorkflowDefinitionId("d"), "work", tasks = listOf(step("first")))
            persistence.projects.put(Project(ProjectId("p"), "hive", createdAtEpochMillis = 1, updatedAtEpochMillis = 1))
            persistence.runs.put(
                WorkflowRun(
                    id = WorkflowRunId(id), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o",
                    status = WorkflowRunStatus.Failed,
                    taskRuns = mapOf(state("first", TaskRunStatus.Failed, listOf(AgentProviderId("gone")))),
                    createdAtEpochMillis = 1, updatedAtEpochMillis = 2, definitionSnapshot = definition,
                ),
            )
        }
        val found = wildFossils(listOf(record("desk"), record("headless"), record("desk")), QueenScoreState())
        assertEquals(List(2) { Fossil("step", 0, "drought") }, found)
    }
}

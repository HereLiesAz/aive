package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowGlobalPause
import com.hereliesaz.geministrator.domain.WorkflowGlobalPauseKind
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Opening another run (a practice run of a Nanny solution) leaves the frozen run to be resumed. */
class FrozenRunRetirementTest {
    @Test
    fun switchingToANewerRunDoesNotCancelAFrozenOne() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val project = Project(ProjectId("p"), "p", createdAtEpochMillis = 0, updatedAtEpochMillis = 0)
        val taskId = TaskDefinitionId("gate")
        val definition = WorkflowDefinition(
            id = WorkflowDefinitionId("hive"),
            name = "Hive",
            tasks = listOf(
                TaskDefinition(id = taskId, name = "Gate", objective = "Wait", roleId = null, executor = TaskExecutor.HumanApproval("ok")),
            ),
        )
        fun run(id: String, status: TaskRunStatus, updatedAt: Long) = WorkflowRun(
            id = WorkflowRunId(id),
            projectId = project.id,
            workflowDefinitionId = definition.id,
            objective = "Work",
            status = WorkflowRunStatus.AwaitingHuman,
            taskRuns = mapOf(taskId to TaskRun(TaskRunId("$id-gate"), taskId, status, assignedRoleId = null)),
            createdAtEpochMillis = 1,
            updatedAtEpochMillis = updatedAt,
        )
        val frozen = run("frozen", TaskRunStatus.Blocked, 10).copy(
            globalPause = WorkflowGlobalPause(
                kind = WorkflowGlobalPauseKind.HallMonitorReview,
                reason = "Review",
                reportArtifactId = ArtifactId("report"),
                antagonistReviewArtifactId = ArtifactId("review"),
                orchestratorGateId = ApprovalGateId("orchestrator-gate"),
                humanGateId = ApprovalGateId("human-gate"),
                taskSnapshots = emptyList(),
                pausedAtEpochMillis = 10,
            ),
        )
        persistence.projects.put(project)
        persistence.definitions.put(definition)
        persistence.runs.put(frozen)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = ApplicationRuntime.create(providers = emptyList(), scope = scope, persistence = persistence)
            runtime.loadLatest()
            persistence.runs.put(run("trial", TaskRunStatus.AwaitingApproval, 20))

            runtime.startStored(WorkflowRunId("trial"))

            assertEquals(setOf(frozen.id, WorkflowRunId("trial")), runtime.liveRunIds())
            val after = assertNotNull(persistence.runs.get(frozen.id))
            assertNotNull(after.globalPause)
            assertEquals(WorkflowRunStatus.AwaitingHuman, after.status)
        } finally {
            scope.cancel()
        }
    }
}

package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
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
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowEventSink
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.ProcedureTrace
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSink
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * docs/archive/RUST-MEMORY-SWITCHOVER.md, slice 7. [NativeWorkflowHabitObservers], the app's observers, reads a keeper declining and then approving a habit's
 * approval task: the decline is one receipt in the sink and read once, the approval reaches the ledger the
 * keeper's screens read.
 */
class NativeWorkflowHabitObserversTest {
    @Test
    fun theAppsObserversReadAKeepersDeclineOnceAndApprovalIntoTheLedger() = runBlocking<Unit> {
        NativeCore.require()
        val project = Project(ProjectId("project"), "p", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
        val gate = TaskDefinition(
            TaskDefinitionId("gate"), "Approve: Habit: github-action:ci.yml", "Approve the habit", null, executor = TaskExecutor.HumanApproval(),
        )
        val definition = WorkflowDefinition(WorkflowDefinitionId("wf"), "wf", tasks = listOf(gate))
        fun run(status: TaskRunStatus) = WorkflowRun(
            id = WorkflowRunId("run-1"), projectId = project.id, workflowDefinitionId = definition.id, objective = "o",
            status = WorkflowRunStatus.Running,
            taskRuns = mapOf(gate.id to TaskRun(TaskRunId("tr-gate"), gate.id, status, assignedRoleId = null)),
            createdAtEpochMillis = 1L, updatedAtEpochMillis = 5_000L,
        )
        val received = mutableListOf<ProcedureTrace>()
        val ledger = HabitReplayLedger()
        val events = object : WorkflowEventSink {
            override suspend fun append(event: WorkflowEvent) = Unit
        }
        val observers = NativeWorkflowHabitObservers({ ledger }, { true }, events, sink = { ProcedureTraceSink { received += it } })

        observers.observe(project, definition, run(TaskRunStatus.Failed))
        assertEquals(1, received.size)
        observers.observe(project, definition, run(TaskRunStatus.Failed))
        assertEquals(1, received.size, "the decline was read twice")

        observers.observe(project, definition, run(TaskRunStatus.Completed))
        assertTrue("github-action:ci.yml" in ledger.state.value.continuedUseOperations)
        assertTrue(observers.takeChoices().isEmpty())

        // The keeper's revoke is an edit of the same ledger: reading the run again does not write the approval back over it.
        ledger.revokeContinuedUse("github-action:ci.yml")
        observers.observe(project, definition, run(TaskRunStatus.Completed))
        assertTrue(ledger.state.value.continuedUseOperations.isEmpty())
    }
}

package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.workflow.ApprovalGateCoordinator
import com.hereliesaz.geministrator.workflow.ApprovalGateKind
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.PlanRejectionService
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeCoordinator
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeState
import com.hereliesaz.geministrator.workflow.nestedDecision
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
suspend fun ApplicationRuntime.rejectPlan(taskDefinitionId: TaskDefinitionId) {
    val live = state.value as? ApplicationRuntimeState.Live
        ?: error("No active workflow is loaded")
    val presentation = live.presentation
    // Decided and cycled under the runtime lock, on the active run: the cycle loop must not commit a run
    // read before the rejection over the one this writes.
    withActiveRun { run ->
        require(run.id == presentation.run.id) {
            "Workflow ${presentation.run.id.value} is not the active run"
        }
        val taskRun = requireNotNull(run.taskRuns[taskDefinitionId]) {
            "Task ${taskDefinitionId.value} has no runtime state"
        }
        if (taskRun.nestedDecision() == TaskRunStatus.AwaitingApproval) {
            // The plan is the child run's: it is rejected there, and the next cycle carries it back up.
            val childRunId = requireNotNull(taskRun.externalRunId)
            val client = requireNotNull(nestedWorkflows) { "Nested workflows are unavailable" }
            val decided = client.decidePending(childRunId) { point ->
                rejectPlanIn(point.state.run, point.definition, point.coordinator, point.taskDefinitionId)
            }
            require(decided) { "Nested workflow run $childRunId has no plan to reject" }
        } else {
            rejectPlanIn(run, presentation.definition, coordinator, taskDefinitionId)
        }
    }
    refresh()
}

/** The rejection itself, in [run] (the active one, or a nested child) through that run's [coordinator]. */
@OptIn(ExperimentalTime::class)
private suspend fun ApplicationRuntime.rejectPlanIn(
    run: WorkflowRun,
    definition: WorkflowDefinition,
    coordinator: WorkflowRuntimeCoordinator,
    taskDefinitionId: TaskDefinitionId,
): WorkflowRuntimeState {
    val task = requireNotNull(definition.tasks.firstOrNull { it.id == taskDefinitionId }) {
        "Task ${taskDefinitionId.value} is not defined"
    }
    val taskRun = requireNotNull(run.taskRuns[taskDefinitionId]) {
        "Task ${taskDefinitionId.value} has no runtime state"
    }
    require(taskRun.status == TaskRunStatus.AwaitingApproval) {
        "Task ${taskDefinitionId.value} is not awaiting approval"
    }

    val providerId = requireNotNull(taskRun.assignedProviderId) {
        "Task ${taskDefinitionId.value} is not a provider plan approval"
    }
    // An engine-held plan (no provider run yet) has no session to cancel.
    val handle = taskRun.providerRunId?.let { ManagedSessionHandle(taskRun.id, providerId, it) }
    val now = Clock.System.now().toEpochMilliseconds()
    val gateId = ApprovalGateId("plan:${run.id.value}:${taskDefinitionId.value}:${taskRun.attempt}")
    val gateCoordinator = ApprovalGateCoordinator(
        repository = persistence.approvalGates,
        eventSink = RepositoryWorkflowEventSink(persistence.events),
    )
    if (persistence.approvalGates.get(gateId) == null) {
        gateCoordinator.open(
            id = gateId,
            workflowRunId = run.id,
            taskDefinitionId = taskDefinitionId,
            kind = ApprovalGateKind.PlanApproval,
            reason = "Plan approval required for '${task.name}'",
            requiresHuman = true,
            nowEpochMillis = now,
        )
    }

    PlanRejectionService(
        gateRepository = persistence.approvalGates,
        gateCoordinator = gateCoordinator,
        sessionGateway = sessionGateway,
    ).rejectPlan(
        gateId = gateId,
        handle = handle,
        note = "Plan rejected in application",
        nowEpochMillis = now,
    )
    // Any rejection starts the role's approval streak over (workflow/ProgressiveDelegation.kt).
    recordPlanRejection(run, taskDefinitionId)

    val resumed = coordinator.resume(run.id)
    return coordinator.cycle(
        project = requireNotNull(persistence.projects.get(run.projectId)) {
            "Project ${run.projectId.value} was not found"
        },
        definition = definition,
        state = resumed.copy(handles = resumed.handles - taskDefinitionId),
        nowEpochMillis = now,
        artifactIdFactory = { taskRunFor, artifact, index ->
            com.hereliesaz.geministrator.domain.ArtifactId(
                "${taskRunFor.id.value}:${artifact.kind}:${taskRunFor.attempt}:$index",
            )
        },
    )
}

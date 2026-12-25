package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.workflow.ApprovalGateCoordinator
import com.hereliesaz.geministrator.workflow.WorkflowApprovalService
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeState
import com.hereliesaz.geministrator.workflow.nestedDecision
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Resolves a durable failure-escalation gate from the application boundary and refreshes the
 * published runtime from persistence afterwards. Gate decision, run transition, and audit event
 * are committed atomically by WorkflowPersistence.
 */
suspend fun ApplicationRuntime.decideFailureEscalation(
    gateId: ApprovalGateId,
    approved: Boolean,
    decidedByRoleId: RoleDefinitionId? = null,
    note: String? = null,
    nowEpochMillis: Long,
) {
    // Decided under the runtime lock against the active run: a decision built from a published
    // snapshot could commit over progress a cycle persisted after that snapshot.
    withActiveRun { run -> decideFailureEscalationLocked(run, gateId, approved, decidedByRoleId, note, nowEpochMillis) }
    refresh()
}

private suspend fun ApplicationRuntime.decideFailureEscalationLocked(
    run: WorkflowRun,
    gateId: ApprovalGateId,
    approved: Boolean,
    decidedByRoleId: RoleDefinitionId?,
    note: String?,
    nowEpochMillis: Long,
) {
    val gate = requireNotNull(persistence.approvalGates.get(gateId)) {
        "Approval gate ${gateId.value} does not exist"
    }
    require(gate.workflowRunId == run.id) {
        "Approval gate ${gateId.value} does not belong to the active workflow"
    }

    val service = WorkflowApprovalService(
        gateRepository = persistence.approvalGates,
        gateCoordinator = ApprovalGateCoordinator(
            repository = persistence.approvalGates,
            eventSink = RepositoryWorkflowEventSink(persistence.events),
        ),
        sessionGateway = sessionGateway,
        failureEscalationDecisionStore = persistence,
        eventSink = RepositoryWorkflowEventSink(persistence.events),
    )
    service.decideFailureEscalation(
        run = run,
        gateId = gateId,
        approved = approved,
        decidedByRoleId = decidedByRoleId,
        note = note,
        nowEpochMillis = nowEpochMillis,
    )
}

@OptIn(ExperimentalTime::class)
suspend fun ApplicationRuntime.decideFailureEscalation(
    taskDefinitionId: TaskDefinitionId,
    approved: Boolean,
    note: String? = null,
) {
    withActiveRun { run ->
        val taskRun = requireNotNull(run.taskRuns[taskDefinitionId]) {
            "Task ${taskDefinitionId.value} has no runtime state"
        }
        val now = Clock.System.now().toEpochMilliseconds()
        if (taskRun.nestedDecision() == TaskRunStatus.Escalated) {
            // The escalation is the child run's: it is decided there, and the next cycle carries it back up.
            val childRunId = requireNotNull(taskRun.externalRunId)
            val client = requireNotNull(nestedWorkflows) { "Nested workflows are unavailable" }
            val decided = client.decidePending(childRunId) { point ->
                val child = point.state.run
                val escalated = requireNotNull(child.taskRuns[point.taskDefinitionId])
                decideFailureEscalationLocked(
                    run = child,
                    gateId = ApprovalGateId("failure:${child.id.value}:${point.taskDefinitionId.value}:${escalated.attempt}"),
                    approved = approved,
                    decidedByRoleId = null,
                    note = note,
                    nowEpochMillis = now,
                )
                WorkflowRuntimeState(requireNotNull(persistence.runs.get(child.id)), point.state.handles)
            }
            require(decided) { "Nested workflow run $childRunId has no escalation to decide" }
        } else {
            require(taskRun.status == TaskRunStatus.Escalated) {
                "Task ${taskDefinitionId.value} is not awaiting an escalation decision"
            }
            decideFailureEscalationLocked(
                run = run,
                gateId = ApprovalGateId("failure:${run.id.value}:${taskDefinitionId.value}:${taskRun.attempt}"),
                approved = approved,
                decidedByRoleId = null,
                note = note,
                nowEpochMillis = now,
            )
        }
    }
    refresh()
}

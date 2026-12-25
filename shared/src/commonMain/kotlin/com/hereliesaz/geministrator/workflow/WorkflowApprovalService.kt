package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.ApprovalDecisionReceived
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.WorkflowEventSink
import com.hereliesaz.geministrator.events.WorkflowFailed
import com.hereliesaz.geministrator.providers.ProviderActionResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes plan decisions, approve and reject alike, so one is never sent while another is in flight. */
internal val planApprovalMutex = Mutex()

class WorkflowApprovalService(
    private val gateRepository: ApprovalGateRepository,
    private val gateCoordinator: ApprovalGateCoordinator,
    private val sessionGateway: ManagedSessionGateway,
    private val failureEscalationDecisionStore: FailureEscalationDecisionStore? = null,
    /** Where the task's and the run's failure are written when a person rejects an escalation; none writes none. */
    private val eventSink: WorkflowEventSink? = null,
) {
    /**
     * Approves a plan gate. [handle] is the provider session that drafted the plan, or null for an
     * engine-held plan (see EnginePlanGate.kt): nothing runs yet, so the decision is only recorded and
     * the next cycle makes the task dispatchable.
     */
    suspend fun approvePlan(
        gateId: ApprovalGateId,
        handle: ManagedSessionHandle?,
        decidedByRoleId: RoleDefinitionId?,
        note: String?,
        nowEpochMillis: Long,
        /** The keeper delegated this gate (ProgressiveDelegation.kt); recorded on the decision event. */
        byDelegation: Boolean = false,
    ): ApprovalGate = planApprovalMutex.withLock {
        val gate = requireNotNull(gateRepository.get(gateId)) {
            "Approval gate ${gateId.value} does not exist"
        }
        require(gate.kind == ApprovalGateKind.PlanApproval) {
            "Approval gate ${gateId.value} is not a plan gate"
        }
        gateCoordinator.requireDecider(gate, decidedByRoleId, nowEpochMillis)

        if (handle == null) {
            require(gate.status == ApprovalGateStatus.Pending || gate.status == ApprovalGateStatus.Applying) {
                "Approval gate ${gateId.value} is already resolved"
            }
            return@withLock gateCoordinator.decide(
                id = gateId,
                approved = true,
                decidedByRoleId = decidedByRoleId,
                note = note,
                nowEpochMillis = nowEpochMillis,
                byDelegation = byDelegation,
            )
        }
        if (gate.status == ApprovalGateStatus.Applying) {
            return@withLock recoverApplyingPlanGate(
                gate = gate,
                handle = handle,
                nowEpochMillis = nowEpochMillis,
                byDelegation = byDelegation,
            )
        }
        require(gate.status == ApprovalGateStatus.Pending) {
            "Approval gate ${gateId.value} is already resolved"
        }

        gateCoordinator.claimPlanApproval(
            id = gateId,
            intent = ApprovalDecisionIntent.Approve,
            decidedByRoleId = decidedByRoleId,
            note = note,
        )
        applyApproval(gateId, handle, decidedByRoleId, note, nowEpochMillis, byDelegation)
    }

    /** Sends the claimed approval to the provider; the gate is rejected only when the provider refuses it. */
    private suspend fun applyApproval(
        gateId: ApprovalGateId,
        handle: ManagedSessionHandle,
        decidedByRoleId: RoleDefinitionId?,
        note: String?,
        nowEpochMillis: Long,
        byDelegation: Boolean,
    ): ApprovalGate = when (val providerResult = sessionGateway.approvePlan(handle)) {
        ProviderActionResult.Accepted -> gateCoordinator.decide(
            id = gateId,
            approved = true,
            decidedByRoleId = decidedByRoleId,
            note = note,
            nowEpochMillis = nowEpochMillis,
            byDelegation = byDelegation,
        )

        is ProviderActionResult.Rejected -> {
            cancelRejectedPlanSession(handle, providerResult.reason)
            gateCoordinator.decide(
                id = gateId,
                approved = false,
                decidedByRoleId = decidedByRoleId,
                note = providerResult.reason,
                nowEpochMillis = nowEpochMillis,
            )
        }
    }

    /**
     * Finishes a decision that was claimed but never confirmed (an error, or a stop mid-way), keeping what
     * was decided: a claimed rejection is completed, and an approval the provider has not acted on yet is
     * sent again.
     */
    private suspend fun recoverApplyingPlanGate(
        gate: ApprovalGate,
        handle: ManagedSessionHandle,
        nowEpochMillis: Long,
        byDelegation: Boolean,
    ): ApprovalGate {
        if (gate.applyingIntent == ApprovalDecisionIntent.Reject) {
            cancelRejectedPlanSession(handle, gate.decisionNote.orEmpty())
            return gateCoordinator.decide(
                id = gate.id,
                approved = false,
                decidedByRoleId = gate.decidedByRoleId,
                note = gate.decisionNote,
                nowEpochMillis = nowEpochMillis,
            )
        }
        return when (sessionGateway.status(handle)) {
            ManagedSessionStatus.Running,
            ManagedSessionStatus.Completed,
            -> gateCoordinator.decide(
                id = gate.id,
                approved = true,
                decidedByRoleId = gate.decidedByRoleId,
                note = gate.decisionNote,
                nowEpochMillis = nowEpochMillis,
                byDelegation = byDelegation,
            )

            ManagedSessionStatus.Failed -> gateCoordinator.decide(
                id = gate.id,
                approved = false,
                decidedByRoleId = gate.decidedByRoleId,
                note = "Provider failed while applying plan approval",
                nowEpochMillis = nowEpochMillis,
            )

            ManagedSessionStatus.Planning,
            ManagedSessionStatus.AwaitingApproval,
            -> applyApproval(gate.id, handle, gate.decidedByRoleId, gate.decisionNote, nowEpochMillis, byDelegation)

            ManagedSessionStatus.Unknown -> error(
                "Approval gate ${gate.id.value} has an in-flight provider decision that cannot yet be reconciled",
            )
        }
    }

    private suspend fun cancelRejectedPlanSession(
        handle: ManagedSessionHandle,
        reason: String,
    ) {
        when (val cancellation = sessionGateway.cancel(handle)) {
            ProviderActionResult.Accepted -> Unit
            is ProviderActionResult.Rejected -> error(
                "Provider session ${handle.providerRunId.value} could not be cancelled after plan rejection: " +
                    "${cancellation.reason.ifBlank { reason }}",
            )
        }
    }

    suspend fun decideFailureEscalation(
        run: WorkflowRun,
        gateId: ApprovalGateId,
        approved: Boolean,
        decidedByRoleId: RoleDefinitionId?,
        note: String?,
        nowEpochMillis: Long,
    ): WorkflowRun {
        require(!run.status.isTerminal()) {
            "Workflow ${run.id.value} is already ${run.status}"
        }
        val gate = requireNotNull(gateRepository.get(gateId)) {
            "Approval gate ${gateId.value} does not exist"
        }
        require(gate.workflowRunId == run.id) {
            "Approval gate ${gateId.value} belongs to another workflow"
        }
        require(gate.kind == ApprovalGateKind.FailureEscalation) {
            "Approval gate ${gateId.value} is not a failure escalation gate"
        }
        require(gate.status == ApprovalGateStatus.Pending) {
            "Approval gate ${gateId.value} is already resolved"
        }
        gateCoordinator.requireDecider(gate, decidedByRoleId, nowEpochMillis)

        val taskDefinitionId = requireNotNull(gate.taskDefinitionId) {
            "Failure escalation gate ${gateId.value} has no task"
        }
        val taskRun = requireNotNull(run.taskRuns[taskDefinitionId]) {
            "Task run ${taskDefinitionId.value} is missing"
        }
        require(taskRun.status == TaskRunStatus.Escalated) {
            "Task ${taskDefinitionId.value} is ${taskRun.status}, not Escalated"
        }

        val nextRun = if (approved) {
            TaskRunTransitions.requireAllowed(TaskRunStatus.Escalated, TaskRunStatus.Retrying)
            run.copy(
                status = WorkflowRunStatus.Running,
                taskRuns = run.taskRuns + (
                    taskDefinitionId to taskRun.copy(
                        status = TaskRunStatus.Retrying,
                        attempt = taskRun.attempt + 1,
                        assignedProviderId = null,
                        providerRunId = null,
                        externalRunId = null,
                        artifacts = emptyList(),
                        blockingReason = null,
                        progress = null,
                        progressMessage = note ?: "Failure escalation approved; retry scheduled",
                        // The keeper chose to try again: the count of slow attempts starts over.
                        timedOutAttempts = 0,
                    )
                ),
                updatedAtEpochMillis = nowEpochMillis,
            )
        } else {
            // The task failed and the person declined to retry it: it ends Failed, as when the engine reads the same
            // decision back (WorkflowEngine.resolveEscalation). Cancelled means "did not run", which a failure handler
            // and the run's log must not mistake this for.
            TaskRunTransitions.requireAllowed(TaskRunStatus.Escalated, TaskRunStatus.Failed)
            run.copy(
                status = WorkflowRunStatus.Failed,
                taskRuns = run.taskRuns + (
                    taskDefinitionId to taskRun.copy(
                        status = TaskRunStatus.Failed,
                        blockingReason = null,
                        progressMessage = note ?: "Failure escalation rejected",
                    )
                ),
                updatedAtEpochMillis = nowEpochMillis,
            )
        }

        val decidedGate = if (approved) {
            gate.approve(decidedByRoleId, note, nowEpochMillis)
        } else {
            gate.reject(decidedByRoleId, note, nowEpochMillis)
        }
        val decisionEvent = ApprovalDecisionReceived(
            workflowRunId = run.id,
            taskDefinitionId = taskDefinitionId,
            gateId = gateId,
            approved = approved,
            decidedByRoleId = decidedByRoleId,
            occurredAtEpochMillis = nowEpochMillis,
        )

        val decisionStore = failureEscalationDecisionStore
        if (decisionStore != null) {
            val committed = decisionStore.commitFailureEscalationDecision(
                FailureEscalationDecisionCommit(
                    expectedGateId = gateId,
                    decidedGate = decidedGate,
                    nextRun = nextRun,
                    decisionEvent = decisionEvent,
                ),
            )
            require(committed) {
                "Approval gate ${gateId.value} was resolved concurrently"
            }
        } else {
            gateCoordinator.decide(
                id = gateId,
                approved = approved,
                decidedByRoleId = decidedByRoleId,
                note = note,
                nowEpochMillis = nowEpochMillis,
            )
        }
        if (!approved) {
            val reason = note ?: "Failure escalation rejected"
            eventSink?.append(TaskFailed(run.id, taskDefinitionId, reason, nowEpochMillis))
            eventSink?.append(WorkflowFailed(run.id, reason, nowEpochMillis))
        }

        return nextRun
    }

    private fun WorkflowRunStatus.isTerminal(): Boolean = this in setOf(
        WorkflowRunStatus.Completed,
        WorkflowRunStatus.Failed,
        WorkflowRunStatus.Cancelled,
    )
}

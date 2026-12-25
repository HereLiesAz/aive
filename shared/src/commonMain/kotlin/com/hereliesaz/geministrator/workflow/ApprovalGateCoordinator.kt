package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.ApprovalDecisionReceived
import com.hereliesaz.geministrator.events.ApprovalRequired
import com.hereliesaz.geministrator.events.HumanDecisionRequired
import com.hereliesaz.geministrator.events.WorkflowEventSink
import com.hereliesaz.geministrator.policy.InProcessPolicyDecisionPoint
import com.hereliesaz.geministrator.policy.PolicyAction
import com.hereliesaz.geministrator.policy.PolicyContext
import com.hereliesaz.geministrator.policy.PolicyDecision
import com.hereliesaz.geministrator.policy.PolicyDecisionPoint
import com.hereliesaz.geministrator.policy.PolicyRequest
import com.hereliesaz.geministrator.policy.PolicyResource
import com.hereliesaz.geministrator.policy.PolicySubject
import com.hereliesaz.geministrator.policy.isAllowed
import com.hereliesaz.geministrator.policy.recordPolicyDecision
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ApprovalGateCoordinator(
    private val repository: ApprovalGateRepository,
    private val eventSink: WorkflowEventSink,
) {
    private val mutex = Mutex()

    /** Records a deny or require-approval policy decision about a gate on the run timeline. */
    suspend fun recordPolicyDecision(
        request: PolicyRequest,
        decision: PolicyDecision,
        nowEpochMillis: Long,
    ) {
        eventSink.recordPolicyDecision(request, decision, nowEpochMillis)
    }

    /**
     * Asks the policy decision point whether [decidedByRoleId] (null for a person) may decide
     * [gate], records a denial, and fails with the denial's reason, as the former inline check did.
     */
    suspend fun requireDecider(
        gate: ApprovalGate,
        decidedByRoleId: RoleDefinitionId?,
        nowEpochMillis: Long,
        policy: PolicyDecisionPoint = InProcessPolicyDecisionPoint,
    ) {
        val request = PolicyRequest(
            subject = PolicySubject.decider(decidedByRoleId),
            action = PolicyAction.DecideApprovalGate(gate.kind),
            resource = PolicyResource.gate(gate.id, gate.requiredRoleId),
            context = PolicyContext(workflowRunId = gate.workflowRunId, taskDefinitionId = gate.taskDefinitionId),
        )
        val decision = policy.decide(request)
        if (decision.isAllowed) return
        recordPolicyDecision(request, decision, nowEpochMillis)
        throw IllegalArgumentException(decision.reason)
    }

    suspend fun open(
        id: ApprovalGateId,
        workflowRunId: WorkflowRunId,
        taskDefinitionId: TaskDefinitionId?,
        kind: ApprovalGateKind,
        reason: String,
        requiredRoleId: RoleDefinitionId? = null,
        requiresHuman: Boolean = false,
        nowEpochMillis: Long,
    ): ApprovalGate = mutex.withLock {
        val existing = repository.get(id)
        if (existing != null) return@withLock existing

        val gate = ApprovalGate(
            id = id,
            workflowRunId = workflowRunId,
            taskDefinitionId = taskDefinitionId,
            kind = kind,
            reason = reason,
            requiredRoleId = requiredRoleId,
            requiresHuman = requiresHuman,
            createdAtEpochMillis = nowEpochMillis,
        )
        repository.put(gate)

        if (taskDefinitionId != null) {
            eventSink.append(
                ApprovalRequired(
                    workflowRunId = workflowRunId,
                    taskDefinitionId = taskDefinitionId,
                    gateId = id,
                    reason = reason,
                    occurredAtEpochMillis = nowEpochMillis,
                ),
            )
        }
        if (requiresHuman) {
            eventSink.append(
                HumanDecisionRequired(
                    workflowRunId = workflowRunId,
                    taskDefinitionId = taskDefinitionId,
                    reason = reason,
                    occurredAtEpochMillis = nowEpochMillis,
                ),
            )
        }
        gate
    }

    suspend fun claimPlanApproval(
        id: ApprovalGateId,
        intent: ApprovalDecisionIntent,
        decidedByRoleId: RoleDefinitionId?,
        note: String?,
    ): ApprovalGate = mutex.withLock {
        val current = requireNotNull(repository.get(id)) {
            "Approval gate ${id.value} does not exist"
        }
        require(current.kind == ApprovalGateKind.PlanApproval) {
            "Approval gate ${id.value} is not a plan gate"
        }
        // A rejection may take over a decision left unfinished; an approval starts only from Pending.
        require(
            current.status == ApprovalGateStatus.Pending ||
                (current.status == ApprovalGateStatus.Applying && intent == ApprovalDecisionIntent.Reject),
        ) {
            "Approval gate ${id.value} is already being applied or resolved"
        }
        val applying = current.applying(intent, decidedByRoleId, note)
        repository.put(applying)
        applying
    }

    suspend fun decide(
        id: ApprovalGateId,
        approved: Boolean,
        decidedByRoleId: RoleDefinitionId?,
        note: String?,
        nowEpochMillis: Long,
        /** Approved without asking, under a keeper's delegation (ProgressiveDelegation.kt). */
        byDelegation: Boolean = false,
    ): ApprovalGate = mutex.withLock {
        val current = requireNotNull(repository.get(id)) {
            "Approval gate ${id.value} does not exist"
        }
        require(!byDelegation || (approved && current.kind == ApprovalGateKind.PlanApproval)) {
            "Only an approved plan gate can be decided by delegation"
        }
        require(current.status == ApprovalGateStatus.Pending || current.status == ApprovalGateStatus.Applying) {
            "Approval gate ${id.value} is already resolved"
        }

        val decided = if (approved) {
            current.approve(decidedByRoleId, note, nowEpochMillis)
        } else {
            current.reject(decidedByRoleId, note, nowEpochMillis)
        }
        repository.put(decided)
        eventSink.append(
            ApprovalDecisionReceived(
                workflowRunId = decided.workflowRunId,
                taskDefinitionId = decided.taskDefinitionId,
                gateId = decided.id,
                approved = approved,
                decidedByRoleId = decidedByRoleId,
                occurredAtEpochMillis = nowEpochMillis,
                byDelegation = byDelegation,
            ),
        )
        decided
    }
}

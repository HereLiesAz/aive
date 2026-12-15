package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.EscalationPolicy
import com.hereliesaz.geministrator.domain.StepEffect
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.VerificationPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.memory.MemoryVariantRegister

/** A proposed change to a workflow definition, made against exactly one base. A record, never an order: nothing applies it. */
data class WorkflowRevisionProposal(
    /** [WorkflowRevisionGate.hashOf] of the definition this was written against. */
    val baseDefinitionHash: String,
    val proposed: WorkflowDefinition,
    val rationale: String,
    /** Who wrote it: a creature, the queen, a negotiating peer. Informational. */
    val author: String,
)

/** One reason a revision is not a plain accept. */
sealed interface WorkflowRevisionFinding {
    val taskId: TaskDefinitionId?
    val message: String

    /** A gate the base had is gone or weaker. These reject. */
    data class GateRemoved(override val taskId: TaskDefinitionId, val gate: String) : WorkflowRevisionFinding {
        override val message get() = "Step '${taskId.value}' loses its $gate."
    }

    /** A retry or escalation policy is weaker than the base's. These go to the Keeper. */
    data class RecoveryWeakened(override val taskId: TaskDefinitionId, val what: String) : WorkflowRevisionFinding {
        override val message get() = "Step '${taskId.value}' has a weaker $what."
    }

    /** The revision can do something the base could not. These go to the Keeper. */
    data class CapabilityAdded(override val taskId: TaskDefinitionId, val capability: String) : WorkflowRevisionFinding {
        override val message get() = "Step '${taskId.value}' gains $capability."
    }
}

/** What the gate made of a proposal. Only [Accept] means no gate or capability changed; none of these applies anything. */
sealed interface WorkflowRevisionVerdict {
    data object Accept : WorkflowRevisionVerdict
    data class NeedsKeeper(val findings: List<WorkflowRevisionFinding>) : WorkflowRevisionVerdict
    data class Reject(val reasons: List<String>) : WorkflowRevisionVerdict
}

/**
 * Checks a [WorkflowRevisionProposal] against its base. Pure. Reject when the base is stale, the existing
 * [WorkflowGraphValidator] finds errors, or an approval, verification or approval-step gate was removed or weakened.
 * NeedsKeeper when it adds a tool, an effect, a non-creature executor or more token allowance than the base had, or
 * adds an effectful step. Otherwise Accept. Never applies the revision (docs/THREAT_MODEL.md, invariant 15).
 */
object WorkflowRevisionGate {
    fun hashOf(definition: WorkflowDefinition): String = MemoryVariantRegister.stableHash(definition.toString())

    fun check(base: WorkflowDefinition, proposal: WorkflowRevisionProposal): WorkflowRevisionVerdict {
        if (proposal.baseDefinitionHash != hashOf(base)) {
            return WorkflowRevisionVerdict.Reject(listOf("The revision was written against a different version of the workflow."))
        }
        val errors = WorkflowGraphValidator.validate(proposal.proposed)
        if (errors.isNotEmpty()) return WorkflowRevisionVerdict.Reject(errors.map { it.humanReadable() })

        val after = proposal.proposed.tasks.associateBy { it.id }
        val removedGates = mutableListOf<WorkflowRevisionFinding>()
        val added = mutableListOf<WorkflowRevisionFinding>()
        for (old in base.tasks) {
            val new = after[old.id]
            if (new == null) {
                gatesOf(old).forEach { removedGates += WorkflowRevisionFinding.GateRemoved(old.id, "$it (step removed)") }
                continue
            }
            if (old.approvalPolicy.strength() > new.approvalPolicy.strength()) {
                removedGates += WorkflowRevisionFinding.GateRemoved(old.id, "approval")
            }
            if (old.verificationPolicy is VerificationPolicy.Required && new.verificationPolicy !is VerificationPolicy.Required) {
                removedGates += WorkflowRevisionFinding.GateRemoved(old.id, "verification")
            }
            if (old.executor.withoutPlacement() is TaskExecutor.HumanApproval && new.executor.withoutPlacement() !is TaskExecutor.HumanApproval) {
                removedGates += WorkflowRevisionFinding.GateRemoved(old.id, "approval step")
            }
            added += capabilityGrowth(old, new)
            if (new.retryPolicy.maxAttempts < old.retryPolicy.maxAttempts || !new.retryPolicy.retryOn.containsAll(old.retryPolicy.retryOn)) {
                added += WorkflowRevisionFinding.RecoveryWeakened(old.id, "retry policy")
            }
            if (old.escalationPolicy != new.escalationPolicy &&
                (new.escalationPolicy.strength() < old.escalationPolicy.strength() || new.escalationPolicy is EscalationPolicy.Reassign)
            ) {
                added += WorkflowRevisionFinding.RecoveryWeakened(old.id, "escalation policy")
            }
        }
        for (task in proposal.proposed.tasks) {
            if (base.tasks.any { it.id == task.id }) continue
            added += capabilityGrowth(null, task)
        }
        if (removedGates.isNotEmpty()) return WorkflowRevisionVerdict.Reject(removedGates.map { it.message })
        return if (added.isEmpty()) WorkflowRevisionVerdict.Accept else WorkflowRevisionVerdict.NeedsKeeper(added)
    }

    private fun ApprovalPolicy.strength(): Int = when (this) {
        ApprovalPolicy.None -> 0
        is ApprovalPolicy.RoleApproval -> 1
        ApprovalPolicy.HumanApproval -> 2
    }

    private fun EscalationPolicy.strength(): Int = when (this) {
        EscalationPolicy.FailWorkflow -> 0
        is EscalationPolicy.Reassign -> 1
        EscalationPolicy.RequireHumanDecision -> 2
    }

    private fun gatesOf(task: TaskDefinition): List<String> = buildList {
        if (task.approvalPolicy != ApprovalPolicy.None) add("approval")
        if (task.verificationPolicy is VerificationPolicy.Required) add("verification")
        if (task.executor.withoutPlacement() is TaskExecutor.HumanApproval) add("approval step")
    }

    private fun capabilityGrowth(old: TaskDefinition?, new: TaskDefinition): List<WorkflowRevisionFinding> = buildList {
        val oldTools = old?.contract?.allowedTools.orEmpty().toSet()
        (new.contract?.allowedTools.orEmpty().toSet() - oldTools).forEach {
            add(WorkflowRevisionFinding.CapabilityAdded(new.id, "the tool '$it'"))
        }
        val oldEffects = old?.contract?.effects.orEmpty()
        (new.contract?.effects.orEmpty() - oldEffects - StepEffect.None).forEach {
            add(WorkflowRevisionFinding.CapabilityAdded(new.id, "the effect $it"))
        }
        val newExec = new.executor.withoutPlacement()
        if (newExec != null && newExec !is TaskExecutor.RoleAgent && newExec !is TaskExecutor.HumanApproval && newExec != old?.executor.withoutPlacement()) {
            add(WorkflowRevisionFinding.CapabilityAdded(new.id, "a new executor (${newExec::class.simpleName})"))
        }
        val oldAllowance = old?.contract?.tokenAllowance
        val newAllowance = new.contract?.tokenAllowance
        val grew = when {
            newAllowance == null -> old?.contract != null && oldAllowance != null
            old == null -> true
            else -> oldAllowance != null && newAllowance > oldAllowance
        }
        if (grew) add(WorkflowRevisionFinding.CapabilityAdded(new.id, "a larger token allowance"))
    }
}

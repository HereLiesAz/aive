package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.EscalationPolicy
import com.hereliesaz.geministrator.domain.RetryPolicy
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskContract
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.VerificationPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.memory.stableHash
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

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
 * [WorkflowGraphValidator] finds errors, or a gate was removed or weakened: an approval, a verification (another checker
 * or a criterion missing), an approval step, a held output, or a step's wait on a person's approval.
 * NeedsKeeper when it adds a tool, an effect, a non-creature executor, a placement on another device, a different run
 * condition or more token allowance than the base had, adds an effectful step, or weakens recovery. Otherwise Accept. Never applies the revision (docs/THREAT_MODEL.md, invariant 15).
 *
 * The rules are the queen's, in Rust (`aive-queen`, `revision.check`); the fingerprints, the graph validator's findings
 * and each step's resolved executor go in from here.
 */
object WorkflowRevisionGate {
    fun hashOf(definition: WorkflowDefinition): String = stableHash(definition.toString())

    fun check(
        base: WorkflowDefinition,
        proposal: WorkflowRevisionProposal,
        roles: Collection<RoleDefinition> = emptyList(),
    ): WorkflowRevisionVerdict {
        val ruling: RevisionRuling = askQueenRules(
            "revision.check",
            RevisionAsk(
                baseHash = hashOf(base),
                writtenAgainst = proposal.baseDefinitionHash,
                errors = WorkflowGraphValidator.validate(proposal.proposed).map { it.humanReadable() },
                base = base.tasks.map { factsOf(it, roles) },
                proposed = proposal.proposed.tasks.map { factsOf(it, roles) },
            ),
        )
        val findings = ruling.findings.map(RevisionFound::finding)
        return when (ruling.verdict) {
            "accept" -> WorkflowRevisionVerdict.Accept
            "needsKeeper" -> WorkflowRevisionVerdict.NeedsKeeper(findings)
            else -> WorkflowRevisionVerdict.Reject(ruling.reasons + findings.map { it.message })
        }
    }

    private fun factsOf(task: TaskDefinition, roles: Collection<RoleDefinition>) = RevisionStep(
        id = task.id.value,
        dependsOn = task.dependsOn.map { it.value },
        condition = task.condition,
        holdOutput = task.holdOutput,
        placed = isPlaced(task, roles),
        approvalPolicy = task.approvalPolicy,
        verificationPolicy = task.verificationPolicy,
        executor = executorOf(task, roles),
        retryPolicy = task.retryPolicy,
        escalationPolicy = task.escalationPolicy,
        optional = task.optional,
        contract = task.contract,
    )

    /** True when the step's work, or its role's, may be placed on another device. */
    private fun isPlaced(task: TaskDefinition, roles: Collection<RoleDefinition>): Boolean {
        val role = task.roleId?.let { id -> roles.firstOrNull { it.id == id } }
        return runCatching { task.effectiveExecutor(role) }.getOrNull() is TaskExecutor.Distributed
    }

    /** The executor that does the work, resolved through the step's role; null when it cannot be resolved. */
    private fun executorOf(task: TaskDefinition, roles: Collection<RoleDefinition>): TaskExecutor? {
        val role = task.roleId?.let { id -> roles.firstOrNull { it.id == id } }
        if (task.executor == null && task.roleId != null && role == null) return null
        return runCatching { task.effectiveExecutor(role).withoutPlacement() }.getOrNull()
    }

    /**
     * The gate's answer for a run amendment: the task list [tasks] proposed for [base] by [author], against the base's own hash.
     * Run-time amendment (see [RunAmend]) refuses a [WorkflowRevisionVerdict.Reject]; a [WorkflowRevisionVerdict.NeedsKeeper]
     * is returned so the caller can show it, but does not stop a step made from a template (those add tools and an allowance by design).
     */
    fun checkAmendment(
        base: WorkflowDefinition,
        tasks: List<TaskDefinition>,
        roles: Collection<RoleDefinition>,
        author: String,
    ): WorkflowRevisionVerdict =
        check(base, WorkflowRevisionProposal(hashOf(base), base.copy(tasks = tasks), "run-time amendment", author), roles)
}

/** One step as the gate reads it; [executor] is the resolved one. */
@Serializable
private data class RevisionStep(
    val id: String,
    val dependsOn: List<String>,
    val condition: TaskCondition,
    val holdOutput: Boolean,
    val placed: Boolean,
    val approvalPolicy: ApprovalPolicy,
    val verificationPolicy: VerificationPolicy,
    val executor: TaskExecutor?,
    val retryPolicy: RetryPolicy,
    val escalationPolicy: EscalationPolicy,
    val optional: Boolean,
    val contract: TaskContract?,
)

@Serializable
private data class RevisionAsk(
    val baseHash: String,
    val writtenAgainst: String,
    val errors: List<String>,
    val base: List<RevisionStep>,
    val proposed: List<RevisionStep>,
)

/** A finding as Rust names it. */
@Serializable
private data class RevisionFound(val kind: String, val task: String, val what: String) {
    fun finding(): WorkflowRevisionFinding {
        val id = TaskDefinitionId(task)
        return when (kind) {
            "gateRemoved" -> WorkflowRevisionFinding.GateRemoved(id, what)
            "recoveryWeakened" -> WorkflowRevisionFinding.RecoveryWeakened(id, what)
            "capabilityAdded" -> WorkflowRevisionFinding.CapabilityAdded(id, what)
            else -> error("Unknown revision finding '$kind'")
        }
    }
}

@Serializable
private data class RevisionRuling(val verdict: String, val reasons: List<String>, val findings: List<RevisionFound>)

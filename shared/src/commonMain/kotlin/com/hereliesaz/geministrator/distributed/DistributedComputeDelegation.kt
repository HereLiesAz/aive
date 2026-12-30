package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.domain.MAX_WORK_SLICES
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.ScriptLanguage
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.effectiveExecutor

sealed interface ComputeDelegationTarget {
    data object Local : ComputeDelegationTarget
    data object AnyRemote : ComputeDelegationTarget

    data class Node(val nodeId: String) : ComputeDelegationTarget {
        init {
            require(nodeId.isNotBlank()) { "Delegation node ID must not be blank" }
        }
    }
}

fun TaskDefinition.isComputeDelegatable(): Boolean =
    baseDelegatedExecutor() !is TaskExecutor.HumanApproval

fun TaskDefinition.computeDelegationTarget(): ComputeDelegationTarget {
    val distributed = executor as? TaskExecutor.Distributed ?: return ComputeDelegationTarget.Local
    val requiredNodes = distributed.requirements.requiredNodeIds
    return if (requiredNodes.size == 1) {
        ComputeDelegationTarget.Node(requiredNodes.single())
    } else {
        ComputeDelegationTarget.AnyRemote
    }
}

fun TaskDefinition.withComputeDelegation(target: ComputeDelegationTarget): TaskDefinition {
    val existing = executor as? TaskExecutor.Distributed
    val delegate = baseDelegatedExecutor()
    if (delegate is TaskExecutor.HumanApproval) return this

    return when (target) {
        ComputeDelegationTarget.Local -> {
            if (existing == null) {
                this
            } else {
                val restoredExecutor = if (
                    delegate is TaskExecutor.RoleAgent &&
                    roleId == delegate.roleId
                ) {
                    null
                } else {
                    delegate
                }
                copy(executor = restoredExecutor)
            }
        }

        ComputeDelegationTarget.AnyRemote -> {
            val requirements = (existing?.requirements ?: DistributedComputeRequirements()).copy(
                requiredNodeIds = emptySet(),
                preferredNodeIds = emptySet(),
            )
            copy(
                executor = TaskExecutor.Distributed(
                    delegate = delegate,
                    requirements = requirements,
                    label = "Any available device",
                    slices = existing?.slices ?: 1,
                ),
            )
        }

        is ComputeDelegationTarget.Node -> {
            val requirements = (existing?.requirements ?: DistributedComputeRequirements()).copy(
                requiredNodeIds = setOf(target.nodeId),
                preferredNodeIds = setOf(target.nodeId),
            )
            copy(
                executor = TaskExecutor.Distributed(
                    delegate = delegate,
                    requirements = requirements,
                    label = "Assigned device",
                    slices = existing?.slices ?: 1,
                ),
            )
        }
    }
}

/** Whether this step can be divided between devices: only a JavaScript script in the local sandbox can. [role] is the step's, for one that runs what its role runs. */
fun TaskDefinition.isSplittable(role: RoleDefinition? = null): Boolean = divisible(role) != null

/** How many devices this step is divided between; 1 when it runs whole. */
fun TaskDefinition.slices(): Int = (executor as? TaskExecutor.Distributed)?.slices ?: 1

/**
 * This step divided into [slices] pieces, one for each device that can take part. One piece is the whole step: on the device it was given
 * to, or on this one when any device would have done. Refused for a step that cannot be divided.
 */
fun TaskDefinition.withSlices(slices: Int, role: RoleDefinition? = null): TaskDefinition {
    val script = requireNotNull(divisible(role)) { "Only a JavaScript step that runs on the device can be split" }
    require(slices in 1..MAX_WORK_SLICES) { "A step is split between 1 and $MAX_WORK_SLICES devices" }
    val existing = executor as? TaskExecutor.Distributed
    if (slices == 1) {
        if (existing == null) return this
        return if (computeDelegationTarget() is ComputeDelegationTarget.Node) copy(executor = existing.copy(slices = 1)) else copy(executor = script)
    }
    return copy(executor = (existing ?: TaskExecutor.Distributed(delegate = script, label = "Any available device")).copy(slices = slices))
}

private fun TaskDefinition.divisible(role: RoleDefinition?): TaskExecutor.Script? {
    val effective = effectiveExecutor(role)
    val script = (if (effective is TaskExecutor.Distributed) effective.delegate else effective) as? TaskExecutor.Script
    return script?.takeIf { it.language == ScriptLanguage.JavaScript && it.runner == ScriptRunner.LocalSandbox }
}

fun WorkflowDefinition.withWorkflowComputeDelegation(
    target: ComputeDelegationTarget,
): WorkflowDefinition = copy(
    tasks = tasks.map { task ->
        if (task.isComputeDelegatable()) task.withComputeDelegation(target) else task
    },
)

fun WorkflowDefinition.withRoleComputeDelegation(
    roleId: RoleDefinitionId,
    target: ComputeDelegationTarget,
): WorkflowDefinition = copy(
    tasks = tasks.map { task ->
        if (task.isAssignedToRole(roleId) && task.isComputeDelegatable()) {
            task.withComputeDelegation(target)
        } else {
            task
        }
    },
)

fun WorkflowDefinition.withTaskComputeDelegation(
    taskId: TaskDefinitionId,
    target: ComputeDelegationTarget,
): WorkflowDefinition = copy(
    tasks = tasks.map { task ->
        if (task.id == taskId && task.isComputeDelegatable()) {
            task.withComputeDelegation(target)
        } else {
            task
        }
    },
)

fun TaskDefinition.isAssignedToRole(roleId: RoleDefinitionId): Boolean {
    if (this.roleId == roleId) return true
    return baseDelegatedExecutor() == TaskExecutor.RoleAgent(roleId)
}

private fun TaskDefinition.baseDelegatedExecutor(): TaskExecutor {
    val effective = effectiveExecutor()
    return if (effective is TaskExecutor.Distributed) effective.delegate else effective
}

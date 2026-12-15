package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AcceptanceCriterion
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskResource
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.workflow.WorkflowRevisionGate
import com.hereliesaz.geministrator.workflow.WorkflowRevisionProposal
import com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict

/** The one place an agent step is made from a role, used by the control API's creature builder and by the hive editor. */
internal object HiveSteps {
    const val NAME_MAX = 60

    fun agent(
        role: RoleDefinition, id: String, name: String, objective: String = "",
        dependsOn: Set<TaskDefinitionId> = emptySet(), humanApproval: Boolean = false,
        acceptanceCriteria: List<AcceptanceCriterion> = emptyList(), resources: List<TaskResource> = emptyList(),
    ): TaskDefinition = TaskDefinition(
        id = TaskDefinitionId(id),
        name = name.trim().take(NAME_MAX),
        objective = objective.ifEmpty { role.description.ifBlank { role.name } },
        roleId = role.id,
        executor = TaskExecutor.RoleAgent(role.id),
        dependsOn = dependsOn,
        acceptanceCriteria = acceptanceCriteria,
        approvalPolicy = if (humanApproval) ApprovalPolicy.HumanApproval else ApprovalPolicy.None,
        resources = resources,
    )

    fun uniqueId(stem: String, taken: Set<String>): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) stem else "$stem-$it" }.first { it !in taken }

    fun slug(text: String): String = text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)
}

/** What an edit of a hive copy came to: the new definition, or why it was refused (nothing changes then). */
internal sealed interface HiveEdit {
    data class Valid(val definition: WorkflowDefinition) : HiveEdit
    data class Refused(val reason: String) : HiveEdit
}

/**
 * Pure edits of a detached hive copy beyond wait relationships: rename, duplicate, remove and add a step. Every result goes through
 * [WorkflowRevisionGate] against the copy as it stood (the graph validator, and no approval, verification or approval step dropped);
 * a result that only widens what a step may do is allowed, since the keeper is the one editing. Removal never leaves a dangling wait:
 * what waited on the removed step waits on what it waited on, or the removal is refused. Nothing here saves or runs anything.
 */
internal object HiveStructureEdits {
    const val MAX_STEPS = 24

    fun rename(base: WorkflowDefinition, id: TaskDefinitionId, name: String, roles: Collection<RoleDefinition> = emptyList()): HiveEdit {
        val clean = name.trim().take(HiveSteps.NAME_MAX)
        if (clean.isEmpty()) return HiveEdit.Refused("A step needs a name.")
        val task = base.tasks.firstOrNull { it.id == id } ?: return HiveEdit.Refused("That step is not in this hive.")
        if (task.name == clean) return HiveEdit.Refused("That is already its name.")
        return finish(base, base.copy(tasks = base.tasks.map { if (it.id == id) it.copy(name = clean) else it }), roles)
    }

    fun duplicate(base: WorkflowDefinition, id: TaskDefinitionId, roles: Collection<RoleDefinition> = emptyList()): HiveEdit {
        val task = base.tasks.firstOrNull { it.id == id } ?: return HiveEdit.Refused("That step is not in this hive.")
        if (!task.effectiveExecutor().isTerrariumCreature()) return HiveEdit.Refused("Only a creature can be duplicated.")
        if (base.tasks.size >= MAX_STEPS) return HiveEdit.Refused("A hive holds at most $MAX_STEPS steps.")
        val taken = base.tasks.map { it.id.value }.toSet()
        val copy = task.copy(id = TaskDefinitionId(HiveSteps.uniqueId("${task.id.value}-copy".take(40), taken)), name = "${task.name} copy".take(HiveSteps.NAME_MAX))
        return finish(base, base.copy(tasks = base.tasks + copy), roles)
    }

    fun add(
        base: WorkflowDefinition, role: RoleDefinition, name: String, after: Set<TaskDefinitionId> = emptySet(),
        roles: Collection<RoleDefinition> = emptyList(),
    ): HiveEdit {
        val clean = name.trim().take(HiveSteps.NAME_MAX)
        if (clean.isEmpty()) return HiveEdit.Refused("A step needs a name.")
        if (base.tasks.size >= MAX_STEPS) return HiveEdit.Refused("A hive holds at most $MAX_STEPS steps.")
        if (after.any { id -> base.tasks.none { it.id == id } }) return HiveEdit.Refused("It would wait on a step that is not in this hive.")
        val taken = base.tasks.map { it.id.value }.toSet()
        val id = HiveSteps.uniqueId(HiveSteps.slug(clean).ifEmpty { "creature" }, taken)
        return finish(base, base.copy(tasks = base.tasks + HiveSteps.agent(role, id, clean, dependsOn = after)), roles)
    }

    fun remove(base: WorkflowDefinition, id: TaskDefinitionId, roles: Collection<RoleDefinition> = emptyList()): HiveEdit {
        val task = base.tasks.firstOrNull { it.id == id } ?: return HiveEdit.Refused("That step is not in this hive.")
        if (!task.effectiveExecutor().isTerrariumCreature()) return HiveEdit.Refused("Only a creature can be removed here.")
        if (base.tasks.size <= 1) return HiveEdit.Refused("A hive needs at least one step.")
        val waitedOnByOutcome = base.tasks.firstOrNull { other ->
            when (val c = other.condition) {
                TaskCondition.Always -> false
                is TaskCondition.OnAnyOutcome -> c.ofTask == id
                is TaskCondition.OnFailure -> c.ofTask == id
            }
        }
        if (waitedOnByOutcome != null) return HiveEdit.Refused("${waitedOnByOutcome.name} is set to run on the outcome of this step, so it cannot be removed.")
        // Whoever waited on it now waits on what it waited on, so nothing is orphaned and no wait is silently lost.
        val rest = base.tasks.filter { it.id != id }.map { other ->
            if (id in other.dependsOn) other.copy(dependsOn = (other.dependsOn - id) + task.dependsOn) else other
        }
        return finish(base, base.copy(tasks = rest), roles)
    }

    private fun finish(base: WorkflowDefinition, candidate: WorkflowDefinition, roles: Collection<RoleDefinition>): HiveEdit =
        when (val verdict = WorkflowRevisionGate.check(base, WorkflowRevisionProposal(WorkflowRevisionGate.hashOf(base), candidate, "hive copy edit", "keeper"), roles)) {
            is WorkflowRevisionVerdict.Reject -> HiveEdit.Refused(verdict.reasons.joinToString(" "))
            // The keeper is the one editing a copy, so a step that can do more than another is theirs to allow.
            is WorkflowRevisionVerdict.NeedsKeeper, WorkflowRevisionVerdict.Accept -> HiveEdit.Valid(candidate)
        }
}

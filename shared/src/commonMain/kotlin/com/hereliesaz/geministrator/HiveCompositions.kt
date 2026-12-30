package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.azphalt.WorkflowCompositionComponent
import com.hereliesaz.geministrator.azphalt.WorkflowCompositionComponentKind
import com.hereliesaz.geministrator.distributed.withSlices
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hive_edit_gate_refused
import com.hereliesaz.geministrator.resources.hive_edit_max_steps
import com.hereliesaz.geministrator.resources.hive_edit_needs_one_step
import com.hereliesaz.geministrator.workflow.WorkflowComposer

/** The hive this step runs inside itself as one creature; null for every other step. */
internal fun TaskDefinition.nestedHive(): WorkflowDefinitionId? = when (val now = executor) {
    is TaskExecutor.NestedWorkflow -> now.workflowDefinitionId
    is TaskExecutor.Distributed -> (now.delegate as? TaskExecutor.NestedWorkflow)?.workflowDefinitionId
    else -> null
}

internal fun WorkflowDefinition.nestedHives(): List<WorkflowDefinitionId> = tasks.mapNotNull { it.nestedHive() }.distinct()

/** This hive with each nested hive in [names] called by its other ID. */
internal fun WorkflowDefinition.renamingNested(names: Map<WorkflowDefinitionId, WorkflowDefinitionId>): WorkflowDefinition {
    fun TaskExecutor.renamed(): TaskExecutor = when (this) {
        is TaskExecutor.NestedWorkflow -> names[workflowDefinitionId]?.let { this.copy(workflowDefinitionId = it) } ?: this
        is TaskExecutor.Distributed -> this.copy(delegate = delegate.renamed())
        else -> this
    }
    return copy(tasks = tasks.map { task -> task.copy(executor = task.executor?.renamed()) })
}

/** What the editor can compose a copy from, and where the hives inside it are read and saved. */
internal class HiveLibrary(
    val components: suspend () -> List<WorkflowCompositionComponent>,
    /** A hive this device keeps, by ID; null when it is not here. */
    val find: suspend (WorkflowDefinitionId) -> WorkflowDefinition?,
    /** Saves the copy under a name, with the hives inside it that so far are only in the editor. */
    val save: suspend (WorkflowDefinition, String, List<WorkflowDefinition>) -> Unit,
)

/** The steps a component brings: a hive's or a fragment's. Null for a role, which Add a step offers. */
internal fun WorkflowCompositionComponent.asHive(): WorkflowDefinition? = when (kind) {
    WorkflowCompositionComponentKind.Workflow -> workflow
    WorkflowCompositionComponentKind.Fragment -> fragment?.let {
        WorkflowDefinition(WorkflowDefinitionId("fragment-${it.id.value}"), it.name, description, it.tasks)
    }
    WorkflowCompositionComponentKind.Role -> null
}

internal sealed interface HiveFold {
    /** [parent] runs [inside] as one creature. [inside] is not saved until the copy is. */
    data class Folded(val parent: WorkflowDefinition, val inside: WorkflowDefinition) : HiveFold
    data class Refused(val why: HiveEdit.Refused) : HiveFold
}

/**
 * Edits of a hive copy that move whole parts of it: a step of another kind, several steps taken out or folded into a hive that runs as one
 * creature, a hive put in as one step or as its own steps, and a step split across devices. Each result is held to the same gate as
 * [HiveStructureEdits]. A fold is the exception: its steps keep their approvals inside, so only the graph rules apply to it.
 */
internal object HiveCompositions {
    /** [newcomer] joins the copy; the first step it brings waits for [after]. A [name] is given to a single step only. */
    fun add(
        base: WorkflowDefinition, newcomer: TerrariumNewcomer, after: TaskDefinitionId?, name: String = "",
        roles: Collection<RoleDefinition> = emptyList(),
    ): HiveEdit {
        val added = when (val result = addTerrariumCreature(base, newcomer)) {
            is TerrariumDependencyEditResult.Applied -> result.definition
            is TerrariumDependencyEditResult.Rejected -> return refused(result.reason)
            TerrariumDependencyEditResult.NoChange -> return HiveEdit.Valid(base)
        }
        if (added.tasks.size > HiveStructureEdits.MAX_STEPS) return tooMany()
        val fresh = added.tasks.drop(base.tasks.size)
        val clean = name.trim().take(HiveSteps.NAME_MAX)
        val placed = added.copy(tasks = base.tasks + fresh.mapIndexed { index, task ->
            task.copy(
                dependsOn = if (index == 0 && after != null) task.dependsOn + after else task.dependsOn,
                name = if (fresh.size == 1 && clean.isNotEmpty()) clean else task.name,
            )
        })
        return HiveStructureEdits.finish(base, placed, roles)
    }

    fun bud(base: WorkflowDefinition, id: TaskDefinitionId, roles: Collection<RoleDefinition> = emptyList()): HiveEdit {
        if (base.tasks.size >= HiveStructureEdits.MAX_STEPS) return tooMany()
        return settle(base, budTerrariumCreature(base, id), roles)
    }

    fun takeOut(base: WorkflowDefinition, ids: Set<TaskDefinitionId>, roles: Collection<RoleDefinition> = emptyList()): HiveEdit {
        if (base.tasks.all { it.id in ids }) return HiveEdit.Refused(Res.string.hive_edit_needs_one_step)
        return settle(base, removeTerrariumCreatures(base, ids), roles)
    }

    /** [insideId] names the new inner hive while the copy is open; saving gives it an ID of its own. */
    fun fold(base: WorkflowDefinition, ids: Set<TaskDefinitionId>, insideId: WorkflowDefinitionId): HiveFold =
        when (val result = foldTerrariumCircuit(base, ids)) {
            is TerrariumFoldResult.Rejected -> HiveFold.Refused(refused(result.reason))
            is TerrariumFoldResult.Folded -> HiveFold.Folded(
                result.parent.renamingNested(mapOf(result.circuit.id to insideId)),
                result.circuit.copy(id = insideId, name = result.circuit.name.take(NAME_MAX)),
            )
        }

    /** [child] runs as one creature that waits for [after]. */
    fun nest(base: WorkflowDefinition, child: WorkflowDefinition, after: TaskDefinitionId?, roles: Collection<RoleDefinition> = emptyList()): HiveEdit {
        if (base.tasks.size >= HiveStructureEdits.MAX_STEPS) return tooMany()
        val id = freshId(base, child.name)
        return composed(base, roles) {
            WorkflowComposer.nest(base, child, id, name = child.name.take(HiveSteps.NAME_MAX), objective = child.description?.ifBlank { null } ?: child.name, dependsOn = setOfNotNull(after))
        }
    }

    /** [child]'s own steps join the copy; those that waited for nothing wait for [after]. */
    fun inline(base: WorkflowDefinition, child: WorkflowDefinition, after: TaskDefinitionId?, roles: Collection<RoleDefinition> = emptyList()): HiveEdit {
        val steps = child.withoutSpareQueen(base)
        if (base.tasks.size + steps.tasks.size > HiveStructureEdits.MAX_STEPS) return tooMany()
        val namespace = freshId(base, child.name).value
        return composed(base, roles) { WorkflowComposer.inline(base, steps, namespace, connectFrom = setOfNotNull(after)) }
    }

    /** [child]'s own steps take the place of the step [id]: a nested hive opened up where it stands, or a role's step given to a whole hive. */
    fun replace(base: WorkflowDefinition, id: TaskDefinitionId, child: WorkflowDefinition, roles: Collection<RoleDefinition> = emptyList()): HiveEdit {
        val steps = child.withoutSpareQueen(base)
        if (base.tasks.size - 1 + steps.tasks.size > HiveStructureEdits.MAX_STEPS) return tooMany()
        val nested = base.tasks.firstOrNull { it.id == id }?.nestedHive() != null
        return composed(base, roles) {
            if (nested) WorkflowComposer.replaceTask(base, id, steps) else WorkflowComposer.expandRoleTask(base, id, steps)
        }
    }

    fun split(base: WorkflowDefinition, id: TaskDefinitionId, slices: Int, roles: Collection<RoleDefinition> = emptyList()): HiveEdit =
        composed(base, roles) {
            base.copy(tasks = base.tasks.map { task -> if (task.id == id) task.withSlices(slices, roles.firstOrNull { it.id == task.roleId }) else task })
        }

    /** The hives in [known] that [definition] runs inside itself, however deep: what saving the copy must save with it. */
    fun inside(definition: WorkflowDefinition, known: Map<WorkflowDefinitionId, WorkflowDefinition>): List<WorkflowDefinition> {
        val found = linkedMapOf<WorkflowDefinitionId, WorkflowDefinition>()
        val next = ArrayDeque(definition.nestedHives())
        while (next.isNotEmpty()) {
            val hive = known[next.removeFirst()] ?: continue
            if (hive.id in found) continue
            found[hive.id] = hive
            next.addAll(hive.nestedHives())
        }
        return found.values.toList()
    }

    /** A queen nothing waits for and who waits for nothing is left behind when [base] has its own: one hive has one queen. */
    private fun WorkflowDefinition.withoutSpareQueen(base: WorkflowDefinition): WorkflowDefinition {
        if (!hasQueen(base)) return this
        val waitedOn = tasks.flatMap { it.dependsOn }.toSet()
        val rest = tasks.filterNot { task ->
            task.effectiveExecutor() == TaskExecutor.RoleAgent(BuiltInRoles.Orchestrator.id) && task.dependsOn.isEmpty() && task.id !in waitedOn
        }
        return if (rest.isEmpty()) this else copy(tasks = rest)
    }

    private fun freshId(base: WorkflowDefinition, name: String): TaskDefinitionId =
        TaskDefinitionId(HiveSteps.uniqueId(HiveSteps.slug(name).ifEmpty { "hive" }, base.tasks.map { it.id.value.substringBefore('.') }.toSet()))

    private fun composed(base: WorkflowDefinition, roles: Collection<RoleDefinition>, change: () -> WorkflowDefinition): HiveEdit = try {
        HiveStructureEdits.finish(base, change(), roles)
    } catch (refusal: IllegalArgumentException) {
        refused(refusal.message.orEmpty())
    }

    private fun settle(base: WorkflowDefinition, result: TerrariumDependencyEditResult, roles: Collection<RoleDefinition>): HiveEdit = when (result) {
        is TerrariumDependencyEditResult.Applied -> HiveStructureEdits.finish(base, result.definition, roles)
        is TerrariumDependencyEditResult.Rejected -> refused(result.reason)
        TerrariumDependencyEditResult.NoChange -> HiveEdit.Valid(base)
    }

    private fun refused(reason: String) = HiveEdit.Refused(Res.string.hive_edit_gate_refused, listOf(reason))

    private fun tooMany() = HiveEdit.Refused(Res.string.hive_edit_max_steps, listOf(HiveStructureEdits.MAX_STEPS))

    /** An inner hive is named after its steps, so a long list is cut. */
    private const val NAME_MAX = 80
}

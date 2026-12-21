package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.persistence.WorkflowPersistence

/**
 * Transactional authoring façade around [WorkflowComposer]. UI code chooses components and edges;
 * this service performs graph mutations, validates the result, and persists only valid definitions.
 */
class WorkflowCompositionService(
    private val persistence: WorkflowPersistence,
) {
    suspend fun reassignRole(
        definition: WorkflowDefinition,
        taskId: TaskDefinitionId,
        roleId: RoleDefinitionId,
    ): WorkflowDefinition {
        requireNotNull(persistence.roles.get(roleId)) { "Role ${roleId.value} is not installed" }
        val found = definition.tasks.any { it.id == taskId }
        require(found) { "Task ${taskId.value} is not defined" }
        return validated(
            definition.copy(
                tasks = definition.tasks.map { task ->
                    if (task.id == taskId) {
                        task.copy(roleId = roleId, executor = TaskExecutor.RoleAgent(roleId))
                    } else {
                        task
                    }
                },
            ),
        )
    }

    suspend fun addNestedWorkflow(
        definition: WorkflowDefinition,
        childId: WorkflowDefinitionId,
        taskId: TaskDefinitionId,
        dependsOn: Set<TaskDefinitionId> = emptySet(),
    ): WorkflowDefinition {
        val child = requireNotNull(persistence.definitions.get(childId)) {
            "Workflow ${childId.value} is not installed"
        }
        return validated(
            WorkflowComposer.nest(
                parent = definition,
                child = child,
                taskId = taskId,
                dependsOn = dependsOn,
            ),
        )
    }

    suspend fun inlineWorkflow(
        definition: WorkflowDefinition,
        childId: WorkflowDefinitionId,
        namespace: String,
        connectFrom: Set<TaskDefinitionId> = emptySet(),
        connectTo: Set<TaskDefinitionId> = emptySet(),
        roleOverrides: Map<RoleDefinitionId, RoleDefinitionId> = emptyMap(),
    ): WorkflowDefinition {
        requireInstalledRoles(roleOverrides.values)
        val child = requireNotNull(persistence.definitions.get(childId)) {
            "Workflow ${childId.value} is not installed"
        }
        return validated(
            WorkflowComposer.inline(
                parent = definition,
                child = child,
                namespace = namespace,
                connectFrom = connectFrom,
                connectTo = connectTo,
                roleOverrides = roleOverrides,
            ),
        )
    }

    suspend fun expandRoleTask(
        definition: WorkflowDefinition,
        taskId: TaskDefinitionId,
        replacementId: WorkflowDefinitionId,
        namespace: String = taskId.value,
        roleOverrides: Map<RoleDefinitionId, RoleDefinitionId> = emptyMap(),
    ): WorkflowDefinition {
        requireInstalledRoles(roleOverrides.values)
        val replacement = requireNotNull(persistence.definitions.get(replacementId)) {
            "Workflow ${replacementId.value} is not installed"
        }
        return validated(
            WorkflowComposer.expandRoleTask(
                definition = definition,
                taskId = taskId,
                replacement = replacement,
                namespace = namespace,
                roleOverrides = roleOverrides,
            ),
        )
    }

    /**
     * Adds tasks a habit proposed (see HabitInvocation) to [definition]: the first of them may wait on
     * [connectFrom], the rest keep the dependencies they came with. Task ids must be new. The result is
     * validated and returned, not saved, like every other method here; the proposal's own approval
     * policy is untouched, but the engine honors that policy only for an agent's plan, so every added
     * step also gets its own human-approval task right before it, until the keeper has approved that habit's
     * continued use ([continuedUse], by the habit's operation): then its step is added without a fresh approval
     * task. Completing that task is itself the keeper's approval of the habit's continued use (the native replay observer
     * records it), so the keeper is asked each time until they approve. An approval given earlier does not reach
     * a step already saved into a workflow without its task.
     */
    fun addProposedTasks(
        definition: WorkflowDefinition,
        tasks: List<TaskDefinition>,
        connectFrom: Set<TaskDefinitionId> = emptySet(),
        continuedUse: (operation: String) -> Boolean = { op ->
            com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.replayLedger?.isContinuedUseApproved(op) == true
        },
    ): WorkflowDefinition {
        require(tasks.isNotEmpty()) { "There is nothing to add." }
        val taken = definition.tasks.map { it.id }.toSet()
        val clashes = tasks.map { it.id }.filter { it in taken }
        require(clashes.isEmpty()) { "Task ids already in use: ${clashes.joinToString { it.value }}" }
        require(tasks.map { it.id }.distinct().size == tasks.size) { "Proposed task ids repeat." }
        val missing = connectFrom.filter { it !in taken }
        require(missing.isEmpty()) { "Cannot follow undefined tasks: ${missing.joinToString { it.value }}" }
        fun build(skipApproved: Boolean): WorkflowDefinition {
            val added = mutableListOf<TaskDefinition>()
            tasks.forEachIndexed { index, proposed ->
                val task = if (index == 0) proposed.copy(dependsOn = proposed.dependsOn + connectFrom) else proposed
                val gateId = TaskDefinitionId("${task.id.value}-approval")
                val operation = habitOperationOf(task.name)
                if (skipApproved && operation != null && continuedUse(operation)) {
                    added += task
                    return@forEachIndexed
                }
                require(gateId !in taken && added.none { it.id == gateId } && tasks.none { it.id == gateId }) {
                    "Task id already in use: ${gateId.value}"
                }
                added += TaskDefinition(
                    id = gateId,
                    name = "Approve: ${task.name}",
                    objective = "A person approves before ${task.name} runs." +
                        if (operation != null) " Approving also approves this habit's continued use: later reruns are added without asking again. Turn that off in the Habits panel." else "",
                    roleId = null,
                    executor = TaskExecutor.HumanApproval(),
                    dependsOn = task.dependsOn,
                )
                added += task.copy(dependsOn = setOf(gateId))
            }
            return validated(definition.copy(tasks = definition.tasks + added))
        }
        // A step the graph rules say must sit behind an approval (a repository mutation, a declared effect, a chat post)
        // keeps its approval task even for an approved habit: the approval of continued use never lifts those rules.
        val anyApproved = tasks.any { t -> habitOperationOf(t.name)?.let(continuedUse) == true }
        if (!anyApproved) return build(skipApproved = false)
        return try {
            build(skipApproved = true)
        } catch (_: IllegalArgumentException) {
            build(skipApproved = false)
        }
    }

    /** The operation of a habit step by its task name ("Habit: op" or "Habit step n of m: op"), else null. */
    private fun habitOperationOf(name: String): String? =
        if (name.startsWith("Habit: ") || name.startsWith("Habit step ")) name.substringAfter(": ").trim().ifBlank { null } else null

    /**
     * [tasks] with their ids made new for [definition]: the same ids when none is in use, else every id
     * given the smallest numeric suffix that clears them all, and the dependencies among them renamed to
     * match. A proposal can be added to a workflow more than once this way.
     */
    fun withFreshIds(definition: WorkflowDefinition, tasks: List<TaskDefinition>): List<TaskDefinition> {
        val taken = definition.tasks.map { it.id.value }.toSet()
        fun clashes(suffix: String) = tasks.any { task ->
            task.id.value + suffix in taken || task.id.value + suffix + "-approval" in taken
        }
        if (!clashes("")) return tasks
        var n = 2
        while (clashes("-$n")) n++
        val rename = tasks.associate { it.id to TaskDefinitionId("${it.id.value}-$n") }
        return tasks.map { task ->
            task.copy(
                id = rename.getValue(task.id),
                dependsOn = task.dependsOn.map { rename[it] ?: it }.toSet(),
            )
        }
    }

    suspend fun saveAs(
        definition: WorkflowDefinition,
        id: WorkflowDefinitionId,
        name: String = definition.name,
        description: String? = definition.description,
    ): WorkflowDefinition {
        val saved = validated(definition.copy(id = id, name = name, description = description))
        persistence.definitions.put(saved)
        return saved
    }

    suspend fun save(definition: WorkflowDefinition): WorkflowDefinition {
        val saved = validated(definition)
        persistence.definitions.put(saved)
        return saved
    }

    fun validated(definition: WorkflowDefinition): WorkflowDefinition {
        val errors = WorkflowGraphValidator.validate(definition)
        require(errors.isEmpty()) { "Invalid composed workflow: ${errors.joinToString("; ")}" }
        return definition
    }

    private suspend fun requireInstalledRoles(roleIds: Collection<RoleDefinitionId>) {
        roleIds.distinct().forEach { roleId ->
            requireNotNull(persistence.roles.get(roleId)) { "Role ${roleId.value} is not installed" }
        }
    }
}

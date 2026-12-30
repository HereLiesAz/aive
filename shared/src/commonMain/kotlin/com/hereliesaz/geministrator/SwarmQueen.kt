package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.toTaskExecutor
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/*
 * Every swarm has a queen (keeper decision D16): the built-in Orchestrator, one creature of the swarm.
 * A queen added here is placed the way Add creature places any role (WorkflowTerrariumAuthoring.kt,
 * addTerrariumCreature): a new creature, unwired, with nothing feeding her and nothing waiting on her.
 * Pure: nothing here saves or launches.
 */

@Serializable
private data class QueenSeatCreature(val id: String, val roleId: String?, val agentRoleId: String?)

@Serializable
private data class QueenSeatAsk(val orchestrator: String, val tasks: List<QueenSeatCreature>)

@Serializable
private data class QueenSeatRole(val id: String, val agent: Boolean)

@Serializable
private data class QueenSeatRolesAsk(val orchestrator: String, val roles: List<QueenSeatRole>, val builtInAgent: Boolean)

/** The id the queen would be added to [definition] under, or null when she is there (the rule is in Rust, `lifecycle/seat.rs`). */
private fun queenSeat(definition: WorkflowDefinition): String? = askQueenRules(
    "lifecycle.queenSeat",
    QueenSeatAsk(
        BuiltInRoles.Orchestrator.id.value,
        definition.tasks.map { task ->
            QueenSeatCreature(task.id.value, task.roleId?.value, (task.executor as? TaskExecutor.RoleAgent)?.roleId?.value)
        },
    ),
)

/** Whether [definition] has the queen: a creature whose role is the Orchestrator, named by its role or its executor. */
internal fun hasQueen(definition: WorkflowDefinition): Boolean = queenSeat(definition) == null

/**
 * [definition] with the queen added when it has none, otherwise [definition] itself. She is added unwired, so
 * every existing dependency and condition stays exactly as it was.
 */
internal fun ensureQueen(definition: WorkflowDefinition): WorkflowDefinition {
    val id = queenSeat(definition) ?: return definition
    val role = BuiltInRoles.Orchestrator
    val queen = TaskDefinition(
        id = TaskDefinitionId(id),
        name = role.name,
        objective = role.description.ifBlank { role.name },
        roleId = role.id,
        executor = role.executionSource.toTaskExecutor(role.id),
    )
    return definition.copy(tasks = definition.tasks + queen)
}

/**
 * Whether the queen is run by a model under [roles] (the keeper's own Orchestrator, else the built-in one). A swarm that
 * teaches the app needs one (keeper ruling): a queen who runs as code may steer other swarms, never the first lesson.
 */
internal fun queenRunsOnModel(roles: Collection<RoleDefinition>): Boolean = askQueenRules(
    "lifecycle.queenRunsOnModel",
    QueenSeatRolesAsk(
        BuiltInRoles.Orchestrator.id.value,
        roles.map { QueenSeatRole(it.id.value, it.executionSource == RoleExecutionSource.Agent) },
        BuiltInRoles.Orchestrator.executionSource == RoleExecutionSource.Agent,
    ),
)

package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.procedural.ActionHabitUse
import com.hereliesaz.geministrator.memory.procedural.ActionHabits

/**
 * Which habits replay without asking (docs/architecture/HABITS_AS_MEMORY.md, section 6). The owner's ruling, 2026-12-30: "Habits that don't
 * handle sensitive materials shouldn't need approval for replaying". So a habit asks only when it handled something that looks like a
 * credential, or when that is unknown, and then only until the keeper approves its continued use. A habit that is not a replay of an
 * agent's own tool call (a GitHub Action, a deployment) never asks for this reason: its receipt keeps no credential.
 *
 * This lifts no other gate: a step the graph rules put behind an approval keeps it ([WorkflowCompositionService.addProposedTasks]), and
 * a replayed call passes its MCP server's own consent setting.
 */
class HabitApproval(
    private val use: suspend (operation: String) -> ActionHabitUse? = { MemoryRuntimeBridge.actionHabitUse?.invoke(it) },
) {
    /** The operations among [steps] that need no approval task. */
    suspend fun unasked(steps: List<TaskDefinition>): Set<String> =
        steps.mapNotNull { operationOf(it.name) }.filter { approved(it) || !ActionHabits.isAction(it) || use(it)?.needsApproval == false }.toSet()

    /** Whether every one of [steps] replays a call that only reads and handled nothing sensitive. */
    suspend fun onlyReads(steps: List<TaskDefinition>): Boolean = steps.all { step ->
        operationOf(step.name)?.takeIf(ActionHabits::isAction)?.let { use(it) } == ActionHabitUse(needsApproval = false, onlyReads = true)
    }

    companion object {
        /** The operation of a habit step by its task name ("Habit: op" or "Habit step n of m: op"), else null. */
        fun operationOf(name: String): String? =
            if (name.startsWith("Habit: ") || name.startsWith("Habit step ")) name.substringAfter(": ").trim().ifBlank { null } else null

        /** Whether the keeper approved the continued use of the habit [operation]. */
        fun approved(operation: String): Boolean = MemoryRuntimeBridge.replayLedger?.isContinuedUseApproved(operation) == true
    }
}

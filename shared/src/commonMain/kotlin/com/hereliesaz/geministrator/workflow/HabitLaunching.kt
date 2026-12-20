package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.IntegrationPolicy
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation

/**
 * The launch path of an event-triggered macro that has no run to join (docs/architecture/HABITS_AS_MEMORY.md; macro-capture
 * design, sections 5 and 9). An event with no task to follow, or the event of a run that has finished, recalls an action habit
 * ([HabitLaunch]); effects exist only as tasks in a run, so the habit becomes a run of its own: one workflow whose only step is the
 * habit's, built by the same [WorkflowCompositionService.addProposedTasks] every added habit goes through.
 *
 * Nothing here is a gate of its own. The step is behind its human-approval task unless every earlier use of the habit ran ungated
 * (no consent asked, no effect declared: a macro of that kind only reads, and a read needs no one's permission) or the keeper has
 * approved its continued use, and the graph rules that force an approval ahead of an effect still do. The step's call goes through
 * the MCP host's consent gate like an agent's. So a macro that only reads starts on its own and its result is the run's artifact
 * (the surface a run already has; no new place is added for it), and every other macro waits for a person.
 *
 * It decides nothing about merit: the habit was already recalled, and found eligible (`HabitStepReplay.eligible`: uses, no recent
 * failure, no open contrast, no override), where the event was read.
 */
class HabitLaunching(
    private val composition: WorkflowCompositionService,
    private val propose: suspend (workflowId: String, ref: String, idPrefix: String) -> HabitInvocation.Result = { workflowId, ref, idPrefix ->
        MemoryRuntimeBridge.habitLaunchProposer?.invoke(workflowId, ref, idPrefix) ?: HabitInvocation.Result.Refused("Habit replay is off.")
    },
    /** As in [HabitLiveFiring]: whether any earlier use needed consent or declared an effect; false means none did. */
    private val needsApproval: suspend (operation: String) -> Boolean? = { operation ->
        MemoryRuntimeBridge.actionHabitNeedsApproval?.invoke(operation)
    },
) {
    sealed interface Plan {
        /** The run to start: [definition] holds the habit's step (behind its approval task unless none is needed). */
        data class Ready(val definition: WorkflowDefinition, val objective: String, val operation: String) : Plan

        data class Refused(val reason: String) : Plan
    }

    suspend fun plan(launch: HabitLaunch, definitionId: WorkflowDefinitionId): Plan {
        val prefix = "${EventHabitCues.HABIT_TASK_PREFIX}launch-${safe(launch.ref.removePrefix("proc:"))}"
        val proposed = when (val result = propose(launch.runId.value, launch.ref, prefix)) {
            is HabitInvocation.Result.Refused -> return Plan.Refused(result.reason)
            is HabitInvocation.Result.Proposed -> result.task
        }
        val operation = proposed.name.removePrefix("Habit: ")
        val ungated = ActionHabits.isAction(operation) && needsApproval(operation) == false
        val seed = WorkflowDefinition(
            id = definitionId,
            name = proposed.name.take(80),
            description = "One habit's step, started by an event (${launch.source}).",
            tasks = emptyList(),
            integrationPolicy = IntegrationPolicy.Manual,
            testDesignPolicy = TestDesignPolicy.None,
        )
        val definition = try {
            composition.addProposedTasks(
                seed, listOf(proposed),
                continuedUse = { op -> (ungated && op == operation) || MemoryRuntimeBridge.replayLedger?.isContinuedUseApproved(op) == true },
            )
        } catch (refusal: IllegalArgumentException) {
            return Plan.Refused(refusal.message ?: "the run could not take it.")
        }
        return Plan.Ready(definition, proposed.objective, operation)
    }

    private fun safe(text: String): String = text.map { if (it.isLetterOrDigit() || it == '.' || it == '_') it else '-' }.joinToString("")

    companion object {
        /** How long a launch waits for the run on screen to finish before it is dropped (a run replaces the one on screen, so it never starts over one). */
        const val MAX_WAIT_MILLIS: Long = 60 * 60_000L
    }
}

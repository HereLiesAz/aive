package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.chat.ChatPostStep
import com.hereliesaz.geministrator.domain.IntegrationPolicy
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.HabitSequences

/**
 * The launch path of an event-triggered macro that has no run to join (docs/architecture/HABITS_AS_MEMORY.md; macro-capture
 * design, sections 5 and 9). An event with no task to follow, or the event of a run that has finished, recalls an action habit
 * ([HabitLaunch]); effects exist only as tasks in a run, so the habit becomes a run of its own: one workflow whose only step is the
 * habit's, built by the same [WorkflowCompositionService.addProposedTasks] every added habit goes through.
 *
 * Nothing here is a gate of its own. The step is behind its human-approval task unless every earlier use of the habit ran ungated
 * (no consent asked, no effect declared: a macro of that kind only reads, and a read needs no one's permission) or the keeper has
 * approved its continued use, and the graph rules that force an approval ahead of an effect still do. The step's call goes through
 * the MCP host's consent gate like an agent's. So a macro that only reads starts on its own and posts what it read to the keeper's chat
 * with no model call and no approval (the owner's ruling: a text-only macro just posts to chat; [ChatPostStep.replayPostTask], the one
 * narrow exemption the graph validator makes), and every other macro waits for a person and keeps its result as the run's artifact.
 *
 * It decides nothing about merit: the habit was already recalled, and found eligible (`HabitStepReplay.eligible`: uses, no recent
 * failure, no open contrast, no override), where the event was read.
 */
class HabitLaunching(
    private val composition: WorkflowCompositionService,
    private val propose: suspend (workflowId: String, ref: String, idPrefix: String) -> HabitInvocation.Result = { workflowId, ref, idPrefix ->
        MemoryRuntimeBridge.habitLaunchProposer?.invoke(workflowId, ref, idPrefix) ?: HabitInvocation.Result.Refused("Habit replay is off.")
    },
    /** The chained tasks a sequence reference (`seq:`, see [HabitSequences]) proposes; each step is gated as a single habit's step is. */
    private val proposeSequence: suspend (workflowId: String, ref: String, idPrefix: String) -> HabitInvocation.SequenceResult = { workflowId, ref, idPrefix ->
        MemoryRuntimeBridge.habitSequenceProposer?.invoke(workflowId, ref, idPrefix) ?: HabitInvocation.SequenceResult.Refused("Habit replay is off.")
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
        val prefix = "${EventHabitCues.HABIT_TASK_PREFIX}launch-${EventHabitCues.refTag(launch.ref)}"
        val steps: List<TaskDefinition> = if (HabitSequences.operationsOf(launch.ref) != null) {
            when (val result = proposeSequence(launch.runId.value, launch.ref, prefix)) {
                is HabitInvocation.SequenceResult.Refused -> return Plan.Refused(result.reason)
                is HabitInvocation.SequenceResult.Proposed -> result.tasks
            }
        } else {
            when (val result = propose(launch.runId.value, launch.ref, prefix)) {
                is HabitInvocation.Result.Refused -> return Plan.Refused(result.reason)
                is HabitInvocation.Result.Proposed -> listOf(result.task)
            }
        }
        // A step's operation is what follows the colon of its name: "Habit: op" or "Habit step n of m: op".
        val operations = steps.map { it.name.substringAfter(": ") }
        val ungated = operations.filter { ActionHabits.isAction(it) && needsApproval(it) == false }.toSet()
        val seed = WorkflowDefinition(
            id = definitionId,
            name = steps.first().name.take(80),
            description = "One habit's steps, started by an event (${launch.source}).",
            tasks = emptyList(),
            integrationPolicy = IntegrationPolicy.Manual,
            testDesignPolicy = TestDesignPolicy.None,
        )
        val definition = try {
            composition.addProposedTasks(
                seed, steps,
                continuedUse = { op -> op in ungated || MemoryRuntimeBridge.replayLedger?.isContinuedUseApproved(op) == true },
            )
        } catch (refusal: IllegalArgumentException) {
            return Plan.Refused(refusal.message ?: "the run could not take it.")
        }
        // A macro that only reads (every step ungated, so no approval task was added) posts what it read to the keeper's chat, with no model
        // call and no approval: the one exemption the graph validator makes (ChatPostStep.isReadReplayPost). Every other macro keeps its
        // result as the run's artifact.
        val readsOnly = operations.all { it in ungated } && definition.tasks.none { it.executor is TaskExecutor.HumanApproval }
        val last = definition.tasks.lastOrNull { it.id in steps.map(TaskDefinition::id) }
        val posted = if (readsOnly && last != null) {
            try {
                composition.validated(definition.copy(tasks = definition.tasks + ChatPostStep.replayPostTask(TaskDefinitionId("${last.id.value}-post"), last.id)))
            } catch (refusal: IllegalArgumentException) {
                definition
            }
        } else {
            definition
        }
        return Plan.Ready(posted, steps.first().objective, operations.joinToString(" then "))
    }

    companion object {
        /** How long a launch waits for the run on screen to finish before it is dropped (a run replaces the one on screen, so it never starts over one). */
        const val MAX_WAIT_MILLIS: Long = 60 * 60_000L
    }
}

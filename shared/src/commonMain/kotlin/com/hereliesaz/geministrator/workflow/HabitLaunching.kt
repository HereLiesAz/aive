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
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.HabitSequences

/**
 * The launch path of an event-triggered macro that has no run to join (docs/architecture/HABITS_AS_MEMORY.md; macro-capture
 * design, sections 5 and 9). An event with no task to follow, or the event of a run that has finished, recalls an action habit
 * ([HabitLaunch]); effects exist only as tasks in a run, so the habit becomes a run of its own: one workflow whose only step is the
 * habit's, built by the same [WorkflowCompositionService.addProposedTasks] every added habit goes through.
 *
 * Nothing here is a gate of its own. The step is behind a human-approval task only when [HabitApproval] says the habit asks (it handled
 * something that looks like a credential, and the keeper has not approved its continued use) or the graph rules force an approval ahead of an
 * effect. The step's call goes through the MCP host's consent gate like an agent's. A macro that only reads posts what it read to the
 * keeper's chat with no model call and no approval (the owner's ruling: a text-only macro just posts to chat;
 * [ChatPostStep.replayPostTask], the one narrow exemption the graph validator makes); every other macro keeps its result as the run's
 * artifact.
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
    private val approval: HabitApproval = HabitApproval(),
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
        val operations = steps.mapNotNull { HabitApproval.operationOf(it.name) }
        val seed = WorkflowDefinition(
            id = definitionId,
            name = steps.first().name.take(80),
            description = "One habit's steps, started by an event (${launch.source}).",
            tasks = emptyList(),
            integrationPolicy = IntegrationPolicy.Manual,
            testDesignPolicy = TestDesignPolicy.None,
        )
        val definition = try {
            composition.addProposedTasks(seed, steps, unasked = approval.unasked(steps))
        } catch (refusal: IllegalArgumentException) {
            return Plan.Refused(refusal.message ?: "the run could not take it.")
        }
        // A macro that only reads (so no approval task was added) posts what it read to the keeper's chat, with no model
        // call and no approval: the one exemption the graph validator makes (ChatPostStep.isReadReplayPost). Every other macro keeps its
        // result as the run's artifact.
        val readsOnly = approval.onlyReads(steps) && definition.tasks.none { it.executor is TaskExecutor.HumanApproval }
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
        /** How long a launch waits for the unfinished runs to finish before it is dropped (what it starts makes events of its own, so it never starts beside one). */
        const val MAX_WAIT_MILLIS: Long = 60 * 60_000L
    }
}

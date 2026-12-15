package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.CreatureTab
import com.hereliesaz.geministrator.creatureNeedsYou
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.isTerminal

/** What happened to a hive that the keeper is told in words, with why. The spend stop, the review hold and a finished hive have their own notes already. */
internal enum class HiveTransition { Rested, Blocked, Stopped, Failed }

/** Which transition [run] is in now, or null when it is in none of them (pure: the same state gives the same answer). */
internal fun hiveTransition(definition: WorkflowDefinition, run: WorkflowRun): HiveTransition? = when (run.status) {
    WorkflowRunStatus.Cancelled -> HiveTransition.Stopped
    WorkflowRunStatus.Failed -> if (failedStepOf(definition, run)?.blockingReason != null) HiveTransition.Failed else null
    WorkflowRunStatus.Completed -> null
    else -> when {
        run.keeperPause != null -> HiveTransition.Rested
        run.globalPause != null || run.spendPause != null -> null
        firstBlockedReason(definition, run) != null -> HiveTransition.Blocked
        else -> null
    }
}

private fun failedStepOf(definition: WorkflowDefinition, run: WorkflowRun) =
    definition.tasks.firstOrNull { run.taskRuns[it.id]?.status.let { s -> s == TaskRunStatus.Failed || s == TaskRunStatus.Escalated } }
        ?.let { run.taskRuns[it.id] }

/** The reason of the first blocked step, when nothing else can move: every step still to do is blocked, none works, none waits on the keeper. */
private fun firstBlockedReason(definition: WorkflowDefinition, run: WorkflowRun): String? {
    val open = definition.tasks.mapNotNull { run.taskRuns[it.id] }.filter { !it.status.isTerminal() }
    if (open.isEmpty() || open.any { it.status != TaskRunStatus.Blocked || creatureNeedsYou(it) }) return null
    return open.firstNotNullOfOrNull { it.blockingReason?.message?.takeIf(String::isNotBlank) }
}

/** The one note for the hive's transition, with its reason, or null. Its id is stable for the hive and the transition, so it is said once. */
internal fun hiveLifecycleNote(definition: WorkflowDefinition, run: WorkflowRun): QueenNote? {
    val id = run.id.value
    val done = run.taskRuns.values.count { it.status == TaskRunStatus.Completed }.toString()
    val total = definition.tasks.size.toString()
    return when (hiveTransition(definition, run) ?: return null) {
        HiveTransition.Rested -> QueenNote(
            queenNoteId(id, "lifecycle", "rested", run.keeperPause?.pausedAtEpochMillis.toString()),
            QueenVoice.HiveRested, listOf(done, total), QueenLink.Story,
        )
        HiveTransition.Blocked -> {
            val reason = firstBlockedReason(definition, run).orEmpty()
            val first = definition.tasks.firstOrNull { run.taskRuns[it.id]?.status == TaskRunStatus.Blocked }
            QueenNote(
                queenNoteId(id, "lifecycle", "blocked", run.taskRuns.values.firstNotNullOfOrNull { it.blockingReason?.code }.orEmpty()),
                QueenVoice.HiveBlocked, listOf(queenSlot(reason, 160)),
                first?.let { QueenLink.Creature(it.id.value, CreatureTab.Needs) } ?: QueenLink.Story,
            )
        }
        HiveTransition.Stopped -> QueenNote(queenNoteId(id, "lifecycle", "stopped"), QueenVoice.HiveStopped, listOf(done, total), QueenLink.Story)
        HiveTransition.Failed -> {
            val taskRun = failedStepOf(definition, run)!!
            val index = definition.tasks.indexOfFirst { it.id == taskRun.taskDefinitionId }
            QueenNote(
                queenNoteId(id, "lifecycle", "failed", taskRun.taskDefinitionId.value),
                QueenVoice.HiveFailedBecause,
                listOf((index + 1).toString(), queenSlot(definition.tasks[index].name), queenSlot(taskRun.blockingReason?.message.orEmpty(), 160)),
                QueenLink.Creature(taskRun.taskDefinitionId.value, CreatureTab.Needs),
            )
        }
    }
}

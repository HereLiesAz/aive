package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.OutputQuarantine
import com.hereliesaz.geministrator.domain.QuarantineStatus
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.isAgent

/*
 * Septic quarantine (docs/Ecology-and-the-Swarm.md). The engine holds the output a septic role leaves behind, everything
 * that waits on it waits for the queen's ruling, and then runs with the output (released) or without it (kept).
 * These are the pure state changes; the engine applies the first two and the runtime applies the ruling.
 */

/** Blocking code of a task that waits for the queen's ruling on one of its inputs. Held: dependencies alone never release it. */
const val OUTPUT_QUARANTINE_PENDING: String = "OUTPUT_QUARANTINE_PENDING"

private const val SEPTIC_REASON = "Its creature is septic (Echo 85 or more)."

private val LEFT_OUTPUT = setOf(TaskRunStatus.Completed, TaskRunStatus.Failed, TaskRunStatus.Escalated)

/** An ended agent task with output that has no quarantine decision for this attempt yet. */
private fun isCandidate(task: TaskDefinition?, taskRun: TaskRun): Boolean =
    task != null && taskRun.status in LEFT_OUTPUT && taskRun.artifacts.isNotEmpty() &&
        taskRun.quarantine?.attempt != taskRun.attempt && (taskRun.executor ?: task.effectiveExecutor()).isAgent

/** Whether septic roles need to be known at all for this run now. */
internal fun WorkflowRun.hasQuarantineCandidate(definition: WorkflowDefinition): Boolean {
    val tasks = definition.tasks.associateBy { it.id }
    return taskRuns.any { (id, taskRun) -> isCandidate(tasks[id], taskRun) }
}

/** This run with the output of every ended task of a [septic] role held, pending the queen. The same instance if none. */
internal fun WorkflowRun.quarantineSeptic(definition: WorkflowDefinition, septic: Set<RoleDefinitionId>, nowEpochMillis: Long): WorkflowRun {
    val tasks = definition.tasks.associateBy { it.id }
    val held = taskRuns.filter { (id, taskRun) -> taskRun.assignedRoleId in septic && isCandidate(tasks[id], taskRun) }
        .mapValues { (_, taskRun) -> taskRun.copy(quarantine = OutputQuarantine(taskRun.attempt, SEPTIC_REASON)) }
    return if (held.isEmpty()) this else copy(taskRuns = taskRuns + held, updatedAtEpochMillis = nowEpochMillis)
}

private fun TaskCondition.target(): TaskDefinitionId? = when (this) {
    TaskCondition.Always -> null
    is TaskCondition.OnAnyOutcome -> ofTask
    is TaskCondition.OnFailure -> ofTask
}

/** Whether [task] reads, or is conditioned on, an output still waiting for the queen. */
private fun WorkflowRun.awaitsRuling(task: TaskDefinition): Boolean =
    (task.dependsOn + listOfNotNull(task.condition.target())).any {
        taskRuns[it]?.quarantine?.status == QuarantineStatus.Pending
    }

/** This run with every not-yet-started task that waits on a pending quarantine blocked. The same instance if none changed. */
internal fun WorkflowRun.holdForQuarantine(definition: WorkflowDefinition, nowEpochMillis: Long): WorkflowRun {
    if (taskRuns.values.none { it.quarantine?.status == QuarantineStatus.Pending }) return this
    val waiting = definition.tasks.mapNotNull { task ->
        val taskRun = taskRuns[task.id] ?: return@mapNotNull null
        val notStarted = taskRun.status == TaskRunStatus.Created || taskRun.status == TaskRunStatus.Ready ||
            // A task blocked for another held reason keeps that reason.
            (taskRun.status == TaskRunStatus.Blocked && taskRun.blockingReason?.code.let {
                it != OUTPUT_QUARANTINE_PENDING && it != ROLE_BUDGET_SPENT && it != SPEND_CAP_STOP &&
                    it != WorkflowRunFactory.EXECUTOR_INTEGRATION_UNAVAILABLE
            })
        if (!notStarted || !awaitsRuling(task)) return@mapNotNull null
        task.id to taskRun.copy(
            status = TaskRunStatus.Blocked,
            blockingReason = BlockingReason(OUTPUT_QUARANTINE_PENDING, "Waiting for the queen to check a quarantined output."),
        )
    }
    return if (waiting.isEmpty()) this else copy(taskRuns = taskRuns + waiting, updatedAtEpochMillis = nowEpochMillis)
}

/**
 * The queen's ruling on [taskId]'s pending quarantine, and the tasks that no longer wait on anything freed for the next
 * readiness pass. Null when there is nothing pending for [attempt] (already ruled, or the task has moved on).
 */
internal fun WorkflowRun.ruleQuarantine(
    definition: WorkflowDefinition,
    taskId: TaskDefinitionId,
    attempt: Int,
    release: Boolean,
    note: String,
    nowEpochMillis: Long,
): WorkflowRun? {
    val taskRun = taskRuns[taskId] ?: return null
    val quarantine = taskRun.quarantine ?: return null
    if (quarantine.status != QuarantineStatus.Pending || quarantine.attempt != attempt || taskRun.attempt != attempt) return null
    val status = if (release) QuarantineStatus.Released else QuarantineStatus.Kept
    var next = copy(
        taskRuns = taskRuns + (taskId to taskRun.copy(quarantine = quarantine.copy(status = status, ruling = note))),
        updatedAtEpochMillis = nowEpochMillis,
    )
    val freed = definition.tasks.mapNotNull { task ->
        val waiting = next.taskRuns[task.id]?.takeIf { it.blockingReason?.code == OUTPUT_QUARANTINE_PENDING }
        if (waiting == null || next.awaitsRuling(task)) null else task.id to waiting.copy(blockingReason = null)
    }
    if (freed.isNotEmpty()) next = next.copy(taskRuns = next.taskRuns + freed)
    // A run that was only waiting here goes on; one that also waits on a person keeps waiting.
    if (next.status == WorkflowRunStatus.AwaitingHuman && next.globalPause == null &&
        next.taskRuns.values.none { it.status == TaskRunStatus.AwaitingApproval || it.status == TaskRunStatus.Escalated }
    ) {
        next = next.copy(status = WorkflowRunStatus.Running)
    }
    return next
}

package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskClock
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun

/**
 * [run] written as the run machine writes its own snapshot ([RunMachineHandle.snapshot]), so a test can compare a run Kotlin made with
 * the machine's: `run=<status>` then one
 * `id:status:attempt:code:message:undecided:tokens:held:timedOut:provider:providerRun:retryNotBefore:estimate:externalRun:clock:artifactIds`
 * per task, sorted by id, spaces of a message written `_`. The estimate is 0: none is sent at open, so a run opened from the store has none
 * to reserve.
 */
internal fun runSnapshot(run: WorkflowRun, undecidedFailures: Set<TaskDefinitionId> = emptySet()): String =
    buildString {
        append("run=").append(run.status.name)
        run.taskRuns.entries.sortedBy { it.key.value }.forEach { (id, taskRun) ->
            append(' ').append(id.value).append(':').append(taskRun.status.name).append(':').append(taskRun.attempt)
                .append(':').append(dash(taskRun.blockingReason?.code))
                .append(':').append(dash(taskRun.blockingReason?.message?.replace(' ', '_')))
                .append(':').append(if (id in undecidedFailures) 1 else 0)
                .append(':').append(taskRun.usage?.totalTokens ?: 0L)
                .append(':').append(taskRun.heldAttempts)
                .append(':').append(taskRun.timedOutAttempts)
                .append(':').append(dash(taskRun.assignedProviderId?.value))
                .append(':').append(dash(taskRun.providerRunId?.value))
                .append(':').append(taskRun.retryNotBefore?.toString() ?: "-")
                .append(':').append(0L)
                .append(':').append(dash(taskRun.externalRunId))
                .append(':').append(clockSnapshot(taskRun.clock))
                .append(':').append(dash(taskRun.artifacts.joinToString("+") { it.id.value }))
        }
    }

/** An absent or empty value as the snapshot writes it. */
private fun dash(text: String?): String = if (text.isNullOrEmpty()) "-" else text

/** A clock as the snapshot writes it: its numbers joined by `/`, `-` for none. */
private fun clockSnapshot(clock: TaskClock?): String = clock?.let {
    listOf(
        it.attempt.toString(), it.startedAtEpochMillis.toString(), it.autoMillis.toString(), it.autoHardMillis.toString(),
        it.waitedMillis.toString(), it.waitingSinceEpochMillis?.toString() ?: "-", it.lastSeenEpochMillis.toString(),
        it.progressAtEpochMillis.toString(), it.softAtEpochMillis?.toString() ?: "-", it.activeMillisAtEnd?.toString() ?: "-",
    ).joinToString("/")
} ?: "-"

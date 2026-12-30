package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.creatureNeedsYou
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus

// What Kotlin says about a creature's clock. The run machine decides what the clock means (`aive_core::workflow::run`).

/**
 * The minutes the creature was allowed when it has passed that and is still working, else null. Pure over the
 * persisted clock (no `now`), so the status line needs no ticking composable and a keeper's edit shows at once.
 */
fun slowCreatureAllowedMinutes(task: TaskDefinition, taskRun: TaskRun): Int? {
    val clock = taskRun.clock?.takeIf { it.attempt == taskRun.attempt } ?: return null
    if (clock.softAtEpochMillis == null || creatureNeedsYou(taskRun)) return null
    if (taskRun.status != TaskRunStatus.Planning && taskRun.status != TaskRunStatus.Running &&
        taskRun.status != TaskRunStatus.Verifying
    ) {
        return null
    }
    val allowance = DeadlinePolicy.effective(task.timeLimit, ActiveClock.auto(clock))
    return if (allowance.unlimited) null else (allowance.millis / 60_000L).toInt().coerceAtLeast(1)
}

/** The text a creature stopped by its deadline carries; "timed out" is what the failover classifier reads. */
fun deadlineTimedOutMessage(activeMillis: Long, allowanceMillis: Long): String =
    "Timed out after ${minutes(activeMillis)} of work (allowed ${minutes(allowanceMillis)})"

private fun minutes(millis: Long): String {
    val m = (millis / 60_000L).coerceAtLeast(1)
    return if (m == 1L) "1 minute" else "$m minutes"
}

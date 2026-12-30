package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskClock

/**
 * Reads a [TaskClock]; the run machine moves it (`aive_core::workflow::run`). Pure: every call is given `now`. Active time is
 * elapsed time minus the intervals that do not count (waiting on the keeper, the app being away).
 */
object ActiveClock {
    fun auto(clock: TaskClock): Allowance =
        Allowance(clock.autoMillis, clock.autoHardMillis, if (clock.autoMillis > 0) Basis.Baseline else Basis.None)

    /** Active milliseconds; never negative, so a clock that stepped back counts as no progress. */
    fun active(clock: TaskClock, now: Long): Long {
        val open = clock.waitingSinceEpochMillis?.let { maxOf(0L, now - it) } ?: 0L
        return maxOf(0L, now - clock.startedAtEpochMillis - clock.waitedMillis - open)
    }

    /** At app start: the time the app was closed gets no credit or blame. */
    fun afterRestart(clock: TaskClock, now: Long): TaskClock {
        val at = maxOf(now, clock.lastSeenEpochMillis)
        val gap = at - clock.lastSeenEpochMillis
        return if (clock.waitingSinceEpochMillis != null) {
            clock.copy(lastSeenEpochMillis = at)
        } else {
            clock.copy(waitedMillis = clock.waitedMillis + gap, lastSeenEpochMillis = at)
        }
    }
}

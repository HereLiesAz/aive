package com.hereliesaz.aive

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * When each step of start-up happened, in milliseconds since the process began, in logcat under [TAG]: so a slow start says which step it was in,
 * and which thread did it. Cost: one log line per step.
 */
internal object StartupTrace {
    const val TAG = "AiveStartup"

    /** One line: the time since the process started, how long since the last mark, the thread, and what happened. */
    fun line(sinceProcessMillis: Long, sinceLastMillis: Long, thread: String, what: String): String =
        "+${sinceProcessMillis} ms (+${sinceLastMillis}) [$thread] $what"

    @Volatile private var last = 0L

    fun mark(what: String) {
        val now = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        val before = last
        last = now
        Log.i(TAG, line(now, if (before == 0L) 0L else now - before, Thread.currentThread().name, what))
    }
}

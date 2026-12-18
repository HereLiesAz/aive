package com.hereliesaz.geministrator

/**
 * Settings-screen hook for a crash log kept on this computer and never sent (the desktop app's `~/.aive/crash.log`). The keeper chooses to
 * look at it, copy it (to attach to an issue they write themselves), or erase it; nothing here reads it until they ask.
 */
data class LocalCrashLogSetting(
    /** The log's text now, or null when nothing has been recorded. */
    val read: () -> String?,
    /** Erases the log. */
    val clear: () -> Unit,
)

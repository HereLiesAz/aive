package com.hereliesaz.geministrator

/**
 * Settings-screen hook for a crash log kept on this computer (the desktop app's `~/.aive/crash.log`). The keeper chooses to look at it, copy
 * it, erase it, or put its newest crash into the report they share with the maintainer; nothing here reads it until they ask, and nothing
 * sends it but that report's own Send.
 */
data class LocalCrashLogSetting(
    /** The log's text now, or null when nothing has been recorded. */
    val read: () -> String?,
    /** Erases the log. */
    val clear: () -> Unit,
) {
    /** The newest crash in the log, its message and top frames first, or null when there is none. */
    fun newest(): String? = read()?.let(::newestCrash)

    companion object {
        private val ENTRY = Regex("""^\d{4}-\d\d-\d\dT\S+ thread=""", RegexOption.MULTILINE)

        /** The last entry of [log]: each begins with its time and thread. A log with no such line is taken whole. */
        fun newestCrash(log: String): String? = log.substring(ENTRY.findAll(log).lastOrNull()?.range?.first ?: 0).trim().ifEmpty { null }
    }
}

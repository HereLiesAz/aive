package com.hereliesaz.geministrator

import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * For a long-lived `CoroutineScope(SupervisorJob() + ...)`: a `launch` that throws is written to the
 * app log under [tag] instead of reaching the thread's default handler (which ends the process on Android).
 * Cancellation is not a failure and never reaches a handler.
 */
fun loggingExceptionHandler(tag: String): CoroutineExceptionHandler = CoroutineExceptionHandler { _, failure ->
    appLog(tag, "Unhandled coroutine failure: ${failure::class.simpleName}: ${failure.message}")
}

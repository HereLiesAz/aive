package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob

/**
 * The coroutine scope the screens launch from, with a handler for what a launch lets escape. A coroutine that throws on this scope is logged
 * (tag "Uncaught") and nothing else stops: it is a supervisor under the composition's scope, so the failure cancels neither the scope's
 * other work nor the composition. Cancellation never reaches the handler, and leaving the composition cancels everything on it. It shows no
 * message by itself: the code that launched the work knows what to say, and this is the net under it (docs/roadmap.md, Robustness).
 */
@Composable
internal fun rememberLoggedScope(): CoroutineScope {
    val composition = rememberCoroutineScope()
    return remember(composition) { loggedScope(composition.coroutineContext) }
}

/** [rememberLoggedScope]'s scope, over [parent]'s dispatcher and lifetime. */
internal fun loggedScope(parent: CoroutineContext): CoroutineScope = CoroutineScope(
    parent + SupervisorJob(parent[Job]) +
        CoroutineExceptionHandler { _, failure -> appLog("Uncaught", "${failure::class.simpleName}: ${failure.message}".take(300)) },
)

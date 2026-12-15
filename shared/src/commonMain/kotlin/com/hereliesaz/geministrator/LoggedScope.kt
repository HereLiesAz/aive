package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope

/**
 * The coroutine scope the screens launch from, with a handler for what a launch lets escape. A coroutine that throws on this scope is logged
 * (tag "Uncaught") rather than ending the app; cancellation never reaches the handler. It shows no message by itself: the code that launched
 * the work knows what to say, and this is the net under it (docs/roadmap.md, Robustness).
 */
@Composable
internal fun rememberLoggedScope(): CoroutineScope = rememberCoroutineScope {
    CoroutineExceptionHandler { _, failure -> appLog("Uncaught", "${failure::class.simpleName}: ${failure.message}".take(300)) }
}

package com.hereliesaz.aive

import androidx.activity.ComponentActivity
import com.hereliesaz.aznavrail.updates.AzUpdateResult
import com.hereliesaz.aznavrail.updates.play.AzPlayUpdates
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** The Play-only adapter delegates availability discovery without changing the existing UI. */
internal fun createPlayUpdateCheck(activity: ComponentActivity): PlayUpdateCheck? {
    return object : PlayUpdateCheck {
        override suspend fun isUpdateAvailable(): Boolean =
            suspendCancellableCoroutine { continuation ->
                AzPlayUpdates.query(activity.applicationContext) { result ->
                    if (!continuation.isActive) return@query
                    when (result) {
                        is AzUpdateResult.Available -> continuation.resume(true)
                        is AzUpdateResult.UpToDate -> continuation.resume(false)
                        is AzUpdateResult.Failed -> continuation.resumeWithException(IllegalStateException(result.reason))
                        is AzUpdateResult.Skipped -> continuation.resumeWithException(IllegalStateException("Play update check unavailable"))
                    }
                }
            }
    }
}

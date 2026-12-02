package com.hereliesaz.aive

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.hereliesaz.geministrator.PlatformAsk
import com.hereliesaz.geministrator.PlatformAskAction

internal sealed interface AndroidUpdateState {
    data object Idle : AndroidUpdateState
    data object Checking : AndroidUpdateState
    data object PlayUpdateAvailable : AndroidUpdateState
    data class GithubUpdateAvailable(val version: String, val pageUrl: String) : AndroidUpdateState
    /** A copy Play installed cannot take the GitHub APK (different signing key); update through Play. */
    data object GithubBlockedByPlay : AndroidUpdateState
    data class Error(val message: String) : AndroidUpdateState
}

/** The update prompt as an ask in the world's stack: what is available, where it is, and a way to put it off. Empty when there is nothing to say. */
@Composable
internal fun androidUpdateAsks(
    state: AndroidUpdateState,
    onOpenGithubRelease: () -> Unit,
    onOpenPlayStore: () -> Unit,
    onDismiss: () -> Unit,
): List<PlatformAsk> = when (state) {
    is AndroidUpdateState.GithubUpdateAvailable -> listOf(
        PlatformAsk(
            "update", stringResource(R.string.update_github_title, state.version), stringResource(R.string.update_github_body),
            listOf(
                PlatformAskAction(stringResource(R.string.update_open_github), onOpenGithubRelease),
                PlatformAskAction(stringResource(R.string.update_later), onDismiss),
            ),
        ),
    )

    AndroidUpdateState.PlayUpdateAvailable -> listOf(
        PlatformAsk(
            "update", stringResource(R.string.update_play_title), stringResource(R.string.update_play_body),
            listOf(
                PlatformAskAction(stringResource(R.string.update_open_play_store), onOpenPlayStore),
                PlatformAskAction(stringResource(R.string.update_later), onDismiss),
            ),
        ),
    )

    AndroidUpdateState.GithubBlockedByPlay -> listOf(
        PlatformAsk(
            "update", stringResource(R.string.update_blocked_title), stringResource(R.string.update_blocked_body),
            listOf(
                PlatformAskAction(stringResource(R.string.update_open_play_store), onOpenPlayStore),
                PlatformAskAction(stringResource(R.string.update_dismiss), onDismiss),
            ),
        ),
    )

    is AndroidUpdateState.Error -> listOf(
        PlatformAsk(
            "update", stringResource(R.string.update_error_title), stringResource(R.string.update_error_body),
            listOf(PlatformAskAction(stringResource(R.string.update_dismiss), onDismiss)),
        ),
    )

    else -> emptyList()
}

/**
 * True when [candidate] is a later version than [current]. Dotted numeric parts compare in order;
 * a non-numeric or oversized part counts as 0. At equal numbers a final release is newer than a
 * pre-release of it (`1.0.0` > `1.0.0-rc1`), and a pre-release is never newer than the final.
 */
internal fun isNewerVersion(candidate: String, current: String): Boolean {
    fun split(value: String): Pair<List<Long>, Boolean> {
        val trimmed = value.trim().removePrefix("v")
        val numbers = trimmed.substringBefore('-').split('.').map { it.toLongOrNull() ?: 0L }
        return numbers to trimmed.contains('-')
    }

    val (left, leftPre) = split(candidate)
    val (right, rightPre) = split(current)
    val size = maxOf(left.size, right.size)
    for (index in 0 until size) {
        val a = left.getOrElse(index) { 0L }
        val b = right.getOrElse(index) { 0L }
        if (a != b) return a > b
    }
    return rightPre && !leftPre
}

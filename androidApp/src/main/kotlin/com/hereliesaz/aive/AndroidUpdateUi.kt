package com.hereliesaz.aive

import com.hereliesaz.geministrator.PlatformNote
import com.hereliesaz.geministrator.update.isNewerVersion
import com.hereliesaz.geministrator.PlatformNoteAction
import com.hereliesaz.geministrator.queen.QueenNote
import com.hereliesaz.geministrator.queen.QueenVoice

internal sealed interface AndroidUpdateState {
    data object Idle : AndroidUpdateState
    data object Checking : AndroidUpdateState
    data object PlayUpdateAvailable : AndroidUpdateState
    data class GithubUpdateAvailable(val version: String, val pageUrl: String) : AndroidUpdateState
    /** A copy Play installed cannot take the GitHub APK (different signing key); update through Play. */
    data object GithubBlockedByPlay : AndroidUpdateState
    data class Error(val message: String) : AndroidUpdateState
}

/**
 * The update message for the message box: what is available and one way to act on it, or nothing when there is nothing to say.
 * The state is the check's own, so the same state gives the same note id and it is said once.
 */
internal fun androidUpdateNote(
    state: AndroidUpdateState,
    onOpenGithubRelease: () -> Unit,
    onOpenPlayStore: () -> Unit,
): PlatformNote? = when (state) {
    is AndroidUpdateState.GithubUpdateAvailable -> PlatformNote(
        QueenNote("update-github-${state.version}", QueenVoice.UpdateGithub, args = listOf(state.version.filterNot { it.isISOControl() }.take(40))),
        PlatformNoteAction.OpenGithubRelease, onOpenGithubRelease,
    )
    AndroidUpdateState.PlayUpdateAvailable -> PlatformNote(QueenNote("update-play", QueenVoice.UpdatePlay), PlatformNoteAction.OpenPlayStore, onOpenPlayStore)
    AndroidUpdateState.GithubBlockedByPlay -> PlatformNote(QueenNote("update-blocked", QueenVoice.UpdateBlockedByPlay), PlatformNoteAction.OpenPlayStore, onOpenPlayStore)
    is AndroidUpdateState.Error -> PlatformNote(QueenNote("update-failed", QueenVoice.UpdateCheckFailed))
    AndroidUpdateState.Idle, AndroidUpdateState.Checking -> null
}

/**
 * The checker's offer as a state: the update is offered only when [candidate] is strictly newer than the [installed] build (every
 * dotted part compared in order, so the four-part `0.92.286.x` is read whole). An older or equal offer, or an installed version that
 * cannot be read, is no offer: the app never offers a downgrade.
 */
internal fun githubOfferOrIdle(candidate: String, pageUrl: String, installed: String?): AndroidUpdateState =
    if (installed != null && isNewerVersion(candidate, installed)) AndroidUpdateState.GithubUpdateAvailable(candidate, pageUrl)
    else AndroidUpdateState.Idle

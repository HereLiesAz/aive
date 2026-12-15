package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.QueenNote
import com.hereliesaz.geministrator.queen.QueenVoice
import com.hereliesaz.geministrator.update.DesktopUpdateOffer
import com.hereliesaz.geministrator.update.GithubReleaseFetch
import com.hereliesaz.geministrator.update.GithubRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Asks the GitHub release feed whether a newer build than this one exists (the same repository the Android build reads), and says so as a
 * message with an Open GitHub release link. It only looks: nothing is downloaded or installed. A development run (no packaged version) never asks.
 */
internal object DesktopUpdateCheck {
    const val INTERVAL_MILLIS: Long = 6L * 60L * 60L * 1000L

    private val packagedVersion: String? get() = System.getProperty("jpackage.app-version")?.takeIf(String::isNotBlank)

    /** A newer release than the one running, or null: none, no packaged version, or the feed could not be read (silently; the next check tries again). */
    suspend fun newerRelease(): GithubRelease? {
        val packaged = packagedVersion ?: return null
        val latest = withContext(Dispatchers.IO) {
            runCatching { GithubReleaseFetch.latest(DesktopUpdateOffer.installerName, "The-Aive-Desktop-Updater") }.getOrNull()
        }
        return DesktopUpdateOffer.offer(latest, packaged)
    }

    fun note(release: GithubRelease, open: (String) -> Unit): PlatformNote = PlatformNote(
        QueenNote("update-github-${release.version}", QueenVoice.UpdateGithub, args = listOf(release.version.filterNot { it.isISOControl() }.take(40))),
        PlatformNoteAction.OpenGithubRelease,
    ) { open(release.pageUrl) }
}

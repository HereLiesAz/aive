package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.queen.QueenNote
import com.hereliesaz.geministrator.queen.QueenVoice
import com.hereliesaz.geministrator.update.DesktopUpdateOffer
import com.hereliesaz.geministrator.update.GithubRelease
import com.hereliesaz.geministrator.update.GithubReleaseFetch
import com.hereliesaz.geministrator.update.GithubReleaseFile
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the offered update stands. */
internal sealed interface DesktopUpdateState {
    val release: GithubRelease

    /** Found on GitHub; nothing is downloaded. */
    data class Available(override val release: GithubRelease) : DesktopUpdateState

    /** The keeper asked for it: [percent] of it is on disk. */
    data class Downloading(override val release: GithubRelease, val percent: Int) : DesktopUpdateState

    /** On disk, and its SHA-256 is the one GitHub gives. */
    data class Ready(override val release: GithubRelease) : DesktopUpdateState

    /** The download or the opening failed; [attempt] tells one failure from the next. */
    data class Failed(override val release: GithubRelease, val reason: String, val attempt: Int) : DesktopUpdateState
}

/**
 * Asks the GitHub release feed whether a newer build than this one exists (the same repository the Android build reads), says so as a
 * message, and on the keeper's press downloads this computer's installer into [directory], checks it against GitHub's SHA-256 and size,
 * and, on a second press, checks it once more and opens it. It never downloads or opens anything by itself. A development run (no
 * packaged version) never asks.
 */
internal class DesktopUpdates(
    private val scope: CoroutineScope,
    private val downloader: DesktopResumableFileDownloader,
    private val openFile: (File) -> Unit,
    private val openPage: (String) -> Unit,
    private val packagedVersion: String? = System.getProperty("jpackage.app-version")?.takeIf(String::isNotBlank),
    private val directory: File = File(System.getProperty("user.home"), ".aive/updates"),
    private val latest: () -> GithubRelease? = {
        val extension = DesktopUpdateOffer.installerExtension(System.getProperty("os.name", ""), debian = File("/etc/debian_version").isFile)
        GithubReleaseFetch.latest(DesktopUpdateOffer.installerName(extension), "The-Aive-Desktop-Updater")
            // Another system's installer is worth knowing about, not downloading.
            ?.let { if (extension == null) it.copy(file = null) else it }
    },
) {
    private val mutableState = MutableStateFlow<DesktopUpdateState?>(null)

    /** The offered update, or null when none is known. */
    val state: StateFlow<DesktopUpdateState?> = mutableState.asStateFlow()

    /** Looks once. An unreadable feed is silent: the next check tries again. A download in progress or done is not disturbed by the same release. */
    suspend fun check() {
        val packaged = packagedVersion ?: return
        val found = withContext(Dispatchers.IO) {
            deleteInstalled(packaged)
            runCatching { latest() }.getOrNull()
        }
        val offer = DesktopUpdateOffer.offer(found, packaged) ?: return
        val current = mutableState.value
        if (current is DesktopUpdateState.Downloading || current?.release?.version == offer.version) return
        mutableState.value = DesktopUpdateState.Available(offer)
    }

    /** Installers of this build or an older one have done their work. */
    private fun deleteInstalled(packaged: String) {
        directory.listFiles().orEmpty().forEach { file ->
            val version = DesktopUpdateOffer.installerName.matchEntire(file.name.removeSuffix(".download"))?.groupValues?.get(1) ?: return@forEach
            if (DesktopUpdateOffer.offer(GithubRelease(version, ""), packaged) == null) file.delete()
        }
    }

    /** The keeper's press on Download. */
    fun download() {
        val current = mutableState.value ?: return
        val release = current.release
        val file = release.file ?: return
        val starting = DesktopUpdateState.Downloading(release, 0)
        if (current is DesktopUpdateState.Downloading || !mutableState.compareAndSet(current, starting)) return
        scope.launch {
            mutableState.value = attempt(release) {
                fetch(file) { progress ->
                    if (progress is DownloadProgress.Transferring) {
                        // By tens: each step replaces the last line in the log.
                        val percent = (progress.received * 10L / file.sizeBytes).toInt().coerceIn(0, 9) * 10
                        mutableState.value = DesktopUpdateState.Downloading(release, percent)
                    }
                }
                DesktopUpdateState.Ready(release)
            }
        }
    }

    /** The keeper's press on Open the installer. The file is hashed again first: it has been lying on disk. */
    fun openInstaller() {
        val current = mutableState.value as? DesktopUpdateState.Ready ?: return
        val file = current.release.file ?: return
        scope.launch {
            mutableState.value = attempt(current.release) {
                val installer = fetch(file) {}
                withContext(Dispatchers.IO) { openFile(installer) }
                current
            }
        }
    }

    private suspend fun fetch(file: GithubReleaseFile, onProgress: (DownloadProgress) -> Unit): File =
        downloader.downloadVerified(file.url, File(directory, file.name), file.sha256, file.sizeBytes, onProgress)

    private suspend fun attempt(release: GithubRelease, block: suspend () -> DesktopUpdateState): DesktopUpdateState = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        failures += 1
        val reason = (failure.message ?: failure::class.simpleName.orEmpty()).filterNot(Char::isISOControl).take(200)
        AppLog.record("update", "The desktop update failed: $reason")
        DesktopUpdateState.Failed(release, reason, failures)
    }

    @Volatile private var failures = 0

    /** What to say about [state], with its one way on. */
    fun note(state: DesktopUpdateState): PlatformNote {
        val version = state.release.version.filterNot { it.isISOControl() }.take(40)
        val file = state.release.file
        return when (state) {
            is DesktopUpdateState.Available ->
                if (file == null) {
                    PlatformNote(QueenNote("update-desktop-page-$version", QueenVoice.UpdateDesktopPage, args = listOf(version)), PlatformNoteAction.OpenGithubRelease) { openPage(state.release.pageUrl) }
                } else {
                    PlatformNote(QueenNote("update-desktop-$version", QueenVoice.UpdateDesktop, args = listOf(version, "${file.sizeBytes / 1_000_000L} MB")), PlatformNoteAction.DownloadUpdate, ::download)
                }
            is DesktopUpdateState.Downloading ->
                PlatformNote(QueenNote("update-desktop-downloading-$version-${state.percent}", QueenVoice.UpdateDesktopDownloading, args = listOf(version, state.percent.toString())))
            is DesktopUpdateState.Ready ->
                PlatformNote(QueenNote("update-desktop-ready-$version", QueenVoice.UpdateDesktopReady, args = listOf(version)), PlatformNoteAction.OpenInstaller, ::openInstaller)
            is DesktopUpdateState.Failed ->
                PlatformNote(QueenNote("update-desktop-failed-$version-${state.attempt}", QueenVoice.UpdateDesktopFailed, args = listOf(version, state.reason)), PlatformNoteAction.DownloadUpdate, ::download)
        }
    }

    companion object {
        const val INTERVAL_MILLIS: Long = 6L * 60L * 60L * 1000L
    }
}

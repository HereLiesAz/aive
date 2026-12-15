package com.hereliesaz.aive

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import com.hereliesaz.aznavrail.updates.AzUpdateChecker
import com.hereliesaz.aznavrail.updates.AzUpdateChannel
import com.hereliesaz.aznavrail.updates.AzUpdateResult
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Finds out whether a newer version exists and sends the user to this build's own channel (see
 * [updateChannel]): the Play build asks the Play API and opens the Play Store listing; the GitHub
 * build reads the GitHub release feed and opens the release page. The two channels ship different
 * packages, so an update is never offered from the other channel.
 */
internal class AndroidUpdateCoordinator(
    private val activity: ComponentActivity,
) {
    private val context = activity.applicationContext
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val playCheck: PlayUpdateCheck? = createPlayUpdateCheck(activity)

    var state: AndroidUpdateState by mutableStateOf(AndroidUpdateState.Idle)
        private set

    suspend fun checkForUpdates(force: Boolean = false) {
        val source = installSource(context)
        val channel = updateChannel(isPlayBuild = playCheck != null, source = source)
        if (channel == UpdateChannel.None) return
        // A debug build is installed over adb, so it has no channel to compare against.
        if (channel == UpdateChannel.Github && (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) return

        val now = System.currentTimeMillis()
        val lastCheck = preferences.getLong(KEY_LAST_CHECK, 0L)
        if (!force && now - lastCheck < CHECK_INTERVAL_MILLIS) return

        state = AndroidUpdateState.Checking
        val result: Result<AndroidUpdateState> = try {
            Result.success(
                when (channel) {
                    UpdateChannel.Play ->
                        if (playCheck!!.isUpdateAvailable()) AndroidUpdateState.PlayUpdateAvailable
                        else AndroidUpdateState.Idle
                    // The GitHub APK is signed with a different key than the Play build, so Android would refuse it over a
                    // Play-installed copy: say so plainly instead of sending the keeper to a failed install.
                    else -> if (!githubApkCanReplace(source)) {
                        AndroidUpdateState.GithubBlockedByPlay
                    } else {
                        suspendCancellableCoroutine<AndroidUpdateState> { continuation ->
                            AzUpdateChecker.query(context, "HereLiesAz/aive", includePrereleases = true) { result ->
                                if (!continuation.isActive) return@query
                                when (result) {
                                    is AzUpdateResult.Available -> continuation.resume(
                                        if (result.channel == AzUpdateChannel.GITHUB)
                                            githubOfferOrIdle(result.offer.version, result.url, installedVersionName())
                                        else AndroidUpdateState.Idle,
                                    )
                                    is AzUpdateResult.UpToDate -> continuation.resume(AndroidUpdateState.Idle)
                                    is AzUpdateResult.Skipped -> continuation.resume(AndroidUpdateState.Idle)
                                    is AzUpdateResult.Failed -> continuation.resumeWithException(IllegalStateException(result.reason))
                                }
                            }
                        }
                    }
                },
            )
        } catch (cancelled: CancellationException) {
            state = AndroidUpdateState.Idle
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
        // Only a completed check starts the quiet period: an offline launch or a rate-limited
        // answer must not hide updates for hours.
        if (result.isSuccess) preferences.edit().putLong(KEY_LAST_CHECK, now).apply()
        // Only a check the user asked for reports a failure; the launch check stays silent offline.
        state = result.getOrElse { failure ->
            if (force) AndroidUpdateState.Error(failure.message ?: "Update check failed") else AndroidUpdateState.Idle
        }
    }

    /** The installed build's own version name, or null when it cannot be read (then no offer is trusted). */
    private fun installedVersionName(): String? =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()

    fun openPlayStore() {
        val packageId = activity.packageName
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageId"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { activity.startActivity(market) }.getOrElse {
            activity.startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=$packageId"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun openGithubRelease() {
        val url = (state as? AndroidUpdateState.GithubUpdateAvailable)?.pageUrl
            ?: GithubReleaseFeed.RELEASES_PAGE_URL
        activity.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun dismiss() {
        state = AndroidUpdateState.Idle
    }

    private companion object {
        const val PREFERENCES_NAME = "aive.updater.v2"
        const val KEY_LAST_CHECK = "last-check"
        const val CHECK_INTERVAL_MILLIS = 6L * 60L * 60L * 1000L
    }
}

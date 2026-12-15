package com.hereliesaz.aive

import com.hereliesaz.geministrator.update.GithubReleaseFetch
import com.hereliesaz.geministrator.update.GithubReleases

/** The newest GitHub release that carries an Android APK, and the page the user opens to get it. */
internal data class GithubAndroidRelease(
    val version: String,
    val pageUrl: String,
)

internal object GithubReleaseFeed {
    const val RELEASES_PAGE_URL = GithubReleases.RELEASES_PAGE_URL
    private val apkName = Regex("^TheAive-(.+)-android\\.apk$")

    fun latestAndroidRelease(): GithubAndroidRelease? =
        GithubReleaseFetch.latest(apkName, "The-Aive-Android-Updater")?.let { GithubAndroidRelease(it.version, it.pageUrl) }

    /** Newest Android APK across all non-draft releases in [document] (see [GithubReleases.parseLatest]). */
    fun parseLatest(document: String): GithubAndroidRelease? =
        GithubReleases.parseLatest(document, apkName)?.let { GithubAndroidRelease(it.version, it.pageUrl) }
}

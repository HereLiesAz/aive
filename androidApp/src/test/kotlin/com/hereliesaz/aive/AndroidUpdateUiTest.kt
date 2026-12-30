package com.hereliesaz.aive

import com.hereliesaz.geministrator.update.isNewerVersion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidUpdateUiTest {
    @Test
    fun semanticVersionComparisonOnlyAcceptsNewerVersions() {
        assertTrue(isNewerVersion("0.9.6", "0.9.5"))
        assertTrue(isNewerVersion("0.10.0", "0.9.99"))
        assertTrue(isNewerVersion("1.0.0", "0.99.99"))
        assertFalse(isNewerVersion("0.9.5", "0.9.5"))
        assertFalse(isNewerVersion("0.9.4", "0.9.5"))
        assertFalse(isNewerVersion("v0.9.5", "0.9.5"))
    }

    @Test
    fun onlyAPlayInstallerCountsAsAPlayInstall() {
        assertEquals(InstallSource.Play, installSourceOf("com.android.vending"))
        assertEquals(InstallSource.Other, installSourceOf(null))
        assertEquals(InstallSource.Other, installSourceOf("com.android.packageinstaller"))
        assertEquals(InstallSource.Other, installSourceOf("com.amazon.venezia"))
    }

    @Test
    fun releaseFeedPicksTheNewestNonDraftReleaseWithAnAndroidApk() {
        val feed = """
            [
              {"draft": true, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/0.9.9.1",
               "assets": [{"name": "TheAive-0.9.9.1-android.apk"}]},
              {"draft": false, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/0.9.6.2180",
               "assets": [{"name": "TheAive-0.9.6.2180.deb"}, {"name": "TheAive-0.9.6.2180-android.apk"}]},
              {"draft": false, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/0.9.6.2171",
               "assets": [{"name": "TheAive-0.9.6.2171-android.apk"}]},
              {"draft": false, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/0.9.6.2190",
               "assets": [{"name": "TheAive-0.9.6.2190.msi"}]}
            ]
        """.trimIndent()
        val release = GithubReleaseFeed.parseLatest(feed)
        assertEquals("0.9.6.2180", release?.version)
        assertEquals("https://github.com/HereLiesAz/aive/releases/tag/0.9.6.2180", release?.pageUrl)
        assertNull(GithubReleaseFeed.parseLatest("[]"))
    }

    @Test
    fun theFirstFinalReleaseIsFoundAmongThePrereleases() {
        // 0.x releases are marked prerelease and 1.0 is not; either kind counts, and the higher version wins.
        val feed = """
            [
              {"draft": false, "prerelease": true, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/0.105",
               "assets": [{"name": "TheAive-0.105.60.4900-android.apk"}]},
              {"draft": false, "prerelease": false, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/1.0",
               "assets": [{"name": "TheAive-1.0.0.4901-android.apk"}]}
            ]
        """.trimIndent()
        assertEquals("1.0.0.4901", GithubReleaseFeed.parseLatest(feed)?.version)
        assertTrue(isNewerVersion("1.0.0.4901", "0.105.60.4900"))
    }

    @Test
    fun aReleasePageOutsideGithubFallsBackToTheReleasesList() {
        val feed = """
            [{"draft": false, "html_url": "https://evil.example/x", "assets": [{"name": "TheAive-1.0.0.0-android.apk"}]}]
        """.trimIndent()
        assertEquals(GithubReleaseFeed.RELEASES_PAGE_URL, GithubReleaseFeed.parseLatest(feed)?.pageUrl)
    }

    @Test
    fun theNewestApkInOneReleaseWinsNotTheFirstListed() {
        // The rolling release holds one APK per build, oldest first in the API's asset order.
        val assets = listOf("0.9.6.1725", "0.9.6.2200", "0.9.6.1999")
            .joinToString(",") { """{"name": "TheAive-$it-android.apk"}""" }
        val feed = """
            [{"draft": false, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/0.9.6", "assets": [$assets]}]
        """.trimIndent()
        assertEquals("0.9.6.2200", GithubReleaseFeed.parseLatest(feed)?.version)
    }

    @Test
    fun aFinalReleaseIsNewerThanItsPrereleaseNeverTheOtherWayRound() {
        assertTrue(isNewerVersion("1.0.0", "1.0.0-rc1"))
        assertFalse(isNewerVersion("1.0.0-rc1", "1.0.0"))
        assertFalse(isNewerVersion("1.0.0-rc2", "1.0.0-rc1"))
        assertTrue(isNewerVersion("1.0.1-rc1", "1.0.0"))
        assertTrue(isNewerVersion("0.9.6.10", "0.9.6.9"))
        assertFalse(isNewerVersion("0.9.6.2147483648", "0.9.6.2147483649"))
    }

    @Test
    fun eachBuildOnlyUpdatesFromItsOwnChannel() {
        assertEquals(UpdateChannel.Play, updateChannel(isPlayBuild = true, source = InstallSource.Play))
        // A Play build installed any other way has no update source; the GitHub APK is a different package.
        assertEquals(UpdateChannel.None, updateChannel(isPlayBuild = true, source = InstallSource.Other))
        assertEquals(UpdateChannel.Github, updateChannel(isPlayBuild = false, source = InstallSource.Other))
        assertEquals(UpdateChannel.Github, updateChannel(isPlayBuild = false, source = InstallSource.Play))
    }

    @Test
    fun aCopyPlayInstalledIsNeverOfferedTheGithubApk() {
        assertFalse(githubApkCanReplace(InstallSource.Play))
        assertTrue(githubApkCanReplace(InstallSource.Other))
    }

    @Test
    fun eachUpdateStateBecomesOneMessageWithItsOneAction() {
        val none = {}
        val github = androidUpdateNote(AndroidUpdateState.GithubUpdateAvailable("0.92.60", "https://example.test/r"), none, none)!!
        assertEquals(com.hereliesaz.geministrator.queen.QueenVoice.UpdateGithub, github.note.voice)
        assertEquals(listOf("0.92.60"), github.note.args)
        assertEquals(com.hereliesaz.geministrator.PlatformNoteAction.OpenGithubRelease, github.action)
        val play = androidUpdateNote(AndroidUpdateState.PlayUpdateAvailable, none, none)!!
        assertEquals(com.hereliesaz.geministrator.queen.QueenVoice.UpdatePlay, play.note.voice)
        assertEquals(com.hereliesaz.geministrator.PlatformNoteAction.OpenPlayStore, play.action)
        val blocked = androidUpdateNote(AndroidUpdateState.GithubBlockedByPlay, none, none)!!
        assertEquals(com.hereliesaz.geministrator.queen.QueenVoice.UpdateBlockedByPlay, blocked.note.voice)
        assertEquals(com.hereliesaz.geministrator.PlatformNoteAction.OpenPlayStore, blocked.action)
        val failed = androidUpdateNote(AndroidUpdateState.Error("x"), none, none)!!
        assertEquals(com.hereliesaz.geministrator.queen.QueenVoice.UpdateCheckFailed, failed.note.voice)
        assertNull(failed.action)
        assertNull(androidUpdateNote(AndroidUpdateState.Idle, none, none))
        assertNull(androidUpdateNote(AndroidUpdateState.Checking, none, none))
        // The same state gives the same id, so the message is said once; a newer version is a new message.
        assertEquals(github.note.id, androidUpdateNote(AndroidUpdateState.GithubUpdateAvailable("0.92.60", "u"), none, none)!!.note.id)
        assertFalse(github.note.id == androidUpdateNote(AndroidUpdateState.GithubUpdateAvailable("0.92.61", "u"), none, none)!!.note.id)
    }

    @Test
    fun anOfferThatIsNotStrictlyNewerIsNoOffer() {
        fun offered(candidate: String, installed: String?) = githubOfferOrIdle(candidate, "u", installed) is AndroidUpdateState.GithubUpdateAvailable
        assertFalse(offered("0.92.200.3558", "0.92.286.100")) // older: the downgrade seen on the phone
        assertFalse(offered("0.92.286.100", "0.92.286.100")) // equal
        assertFalse(offered("v0.92.286.100", "0.92.286.100")) // equal with a v prefix
        assertTrue(offered("0.92.287.1", "0.92.286.100")) // newer
        assertTrue(offered("v0.92.287.1", "0.92.286.100"))
        assertTrue(offered("0.93.0.1", "0.92.311.5")) // a later minor line beats a higher third part
        assertFalse(offered("0.92.311.5", "0.93.0.1"))
        assertTrue(offered("0.92.286.101", "0.92.286.100")) // build-only difference, newer
        assertFalse(offered("0.92.286.99", "0.92.286.100")) // build-only difference, older
        assertFalse(offered("0.92.287.1", null)) // installed version unknown
    }
}

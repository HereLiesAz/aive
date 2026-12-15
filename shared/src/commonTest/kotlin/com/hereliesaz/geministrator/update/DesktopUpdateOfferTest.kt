package com.hereliesaz.geministrator.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopUpdateOfferTest {
    private fun release(version: String) = GithubRelease(version, "https://github.com/HereLiesAz/aive/releases/tag/$version")

    @Test
    fun thePackagedVersionIsReadBackAsReleaseLineAndBuild() {
        assertEquals("0.92.0.3558", DesktopUpdateOffer.installedVersion("1.92.3558"))
        assertEquals("1.5.0.12", DesktopUpdateOffer.installedVersion("1.105.12"))
        assertNull(DesktopUpdateOffer.installedVersion(null))
        assertNull(DesktopUpdateOffer.installedVersion("dev"))
        assertNull(DesktopUpdateOffer.installedVersion("2.92.1"))
        assertNull(DesktopUpdateOffer.installedVersion("1.92"))
    }

    @Test
    fun onlyAStrictlyNewerBuildIsOffered() {
        val installed = "1.92.3558"
        assertEquals(release("0.92.300.3600"), DesktopUpdateOffer.offer(release("0.92.300.3600"), installed)) // newer build, other patch
        assertNull(DesktopUpdateOffer.offer(release("0.92.286.3558"), installed)) // same build
        assertNull(DesktopUpdateOffer.offer(release("0.92.200.3500"), installed)) // older: no downgrade
        assertEquals(release("0.93.0.1"), DesktopUpdateOffer.offer(release("0.93.0.1"), installed)) // a later line beats a higher build
        assertNull(DesktopUpdateOffer.offer(release("v0.92.300.3558"), installed))
        assertNull(DesktopUpdateOffer.offer(null, installed))
        assertNull(DesktopUpdateOffer.offer(release("0.92.300.9999"), null)) // development run: never asks
        assertNull(DesktopUpdateOffer.offer(release("not-a-version"), installed))
    }

    @Test
    fun theInstallerAssetsOfAReleaseAreFoundAndTheNewestWins() {
        val feed = """
            [{"draft": false, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/a",
              "assets": [{"name": "TheAive-0.92.5.100.msi"}, {"name": "TheAive-0.92.5.100-android.apk"}, {"name": "TheAive-0.92.6.120.deb"}]},
             {"draft": true, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/b", "assets": [{"name": "TheAive-9.9.9.9.dmg"}]}]
        """.trimIndent()
        val latest = GithubReleases.parseLatest(feed, DesktopUpdateOffer.installerName)
        assertEquals("0.92.6.120", latest?.version)
        assertEquals("https://github.com/HereLiesAz/aive/releases/tag/a", latest?.pageUrl)
    }
}

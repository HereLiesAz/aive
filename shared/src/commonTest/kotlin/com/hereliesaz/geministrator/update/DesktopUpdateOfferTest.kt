package com.hereliesaz.geministrator.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopUpdateOfferTest {
    private fun release(version: String) = GithubRelease(version, "https://github.com/HereLiesAz/aive/releases/tag/$version")

    @Test
    fun thePackagedVersionIsReadBackAsReleaseLineAndBuild() {
        assertEquals("0.92.0.3558", DesktopUpdateOffer.installedVersion("1.92.3558"))
        assertEquals("0.105.0.12", DesktopUpdateOffer.installedVersion("1.105.12"))
        assertEquals("0.199.0.12", DesktopUpdateOffer.installedVersion("1.199.12"))
        assertEquals("1.0.0.12", DesktopUpdateOffer.installedVersion("1.200.12"))
        assertEquals("1.55.0.12", DesktopUpdateOffer.installedVersion("1.255.12"))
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
        assertEquals(release("0.105.2.4100"), DesktopUpdateOffer.offer(release("0.105.2.4100"), "1.105.4000")) // a release line past 0.99
        assertEquals(release("1.0.0.5000"), DesktopUpdateOffer.offer(release("1.0.0.5000"), "1.105.4000"))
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

    @Test
    fun aReleaseFileIsKeptOnlyWhenItCanBeChecked() {
        val sha = "a".repeat(64)
        fun feed(name: String, url: String, digest: String?, size: Long) =
            """[{"draft": false, "html_url": "https://github.com/HereLiesAz/aive/releases/tag/a", "assets": [{"name": "$name", "size": $size,
                "browser_download_url": "$url", "digest": ${digest?.let { "\"$it\"" } ?: "null"}}]}]"""
        val name = "TheAive-0.92.5.100.deb"
        val url = "https://github.com/HereLiesAz/aive/releases/download/0.92/$name"
        fun file(document: String) = GithubReleases.parseLatest(document, DesktopUpdateOffer.installerName("deb"))?.also { assertEquals("0.92.5.100", it.version) }?.file
        assertEquals(GithubReleaseFile(name, url, sha, 42L), file(feed(name, url, "sha256:$sha", 42L)))
        assertNull(file(feed(name, url, null, 42L)))
        assertNull(file(feed(name, url, sha, 42L)))
        assertNull(file(feed(name, url, "sha256:$sha", 0L)))
        assertNull(file(feed(name, "https://example.com/$name", "sha256:$sha", 42L)))
    }

    @Test
    fun eachSystemIsOfferedItsOwnInstaller() {
        assertEquals("msi", DesktopUpdateOffer.installerExtension("Windows 11", debian = false))
        assertEquals("dmg", DesktopUpdateOffer.installerExtension("Mac OS X", debian = false))
        assertEquals("deb", DesktopUpdateOffer.installerExtension("Linux", debian = true))
        assertNull(DesktopUpdateOffer.installerExtension("Linux", debian = false))
        assertNull(DesktopUpdateOffer.installerName("deb").matchEntire("TheAive-0.92.5.100.msi"))
    }
}

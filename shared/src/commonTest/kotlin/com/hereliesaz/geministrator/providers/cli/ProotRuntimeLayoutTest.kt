package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProotRuntimeLayoutTest {
    @Test
    fun theGuestSeesTheSamePlacesTermuxChrootGivesIncludingBinSh() {
        val binds = ProotRuntimeLayout.chrootBinds("/data/user/0/app/files/root/data/data/com.termux/files/usr").toMap()
        assertEquals("/bin", binds.getValue("/data/user/0/app/files/root/data/data/com.termux/files/usr/bin"))
        assertEquals("/usr", binds.getValue("/data/user/0/app/files/root/data/data/com.termux/files/usr"))
        assertTrue(binds.values.containsAll(listOf("/bin", "/etc", "/lib", "/tmp", "/var", "/share", "/usr")))
    }

    @Test
    fun failedPreconditionsNameWhatIsMissing() {
        val ok = ProotRuntimeLayout.Facts("arm64-v8a", true, true, true, true, true, true)
        assertTrue(ProotRuntimeLayout.failedPreconditions(ok, "arm64-v8a").isEmpty())
        val bad = ok.copy(abi = "armeabi-v7a", loaderPresent = false, shPresent = false)
        val failed = ProotRuntimeLayout.failedPreconditions(bad, "arm64-v8a")
        assertEquals(3, failed.size)
        assertTrue(failed.any { "libproot-loader.so" in it } && failed.any { "sh is missing" in it } && failed.any { "armeabi-v7a" in it })
    }

    @Test
    fun aNoResultMessageIsOneHeadlineThenDetailsAndTheRowCanSplitIt() {
        val message = ProotRuntimeLayout.noResultMessage("Installing the base packages", emptyList(), "(exit 1; it printed: " + "x".repeat(600) + ")")
        val reason = ProotRuntimeLayout.split(message)
        assertTrue(reason.headline.startsWith("Installing the base packages failed") && '\n' !in reason.headline)
        assertTrue(reason.details!!.startsWith("Every file check passed."))
        assertTrue(reason.details!!.length <= ProotRuntimeLayout.MAX_DETAILS)
        assertNull(ProotRuntimeLayout.split("Short reason").details)
        val withFailed = ProotRuntimeLayout.noResultMessage("Setup", listOf("sh is missing from the unpacked runtime"), "(exit 1)")
        assertTrue(ProotRuntimeLayout.split(withFailed).headline.contains("Sh is missing"))
    }
}

package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the Google Play build leaves out and adds (docs/RELEASE-CHECKLIST.md): downloaded executable code is out, a way to report AI output is in. */
class PlayDistributionTest {
    @Test
    fun thePlayBuildDoesNotHaveTheDownloadedLinuxRuntime() {
        assertFalse(CLI_RUNTIME_AVAILABLE)
        assertFalse(DISTRIBUTED_COMPUTE_AVAILABLE)
        assertFalse(REMOTE_ACCESS_AVAILABLE)
    }

    @Test
    fun thePlayBuildOffersTheReportLink() {
        assertTrue(AiOutputReporting.isSupported)
        assertTrue("@" in AiOutputReporting.SUPPORT_EMAIL, "a report needs someone to go to")
    }
}

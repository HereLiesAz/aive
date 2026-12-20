package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The GitHub release build keeps the Linux runtime for CLI agents and local models, and has no Report link (only Google Play asks for one). */
class GithubDistributionTest {
    @Test
    fun theGithubBuildKeepsTheLinuxRuntime() {
        assertTrue(CLI_RUNTIME_AVAILABLE)
        assertFalse(AiOutputReporting.isSupported)
    }
}

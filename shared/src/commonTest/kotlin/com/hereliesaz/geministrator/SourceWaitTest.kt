package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.workflow.ProviderFailover
import kotlin.test.Test
import kotlin.test.assertEquals

class SourceWaitTest {
    @Test
    fun aWaitIsSaidInTheLargestWholeUnit() {
        assertEquals(WaitUnit.Seconds to 30L, humanWait(30_000L))
        assertEquals(WaitUnit.Minutes to 5L, humanWait(300_000L))
        assertEquals(WaitUnit.Hours to 1L, humanWait(3_600_000L))
        // OVHcloud's anonymous allowance: Retry-After 1429002 seconds.
        assertEquals(WaitUnit.Days to 17L, humanWait(1_429_002_000L))
        assertEquals(WaitUnit.Seconds to 1L, humanWait(0L))
    }

    @Test
    fun theHeaderIsReadUncappedFromTheFailureText() {
        val raw = "Unable to generate compatible chat response: HTTP 429: {\"message\":\"API rate limit exceeded\"} (retry-after 1429002s)"
        assertEquals(1_429_002_000L, ProviderFailover.retryAfterMillisIn(raw))
    }
}

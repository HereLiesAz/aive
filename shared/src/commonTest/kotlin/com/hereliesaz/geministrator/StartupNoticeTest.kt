package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StartupNoticeTest {
    @Test fun whileTheStoreOpensTheWorldSaysSo() {
        assertEquals(StartupNotice.Opening, startupNoticeOf(ApplicationRuntimeState.Loading))
    }

    @Test fun aFailedStoreIsShownWithItsReason() {
        assertEquals(
            StartupNotice.Failed("disk is full", canReset = false),
            startupNoticeOf(ApplicationRuntimeState.ResumeFailed("disk is full")),
        )
    }

    @Test fun onlyDamagedDataOffersToStartFresh() {
        val damaged = startupNoticeOf(ApplicationRuntimeState.ResumeFailed("bad row", isCorrupted = true)) as StartupNotice.Failed
        assertTrue(damaged.canReset)
        val other = startupNoticeOf(ApplicationRuntimeState.ResumeFailed("offline", isCorrupted = false)) as StartupNotice.Failed
        assertEquals(false, other.canReset)
    }

    @Test fun anOpenedStoreHasNothingToSay() {
        assertNull(startupNoticeOf(ApplicationRuntimeState.NoProject()))
        assertNull(startupNoticeOf(ApplicationRuntimeState.Disconnected("source is down")))
    }

    @Test fun theReasonIsOneShortLine() {
        assertEquals("first", startupReason("\n  first  \nsecond"))
        assertEquals("", startupReason("   \n  "))
        assertEquals("a".repeat(STARTUP_REASON_MAX), startupReason("a".repeat(STARTUP_REASON_MAX)))
        // 161 characters: the first 159, then the ellipsis, 160 in all.
        assertEquals("a".repeat(159) + "…", startupReason("a".repeat(161)))
    }
}

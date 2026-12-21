package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HudLayoutRulesTest {
    // The top band (wordmark, breadcrumbs, mailbox) is reserved: every placement takes its top from one function and none starts above it.
    @Test
    fun everyPlacementStandsBelowTheHudBand() {
        assertEquals(HUD_TOP_RESERVE, hudBandBottom(wide = false))
        assertEquals(DESKTOP_COLUMN_TOP, hudBandBottom(wide = true))
        assertEquals(hudBandBottom(false) + 8.dp, TIMELINE_TOP_IMMERSIVE)
        assertTrue(timelineBounds(TimelineLayout.Desktop, true, 0.dp).top >= hudBandBottom(true))
        // A sheet capped by sheetMaxHeight leaves the band's room whatever its content asks.
        assertTrue(700.dp - sheetMaxHeight(700.dp) >= hudBandBottom(false))
    }
}

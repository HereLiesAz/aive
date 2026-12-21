package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HudLayoutRulesTest {
    @Test
    fun onAPhoneTheMemorySearchStartsBelowTheWholeHeader() {
        assertEquals(HUD_TOP_RESERVE, memorySearchTop(desktop = false))
        assertTrue(memorySearchTop(false) >= 104.dp)
        assertEquals(92.dp, memorySearchTop(desktop = true))
    }

    // The top band (wordmark, breadcrumbs, mailbox) is reserved: every placement takes its top from one function and none starts above it.
    @Test
    fun everyPlacementStandsBelowTheHudBand() {
        assertEquals(HUD_TOP_RESERVE, hudBandBottom(wide = false))
        assertEquals(DESKTOP_COLUMN_TOP, hudBandBottom(wide = true))
        assertEquals(hudBandBottom(false), clampBelowHudBand(60.dp, wide = false))
        assertEquals(200.dp, clampBelowHudBand(200.dp, wide = false))
        assertTrue(memorySearchTop(false) >= hudBandBottom(false))
        assertTrue(memorySearchTop(true) >= hudBandBottom(true))
        assertTrue(TIMELINE_TOP_IMMERSIVE >= hudBandBottom(false))
        assertTrue(timelineBounds(TimelineLayout.Desktop, true, 0.dp).top >= hudBandBottom(true))
        // A sheet capped by sheetMaxHeight leaves the band's room whatever its content asks.
        assertTrue(700.dp - sheetMaxHeight(700.dp) >= hudBandBottom(false))
    }

    @Test
    fun theChatScrimKeepsTextAtLeastAaOverTheBrightestScene() {
        val white = relativeLuminance(1.0, 1.0, 1.0)
        val dark = relativeLuminance(4 / 255.0, 20 / 255.0, 22 / 255.0)
        for (alpha in listOf(CHAT_SCRIM_TOP_ALPHA, CHAT_SCRIM_BOTTOM_ALPHA)) {
            // The brightest possible scene is white; a yellow burst is darker, so it is covered too.
            assertTrue(scrimContrast(white, white, dark, alpha / 255.0) >= 4.5, "alpha $alpha")
        }
        // The old scrim was clear at the top, which is what made the text unreadable.
        assertTrue(scrimContrast(white, white, dark, 0.0) < 4.5)
    }
}

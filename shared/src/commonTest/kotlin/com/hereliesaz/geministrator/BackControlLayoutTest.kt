package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The one back control's layout (docs/UI-Conventions.md, "One back control"): its slot is reserved, the title starts after it, it stands below the HUD's band. */
class BackControlLayoutTest {
    @Test
    fun theTitleStartsAfterTheBackSlot() {
        assertTrue(dialogTitleStart(hasBack = true) >= backSlotEnd())
        assertTrue(backSlotEnd() >= backSlotStart() + 48.dp)
        assertEquals(DIALOG_PAD, dialogTitleStart(hasBack = false))
    }

    @Test
    fun theBackControlIsAtLeast48dpAndStaysInsideTheFrame() {
        assertTrue(BACK_SLOT >= 48.dp)
        assertEquals(DIALOG_PAD, backSlotStart())
    }

    @Test
    fun theBackControlStandsBelowTheHudBand() {
        for (wide in listOf(false, true)) {
            // A frame's top is taken from the band's bottom, never above it.
            assertTrue(backControlTop(hudBandBottom(wide)) >= hudBandBottom(wide), "wide=$wide")
        }
    }
}

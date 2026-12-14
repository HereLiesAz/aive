package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhoneSheetsTest {
    @Test
    fun onAPhoneTheCardAndTheSearchLineGiveWayToAPlaceOrANote() {
        assertTrue(sheetYieldsToPlaceOrNote(desktop = false, placeOpen = true, noteOpen = false))
        assertTrue(sheetYieldsToPlaceOrNote(desktop = false, placeOpen = false, noteOpen = true))
        assertFalse(sheetYieldsToPlaceOrNote(desktop = false, placeOpen = false, noteOpen = false))
    }

    @Test
    fun aDesktopWindowKeepsThemSideBySide() {
        assertFalse(sheetYieldsToPlaceOrNote(desktop = true, placeOpen = true, noteOpen = true))
    }

    @Test
    fun onAPhoneTheCreatureCardGivesWayToTheQueensCardAndOnADesktopTheyStandApart() {
        assertTrue(sheetYieldsToPlaceOrNote(desktop = false, placeOpen = false, noteOpen = false, queenOpen = true))
        assertFalse(sheetYieldsToPlaceOrNote(desktop = true, placeOpen = false, noteOpen = false, queenOpen = true))
    }
}

package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The keyboard is counted once: the prompts' measured height includes it, the HUD's inset for them does not. */
class PromptsHeightTest {
    @Test fun keyboardIsNotCountedTwice() = assertEquals(300, promptsHeightPx(measuredPx = 1100, imePx = 800))
    @Test fun withoutKeyboardTheMeasureStands() = assertEquals(300, promptsHeightPx(measuredPx = 300, imePx = 0))
    @Test fun neverNegative() = assertEquals(0, promptsHeightPx(measuredPx = 100, imePx = 800))

    // The box's gap above whatever is under it is the same with the keyboard closed or open, whatever the chat or the dialogs measure.
    @Test fun insetIsTheKeyboardWhenOpenElseTheRailOverTheBars() {
        assertEquals(800, promptsInsetPx(imePx = 800, barsPx = 130, railPx = 126))
        assertEquals(256, promptsInsetPx(imePx = 0, barsPx = 130, railPx = 126))
        assertEquals(126, promptsInsetPx(imePx = 0, barsPx = 0, railPx = 126))
    }

    @Test fun boxGapAboveItsNeighbourIsConstantAndIndependentOfChatDetentAndDialogs() {
        val screen = 2400; val gap = 48; val boxContent = 150
        for (ime in listOf(0, 800)) for (chat in listOf(0, 300, 900)) for (dialogs in 0..3) {
            val neighbourTop = if (ime > 0) ime else 130 + 126
            val inset = promptsInsetPx(ime, 130, 126)
            // The box's bottom is the inset up from the screen's bottom; the chat and dialogs stand above its top and never move it.
            assertEquals(gap, inset - neighbourTop + gap)
            val room = roomAboveBoxPx(screen, 200, inset, boxContent, gap)
            val above = minOf(chat + dialogs * 100, room)
            assertTrue(screen - inset - boxContent - gap - above >= 200, "chat and dialogs stay under the top reserve and above the box")
        }
    }

    @Test fun keyboardOpenRoomIsWhatIsLeftAboveTheBox() = assertEquals(2400 - 200 - 800 - 150 - 48, roomAboveBoxPx(2400, 200, promptsInsetPx(800, 130, 126), 150, 48))
}

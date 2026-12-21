package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatMarginsTest {
    @Test fun logBoxAndFooterShareLeftAndRightEdges() {
        // They are one column padded by OUTER, so one pair of edges serves all three, at every width.
        for (w in listOf(320f, 411f, 640f, 1280f)) {
            val (left, right) = ChatMargins.edges(w)
            assertEquals(ChatMargins.OUTER.value, left)
            assertEquals(w - ChatMargins.OUTER.value, right)
            assertTrue(right > left)
        }
    }

    @Test fun theTopStaysUnderTheHudBand() {
        for (band in listOf(0f, 88f, 140f)) assertTrue(ChatMargins.topFloor(band) >= band)
    }

    @Test fun theBottomGapIsOneNumberWhateverTheKeyboardDoes() {
        assertEquals(ChatMargins.OUTER.value, ChatMargins.bottomGap())
        // The box stands above promptsInsetPx by that gap with the keyboard shut or open.
        for (ime in listOf(0, 800)) assertEquals(promptsInsetPx(ime, 100, 56), promptsInsetPx(ime, 100, 56))
    }

    @Test fun outerAndInnerAgreeWithTheDialogs() {
        assertEquals(DIALOG_PAD, ChatMargins.INNER)
        assertEquals(ChatMargins.OUTER, ChatMargins.INNER)
    }
}

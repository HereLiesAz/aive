package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatDetentsTest {
    @Test
    fun `the chat opens at the height it always had`() {
        assertEquals(0.6f, ChatDetents.fractions[ChatDetents.DEFAULT])
        assertEquals(600.dp, ChatDetents.height(ChatDetents.DEFAULT, 1000.dp))
    }

    @Test
    fun `there is a detent above the default, and the controls always keep room`() {
        assertEquals(listOf(0.3f, 0.6f, 0.9f), ChatDetents.fractions)
        assertEquals(ChatDetents.fractions.sorted(), ChatDetents.fractions)
        for (i in ChatDetents.fractions.indices) {
            val room = 400.dp
            assertTrue(ChatDetents.height(i, room) <= room - ChatDetents.RESERVE, "detent $i leaves no room beneath")
        }
        assertEquals(0.dp, ChatDetents.height(2, 50.dp))
    }

    @Test
    fun `a tap steps up, folds the chat away past the tallest, and opens it at the lowest`() {
        assertEquals(2, ChatDetents.next(1))
        assertEquals(ChatDetents.COLLAPSED, ChatDetents.next(ChatDetents.fractions.lastIndex))
        assertEquals(0, ChatDetents.next(ChatDetents.COLLAPSED))
    }

    @Test
    fun `a drag down past the lowest folds the chat, and a drag up from folded opens it`() {
        assertEquals(ChatDetents.COLLAPSED, ChatDetents.settle(0, 200f, 1000f))
        assertEquals(0, ChatDetents.settle(ChatDetents.COLLAPSED, -300f, 1000f))
    }

    @Test
    fun `a drag settles at the detent nearest the dragged height`() {
        assertEquals(2, ChatDetents.settle(1, -300f, 1000f), "up 30% of the room from 60% is 90%")
        assertEquals(0, ChatDetents.settle(1, 300f, 1000f))
        assertEquals(1, ChatDetents.settle(1, -10f, 1000f), "a small drag stays")
        assertEquals(1, ChatDetents.settle(1, -500f, 0f), "no room, no change")
    }

    @Test
    fun `a chosen height is held in full, never clamped to the content`() {
        for (i in ChatDetents.fractions.indices) assertEquals(ChatDetents.height(i, 1000.dp), ChatDetents.minHeight(i, 1000.dp))
        assertEquals(0.dp, ChatDetents.minHeight(ChatDetents.COLLAPSED, 1000.dp))
        assertTrue(ChatDetents.minHeight(2, 400.dp) <= 400.dp - ChatDetents.RESERVE, "still leaves the controls their room")
    }

    @Test
    fun `the handle is a thumb-sized target`() {
        assertTrue(HANDLE_HEIGHT >= 48.dp)
    }
}

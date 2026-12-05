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
    fun `a tap steps up and wraps to the lowest`() {
        assertEquals(2, ChatDetents.next(1))
        assertEquals(0, ChatDetents.next(ChatDetents.fractions.lastIndex))
    }

    @Test
    fun `a drag settles at the detent nearest the dragged height`() {
        assertEquals(2, ChatDetents.settle(1, -300f, 1000f), "up 30% of the room from 60% is 90%")
        assertEquals(0, ChatDetents.settle(1, 300f, 1000f))
        assertEquals(1, ChatDetents.settle(1, -10f, 1000f), "a small drag stays")
        assertEquals(1, ChatDetents.settle(1, -500f, 0f), "no room, no change")
    }
}

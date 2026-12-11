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

    @Test
    fun theChatNeverTakesTheRoomOfTheWindowsOverIt() {
        val room = 600.dp
        val alone = ChatDetents.height(2, room)
        // A window opening over the chat resizes it: the two share what is above the controls, and the chat gives up height.
        val shared = ChatDetents.height(2, room, windowsWant = 300.dp, windowsFloor = HUD_SHEET_FLOOR)
        assertTrue(shared < alone, "the chat did not give way")
        // What the chat leaves is the windows': at least their floor, and no more than they asked for. Nothing is drawn through anything.
        val windowsGet = room - ChatDetents.RESERVE - ChatDetents.WINDOW_GAP - shared
        assertTrue(windowsGet >= HUD_SHEET_FLOOR && windowsGet <= 300.dp + .01.dp, "the windows got $windowsGet")
        // Closing it returns the height.
        assertEquals(alone, ChatDetents.height(2, room, windowsWant = 0.dp, windowsFloor = 0.dp))
    }

    @Test
    fun theChatIsNeverSqueezedBelowItsFloorAndTheWindowsAreNeverGivenLessThanTheirs() {
        for (i in ChatDetents.fractions.indices) {
            val h = ChatDetents.height(i, 500.dp, windowsWant = 900.dp, windowsFloor = 330.dp)
            assertTrue(h >= ChatDetents.YIELD_FLOOR, "detent $i squeezed to $h")
        }
        // The windows' share is never taken below their floor while the chat has height above its own.
        val h = ChatDetents.height(2, 900.dp, windowsWant = 900.dp, windowsFloor = 330.dp)
        assertTrue(900.dp - ChatDetents.RESERVE - ChatDetents.WINDOW_GAP - h >= 330.dp)
    }

    @Test
    fun aHeldHeightYieldsToo() {
        val held = ChatDetents.minHeight(2, 600.dp, windowsWant = 300.dp, windowsFloor = HUD_SHEET_FLOOR)
        assertEquals(ChatDetents.height(2, 600.dp, 300.dp, HUD_SHEET_FLOOR), held)
        assertEquals(0.dp, ChatDetents.minHeight(ChatDetents.COLLAPSED, 600.dp, 300.dp, HUD_SHEET_FLOOR))
    }

    @Test
    fun theChatLeavesTheHudItsTopAndItsOwnChrome() {
        // The tallest chat in a 800dp screen less the rail (728) is the room under the HUD's top, less the chrome, less the controls' reserve:
        // it never stands in the wordmark and never squeezes the field under it to a sliver.
        val room = 728.dp - HUD_TOP_RESERVE - ChatDetents.CHROME
        val tallest = ChatDetents.height(ChatDetents.fractions.lastIndex, room)
        assertTrue(tallest + ChatDetents.CHROME + ChatDetents.RESERVE + HUD_TOP_RESERVE <= 728.dp)
        assertTrue(tallest < 728.dp * .6f, "the chat takes over the screen")
    }

    @Test
    fun theChatOpensSmallOnADesktopWindowAndAtTheUsualHeightElsewhere() {
        assertEquals(300.dp, ChatDetents.height(ChatDetents.opensAt(desktop = true), 1000.dp))
        assertEquals(600.dp, ChatDetents.height(ChatDetents.opensAt(desktop = false), 1000.dp))
    }
}

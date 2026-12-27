package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatDetentsTest {
    @Test
    fun `a drag is read in the screen frame so the handle riding the growing chat does not cancel it`() {
        // The finger rises 10px while the handle (the chat's top edge) rises 10px with it: the local reading stays put, the screen's moves 10px up.
        assertEquals(-10f, ChatDetents.fingerDy(previousLocalY = 20f, previousOriginY = 500f, localY = 20f, originY = 490f))
        // A finger that rises 10px while the handle stays put reads the same.
        assertEquals(-10f, ChatDetents.fingerDy(previousLocalY = 20f, previousOriginY = 500f, localY = 10f, originY = 500f))
    }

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
        // A dragging finger and the detents share one limit.
        assertEquals(400.dp - ChatDetents.RESERVE, ChatDetents.ceiling(400.dp))
        assertEquals(0.dp, ChatDetents.ceiling(50.dp))
    }

    @Test
    fun `a tap steps up, folds the chat away past the tallest, and opens it at the lowest`() {
        assertEquals(2, ChatDetents.next(1))
        assertEquals(ChatDetents.COLLAPSED, ChatDetents.next(ChatDetents.fractions.lastIndex))
        assertEquals(0, ChatDetents.next(ChatDetents.COLLAPSED))
    }

    @Test
    fun `a sweep to the right shortens the chat and folds it past the lowest, and a sweep to the left opens it again`() {
        assertEquals(ChatDetents.COLLAPSED, ChatDetents.swiped(0, SwipeSide.Right))
        assertEquals(0, ChatDetents.swiped(ChatDetents.COLLAPSED, SwipeSide.Left))
        assertEquals(ChatDetents.COLLAPSED, ChatDetents.swiped(ChatDetents.COLLAPSED, SwipeSide.Right))
    }

    @Test
    fun `a sweep to the left steps one detent taller and stops at the tallest, and no sweep changes nothing`() {
        assertEquals(2, ChatDetents.swiped(1, SwipeSide.Left))
        assertEquals(ChatDetents.fractions.lastIndex, ChatDetents.swiped(ChatDetents.fractions.lastIndex, SwipeSide.Left))
        assertEquals(0, ChatDetents.swiped(1, SwipeSide.Right))
        assertEquals(1, ChatDetents.swiped(1, SwipeSide.None))
    }

    @Test
    fun `a chosen height is held in full, never clamped to the content`() {
        for (i in ChatDetents.fractions.indices) assertEquals(ChatDetents.height(i, 1000.dp), ChatDetents.minHeight(i, 1000.dp))
        assertEquals(0.dp, ChatDetents.minHeight(ChatDetents.COLLAPSED, 1000.dp))
        assertTrue(ChatDetents.minHeight(2, 400.dp) <= 400.dp - ChatDetents.RESERVE, "still leaves the controls their room")
    }

    @Test
    fun `a drag released at rest settles at the nearest detent, folded included`() {
        val heights = listOf(300.dp, 600.dp, 900.dp)
        assertEquals(0, ChatDetents.settle(320.dp, 0f, heights))
        assertEquals(1, ChatDetents.settle(560.dp, 0f, heights))
        assertEquals(2, ChatDetents.settle(850.dp, 0f, heights))
        assertEquals(ChatDetents.HIDDEN, ChatDetents.settle(40.dp, 0f, heights))
    }

    @Test
    fun `a fling carries the settle past the nearest detent in its direction`() {
        val heights = listOf(300.dp, 600.dp, 900.dp)
        // 440 is nearer 300 at rest; flung upward (negative y velocity) it reaches 600.
        assertEquals(0, ChatDetents.settle(440.dp, 0f, heights))
        assertEquals(1, ChatDetents.settle(440.dp, -1500f, heights))
        // Flung downward from 600 it folds toward the lowest, and hard enough it folds away.
        assertEquals(0, ChatDetents.settle(600.dp, 1500f, heights))
        assertEquals(ChatDetents.HIDDEN, ChatDetents.settle(300.dp, 3000f, heights))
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
        assertTrue(windowsGet >= 300.dp, "the windows got $windowsGet")
        // It steps to a detent, not to whatever is left over.
        assertEquals(ChatDetents.height(0, room), shared)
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
    fun theChatStepsDownOnlyAsFarAsTheWindowsNeed() {
        val room = 1000.dp
        assertEquals(ChatDetents.height(1, room), ChatDetents.height(2, room, windowsWant = 200.dp))
        assertEquals(ChatDetents.height(0, room), ChatDetents.height(2, room, windowsWant = 500.dp))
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

    @Test fun aClosedChatHasNoHeightAndOpensAtTheDefaultNeverFolded() {
        assertEquals(0.dp, ChatDetents.minHeight(ChatDetents.HIDDEN, 1000.dp))
        assertEquals(0, ChatDetents.next(ChatDetents.HIDDEN))
        assertEquals(0, ChatDetents.taller(ChatDetents.HIDDEN))
        assertEquals(ChatDetents.HIDDEN, ChatDetents.shorter(ChatDetents.HIDDEN))
        assertEquals(ChatDetents.DEFAULT, ChatDetents.afterAsk(ChatDetents.HIDDEN))
        assertEquals(ChatDetents.DEFAULT, ChatDetents.afterAsk(ChatDetents.COLLAPSED))
        assertEquals(2, ChatDetents.afterAsk(2))
    }
}

package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopColumnsTest {
    @Test
    fun aWideWindowGivesTheSideColumnsAndTheChatTheirFullWidth() {
        for (w in listOf(1920.dp, 2560.dp, 1600.dp)) {
            val widths = desktopColumnWidths(w)
            assertEquals(DESKTOP_SIDE_WIDTH, widths.side, "$w")
            assertEquals(DESKTOP_CHAT_MAX, widths.chat, "$w")
        }
    }

    @Test
    fun theChatNarrowsBeforeTheSideColumnsDo() {
        // 1500: 2 * (24 + 16) + 880 = 960 beside the chat, so 540 are left for it.
        val mid = desktopColumnWidths(1500.dp)
        assertEquals(DESKTOP_SIDE_WIDTH, mid.side)
        assertEquals(540.dp, mid.chat)
        // 1440 leaves exactly the chat's least.
        val least = desktopColumnWidths(1440.dp)
        assertEquals(DESKTOP_SIDE_WIDTH, least.side)
        assertEquals(DESKTOP_CHAT_MIN, least.chat)
    }

    @Test
    fun belowThatTheSideColumnsShrinkAndTheChatKeepsItsLeast() {
        val narrow = desktopColumnWidths(1300.dp)
        assertEquals(DESKTOP_CHAT_MIN, narrow.chat)
        assertEquals(370.dp, narrow.side)
        val tight = desktopColumnWidths(1200.dp)
        assertEquals(DESKTOP_SIDE_MIN, tight.side)
        assertEquals(DESKTOP_CHAT_MIN, tight.chat)
        // Narrower than any fit, the least widths hold.
        val tiny = desktopColumnWidths(900.dp)
        assertEquals(DESKTOP_SIDE_MIN, tiny.side)
        assertEquals(DESKTOP_CHAT_MIN, tiny.chat)
    }

    @Test
    fun theColumnsNeverMeetTheCentredChatWhereTheWindowHasRoomForAll() {
        for (w in (1200..2600 step 50).map { it.dp }) {
            val widths = desktopColumnWidths(w)
            val chatLeft = (w - widths.chat) / 2
            assertTrue(DESKTOP_EDGE + widths.side + DESKTOP_GAP <= chatLeft + 0.01.dp, "$w: ${widths.side} / ${widths.chat}")
            assertTrue(widths.side in DESKTOP_SIDE_MIN..DESKTOP_SIDE_WIDTH && widths.chat in DESKTOP_CHAT_MIN..DESKTOP_CHAT_MAX, "$w")
        }
    }

    @Test
    fun theSideColumnsKeepClearOfTheRailAndNotOfTheChat() {
        assertEquals(HUD_RAIL_HEIGHT + 16.dp, desktopColumnBottom(railShown = true))
        assertEquals(16.dp, desktopColumnBottom(railShown = false))
    }
}

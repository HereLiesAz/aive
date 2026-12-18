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

class DesktopPlacementTest {
    private fun item(id: String, side: ColumnSide, wanted: Int, floor: Int = 100) = DesktopItem(id, side, wanted.dp, floor.dp)
    private val room = 800.dp

    @Test
    fun everythingStandsOnItsPreferredSideWhenItFits() {
        val items = listOf(item("place", ColumnSide.Left, 300), item("prompts", ColumnSide.Right, 400), item("note", ColumnSide.Left, 300))
        val sides = placeDesktopItems(items, room, emptyMap())
        assertEquals(mapOf("place" to ColumnSide.Left, "prompts" to ColumnSide.Right, "note" to ColumnSide.Left), sides)
    }

    @Test
    fun anOverflowMovesTheNewestThatFitsToTheOtherSide() {
        val items = listOf(item("place", ColumnSide.Left, 400), item("note", ColumnSide.Left, 300), item("card", ColumnSide.Left, 300), item("prompts", ColumnSide.Right, 200))
        val sides = placeDesktopItems(items, room, emptyMap())
        assertEquals(ColumnSide.Right, sides["card"], "the newest left window moves over")
        assertEquals(ColumnSide.Left, sides["place"]); assertEquals(ColumnSide.Left, sides["note"]); assertEquals(ColumnSide.Right, sides["prompts"])
        // Deterministic.
        assertEquals(sides, placeDesktopItems(items, room, emptyMap()))
    }

    @Test
    fun whenBothColumnsAreFullNothingMovesAndTheyShrinkToTheirFloors() {
        val items = listOf(
            item("a", ColumnSide.Left, 600, 300), item("b", ColumnSide.Left, 600, 300), item("c", ColumnSide.Right, 600, 300), item("d", ColumnSide.Right, 600, 300),
        )
        val sides = placeDesktopItems(items, room, emptyMap())
        assertEquals(items.associate { it.id to it.preferred }, sides)
        val heights = shareRoom(room - 12.dp, listOf(600.dp, 600.dp), listOf(300.dp, 300.dp))
        assertTrue(heights.all { it >= 300.dp })
    }

    @Test
    fun anItemComesBackWhenItsSideHasRoomAgain() {
        val items = listOf(item("place", ColumnSide.Left, 400), item("card", ColumnSide.Left, 300), item("prompts", ColumnSide.Right, 200))
        val tight = 600.dp
        val away = placeDesktopItems(items, tight, emptyMap())
        assertEquals(ColumnSide.Right, away["card"])
        val back = placeDesktopItems(items, 900.dp, away)
        assertEquals(ColumnSide.Left, back["card"])
    }

    @Test
    fun noFlappingAtTheBoundary() {
        val items = listOf(item("place", ColumnSide.Left, 400), item("card", ColumnSide.Left, 300), item("prompts", ColumnSide.Right, 200))
        // 700 + 12 gap is what both want on the left: at 711 the card is pushed over; it does not return until the margin is spare as well.
        val pushed = placeDesktopItems(items, 711.dp, emptyMap())
        assertEquals(ColumnSide.Right, pushed["card"])
        var previous = pushed
        for (h in listOf(712, 715, 720, 730, 735)) {
            previous = placeDesktopItems(items, h.dp, previous)
            assertEquals(ColumnSide.Right, previous["card"], "$h")
        }
        assertEquals(ColumnSide.Left, placeDesktopItems(items, 740.dp, previous)["card"])
        // And a small wobble around the return point does not send it away again.
        val home = placeDesktopItems(items, 740.dp, previous)
        assertEquals(ColumnSide.Left, placeDesktopItems(items, 712.dp, home)["card"])
    }

    @Test
    fun aNarrowWindowStillPlacesEveryItemOnASide() {
        val items = listOf(item("a", ColumnSide.Left, 500, 160), item("b", ColumnSide.Left, 500, 160), item("c", ColumnSide.Right, 500, 100))
        val sides = placeDesktopItems(items, 330.dp, emptyMap())
        assertEquals(items.map { it.id }.toSet(), sides.keys)
        // The newest left window goes to the right, where the floors fit; nothing is lost.
        assertEquals(ColumnSide.Right, sides["b"])
    }
}

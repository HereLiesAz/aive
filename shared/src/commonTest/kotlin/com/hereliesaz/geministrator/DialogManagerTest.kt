package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DialogManagerTest {
    @Test
    fun roomHoldsAsManyDialogsAsTheirFloorsAllow() {
        assertEquals(1, dialogCapacity(100.dp))
        assertEquals(1, dialogCapacity(160.dp))
        assertEquals(2, dialogCapacity(330.dp))
        assertEquals(3, dialogCapacity(510.dp))
    }

    @Test
    fun dialogsThatFitKeepTheirHeight() {
        assertEquals(listOf(200.dp, 100.dp), dialogHeights(400.dp, listOf(200.dp, 100.dp)))
    }

    @Test
    fun theTallestAreTrimmedToOneLevelAndTheShortKeepAll() {
        // 400 less two 8 gaps = 384 shared: the 100 keeps all of it, the two tall ones split the other 284.
        assertEquals(listOf(142.dp, 100.dp, 142.dp), dialogHeights(400.dp, listOf(500.dp, 100.dp, 500.dp), floor = 100.dp))
    }

    @Test
    fun noDialogIsTrimmedBelowItsFloor() {
        val heights = dialogHeights(300.dp, listOf(400.dp, 400.dp, 400.dp))
        assertTrue(heights.all { it >= HUD_SHEET_FLOOR })
    }

    @Test
    fun theLeastRecentlyTouchedIsClosedFirstAndTheNewOneNever() {
        val touched = mapOf(DialogId.Place to 3L, DialogId.Note to 1L, DialogId.Queen to 2L)
        assertEquals(listOf(DialogId.Note), dialogsToClose(touched, 2))
        assertEquals(listOf(DialogId.Note, DialogId.Queen), dialogsToClose(touched, 1, keep = DialogId.Place))
        assertEquals(emptyList(), dialogsToClose(touched, 3))
        assertEquals(listOf(DialogId.Queen), dialogsToClose(touched, 2, keep = DialogId.Note))
    }

    @Test
    fun openingPastTheRoomClosesTheLeastTouchedAndTellsItsOwner() {
        val manager = DialogManager().also { it.room = 340.dp }
        val closed = mutableListOf<DialogId>()
        manager.present(DialogId.Note, { closed += DialogId.Note }) {}
        manager.present(DialogId.Place, { closed += DialogId.Place }) {}
        manager.touch(DialogId.Note)
        manager.present(DialogId.Queen, { closed += DialogId.Queen }) {}
        assertEquals(listOf(DialogId.Place), closed)
        assertEquals(listOf(DialogId.Note, DialogId.Queen), manager.open)
    }

    @Test
    fun aShrinkingRoomClosesWhatNoLongerFits() {
        val manager = DialogManager().also { it.room = 600.dp }
        val closed = mutableListOf<DialogId>()
        manager.present(DialogId.Place, { closed += DialogId.Place }) {}
        manager.present(DialogId.Note, { closed += DialogId.Note }) {}
        manager.room = 200.dp
        manager.settle()
        assertEquals(listOf(DialogId.Place), closed)
    }

    @Test
    fun anOwnerClosingItsDialogIsNotToldAgain() {
        val manager = DialogManager()
        var told = 0
        manager.present(DialogId.Note, { told++ }) {}
        manager.dismiss(DialogId.Note)
        manager.closeAll()
        assertEquals(0, told)
        assertTrue(manager.open.isEmpty())
    }

    @Test
    fun aMailboxPutsEveryDialogAway() {
        val manager = DialogManager()
        val closed = mutableListOf<DialogId>()
        manager.present(DialogId.Place, { closed += DialogId.Place }) {}
        manager.present(DialogId.Note, { closed += DialogId.Note }) {}
        manager.closeAll()
        assertEquals(setOf(DialogId.Place, DialogId.Note), closed.toSet())
        assertTrue(manager.open.isEmpty())
    }

    @Test
    fun roomIsSharedByTrimmingTheLargestToOneLevelNeverBelowAFloor() {
        // What fits stays.
        assertEquals(listOf(200.dp, 100.dp), shareRoom(400.dp, listOf(200.dp, 100.dp), listOf(50.dp, 50.dp)))
        // 400 for two wanting 500 and 300: both settle at 200, neither is covered or closed.
        val shared = shareRoom(400.dp, listOf(500.dp, 300.dp), listOf(50.dp, 50.dp))
        assertEquals(200f, shared[0].value, .01f); assertEquals(200f, shared[1].value, .01f)
        // The smaller keeps all it asked for; the larger gets the rest.
        val unequal = shareRoom(400.dp, listOf(500.dp, 100.dp), listOf(50.dp, 50.dp))
        assertEquals(300f, unequal[0].value, .01f); assertEquals(100f, unequal[1].value, .01f)
        // A floor holds even when the room cannot: they are what each gets.
        assertEquals(listOf(120.dp, 160.dp), shareRoom(100.dp, listOf(500.dp, 500.dp), listOf(120.dp, 160.dp)))
        // A floor is never more than its own want.
        assertEquals(listOf(30.dp), shareRoom(10.dp, listOf(30.dp), listOf(120.dp)))
        assertEquals(emptyList(), shareRoom(10.dp, emptyList(), emptyList()))
    }

    @Test
    fun dialogsHoldAFloorEachAndTheGapsBetween() {
        assertEquals(0.dp, dialogsFloor(0))
        assertEquals(HUD_SHEET_FLOOR, dialogsFloor(1))
        assertEquals(HUD_SHEET_FLOOR * 2 + DIALOG_GAP, dialogsFloor(2))
    }

    @Test
    fun theChatGivesUpRoomForADialogToOpenInInsteadOfClosingAnother() {
        // The dock has 200 and two dialogs would not fit; but the chat stands 400 tall and can give up all but its floor.
        val manager = DialogManager().also { it.room = 200.dp; it.chatHeight = 400.dp }
        val closed = mutableListOf<DialogId>()
        manager.present(DialogId.Place, { closed += DialogId.Place }) {}
        manager.present(DialogId.Queen, { closed += DialogId.Queen }) {}
        assertEquals(emptyList(), closed)
        assertEquals(listOf(DialogId.Place, DialogId.Queen), manager.open)
        // With a chat that has nothing to give, the same room closes the older one.
        val tight = DialogManager().also { it.room = 200.dp; it.chatHeight = ChatDetents.YIELD_FLOOR }
        val tightClosed = mutableListOf<DialogId>()
        tight.present(DialogId.Place, { tightClosed += DialogId.Place }) {}
        tight.present(DialogId.Queen, { tightClosed += DialogId.Queen }) {}
        assertEquals(listOf(DialogId.Place), tightClosed)
    }

    @Test
    fun whatTheOpenDialogsWantIsNothingWhenNoneIsOpen() {
        val manager = DialogManager().also { it.wanted = 300.dp }
        assertEquals(0.dp, manager.wantedHeight)
        assertEquals(0.dp, manager.floorHeight)
        manager.present(DialogId.Note, {}) {}
        assertEquals(300.dp, manager.wantedHeight)
        assertEquals(HUD_SHEET_FLOOR, manager.floorHeight)
        manager.dismiss(DialogId.Note)
        assertEquals(0.dp, manager.wantedHeight)
    }

    @Test
    fun dialogsShrinkToContentFillAndReflowAsTheChatDetentChanges() {
        val natural = listOf(120.dp, 700.dp)
        // Plenty of room: each keeps its content height. Less room (the chat grew): the long one fills what the short one leaves.
        assertEquals(natural, shareRoom(900.dp, natural, listOf(60.dp, 60.dp)))
        assertEquals(listOf(120.dp, 380.dp), dialogHeights(508.dp, natural))
        // The chat shrinks back: the room returns and the long dialog grows again.
        assertEquals(listOf(120.dp, 592.dp), dialogHeights(720.dp, natural))
    }
}

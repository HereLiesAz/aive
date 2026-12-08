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
        assertEquals(listOf(142.dp, 100.dp, 142.dp), dialogHeights(400.dp, listOf(500.dp, 100.dp, 500.dp)))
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
    fun aFlickOrALongPullDismissesButScrollingMomentumDoesNot() {
        assertTrue(dismissedByGesture(pull = 20f, velocity = -2_500f, pullLimit = 100f))
        assertTrue(dismissedByGesture(pull = -150f, velocity = 0f, pullLimit = 100f))
        assertFalse(dismissedByGesture(pull = 0f, velocity = 4_000f, pullLimit = 100f))
        assertFalse(dismissedByGesture(pull = 30f, velocity = 200f, pullLimit = 100f))
    }
}

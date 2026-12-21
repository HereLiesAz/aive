package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

class WorldMailboxTest {
    @Test
    fun theBadgeCountsWhatWaitsOnAnAnswerAndNothingElse() {
        val mailbox = WorldMailbox()
        assertEquals(0, mailbox.waiting)
        mailbox.asking = listOf("The plan, reviewed", "Let agents use Search?")
        mailbox.creatures = listOf(HudWaiting("a", "Weaver", "needs approval"))
        assertEquals(3, mailbox.waiting)
        // Answered: the chat clears its part; the creature's own part stays until it is answered.
        mailbox.asking = emptyList()
        assertEquals(1, mailbox.waiting)
    }

    @Test
    fun itStartsWithTheChatOpenAndUnfiltered() {
        val mailbox = WorldMailbox()
        assertEquals(ChatDetents.DEFAULT, mailbox.detent)
        assertEquals(false, mailbox.filtering)
        assertEquals(false, mailbox.hidden)
        assertEquals(false, mailbox.showsBack)
    }

    @Test
    fun theEnvelopeOpensAClosedChatFilteredWhenSomethingWaitsAndUnfilteredWhenNot() {
        val empty = WorldMailbox().also { it.detent = ChatDetents.HIDDEN }
        empty.tap()
        assertEquals(ChatDetents.DEFAULT, empty.detent)
        assertEquals(false, empty.filtering)
        val waiting = WorldMailbox().also { it.detent = ChatDetents.HIDDEN; it.asking = listOf("The plan, reviewed") }
        waiting.tap()
        assertEquals(ChatDetents.DEFAULT, waiting.detent)
        assertEquals(true, waiting.filtering)
    }

    @Test
    fun theEnvelopeTogglesTheFilterOnAnOpenChat() {
        val mailbox = WorldMailbox().also { it.asking = listOf("A question") }
        mailbox.tap()
        assertEquals(true, mailbox.filtering)
        mailbox.tap()
        assertEquals(false, mailbox.filtering)
        val calm = WorldMailbox()
        calm.tap()
        assertEquals(false, calm.filtering)
        assertEquals(ChatDetents.DEFAULT, calm.detent)
    }

    @Test
    fun theBackArrowShowsOnlyWhileFilteredAndClearsTheFilter() {
        val mailbox = WorldMailbox().also { it.asking = listOf("A question") }
        assertEquals(false, mailbox.showsBack)
        mailbox.tap()
        assertEquals(true, mailbox.showsBack)
        mailbox.clearFilter()
        assertEquals(false, mailbox.showsBack)
        assertEquals(false, mailbox.filtering)
    }

    @Test
    fun focusingTheQueenReopensAClosedOrFoldedChatUnfilteredAndLeavesAnOpenOneAlone() {
        val closed = WorldMailbox().also { it.detent = ChatDetents.HIDDEN; it.filtering = true }
        closed.focusQueen()
        assertEquals(ChatDetents.DEFAULT, closed.detent)
        assertEquals(false, closed.filtering)
        val folded = WorldMailbox().also { it.detent = ChatDetents.COLLAPSED }
        folded.focusQueen()
        assertEquals(ChatDetents.DEFAULT, folded.detent)
        val open = WorldMailbox().also { it.detent = 2; it.filtering = true }
        open.focusQueen()
        assertEquals(2, open.detent)
        assertEquals(true, open.filtering)
    }
}

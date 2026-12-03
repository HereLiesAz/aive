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
    fun itStartsShut() {
        assertEquals(false, WorldMailbox().open)
    }
}

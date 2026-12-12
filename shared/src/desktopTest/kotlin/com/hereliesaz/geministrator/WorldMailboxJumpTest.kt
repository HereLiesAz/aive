package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorldMailboxJumpTest {
    @Test
    fun aTappedMessageShutsTheMailboxAndNamesItsLineInTheChat() {
        val mailbox = WorldMailbox().also { it.open = true }
        val line = LogLine(LogVoice.Agent, "Scout", "Sketching the wall")

        mailbox.showLine(line)

        assertFalse(mailbox.open)
        assertEquals(line, mailbox.jumpLine)
    }

    @Test
    fun aTappedAskShutsTheMailboxAndCountsAJumpToTheCards() {
        val mailbox = WorldMailbox().also { it.open = true }

        mailbox.showCards()
        mailbox.showCards()

        assertFalse(mailbox.open)
        assertEquals(2, mailbox.jumpCards)
        assertTrue(mailbox.jumpLine == null)
    }
}

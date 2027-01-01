package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArgumentFeedTest {
    private fun ArgumentFeed.say(text: String, speaker: String = "a") =
        say("r", "d", ArgumentKind.Dispute, listOf("a", "b"), speaker, null, text)

    @Test fun whatIsSaidIsHeldWholeWithItsParagraphs() {
        val feed = ArgumentFeed(nowEpochMillis = { 7L })
        feed.say("  One.\r\n\r\nTwo.  ")
        feed.say("   ")
        val turn = feed.turns.value.single()
        assertEquals("One.\n\nTwo.", turn.text)
        assertEquals(7L, turn.atEpochMillis)
    }

    @Test fun theSameWordsSaidTwiceAreTwoTurns() {
        val feed = ArgumentFeed()
        feed.say("No.")
        feed.say("No.")
        assertEquals(2, feed.turns.value.size)
        assertTrue(feed.turns.value[0].id < feed.turns.value[1].id)
    }

    @Test fun itIsBounded() {
        val feed = ArgumentFeed(maxTurns = 2, maxTurnChars = 5)
        listOf("one", "two", "threethree").forEach { feed.say(it) }
        assertEquals(listOf("two", "thre…"), feed.turns.value.map { it.text })
    }
}

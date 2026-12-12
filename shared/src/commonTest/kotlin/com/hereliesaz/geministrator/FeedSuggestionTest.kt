package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedSuggestionTest {
    private val options = listOf("zero", "one", "two", "three")

    @Test
    fun nothingToSuggestGivesNothing() = assertNull(feedSuggestion("any", emptyList()))

    @Test
    fun theSeedPicksByItsHash() {
        // "" hashes to 0 and "a" to 97 (String.hashCode is the same on every platform): 0 % 4 = 0, 97 % 4 = 1.
        assertEquals("zero", feedSuggestion("", options))
        assertEquals("one", feedSuggestion("a", options))
    }

    @Test
    fun aNegativeHashStillLandsInsideTheList() {
        // "polygenelubricants" hashes to Int.MIN_VALUE; masked to 0 it picks the first.
        assertEquals("zero", feedSuggestion("polygenelubricants", options))
    }

    @Test
    fun theSameSeedGivesTheSameSuggestion() = assertEquals(feedSuggestion("hive-7", options), feedSuggestion("hive-7", options))

    @Test
    fun theLogKeepsRoomUnderItsLastLine() = assertTrue(ChatDetents.BOTTOM_SPACE >= 16.dp)
}

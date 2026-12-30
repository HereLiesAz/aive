package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals

/** A text's uncommon words become a bounded number of searches, and none of the words is left out of them. */
class CueSearchesTest {
    @Test
    fun eachWordOfAShortTextIsASearchOfItsOwn() {
        assertEquals(listOf("keystore", "signing", "gradle"), cueSearches(listOf("keystore", "signing", "gradle"), 12))
        assertEquals(emptyList(), cueSearches(emptyList(), 12))
    }

    @Test
    fun everyWordOfALongTextIsSearchedOnceAndInOrder() {
        for (count in 1..200) {
            val words = List(count) { "word$it" }
            val searches = cueSearches(words, 12)
            assertEquals(minOf(count, 12), searches.size)
            assertEquals(words, searches.flatMap { it.split(" ") })
        }
    }
}

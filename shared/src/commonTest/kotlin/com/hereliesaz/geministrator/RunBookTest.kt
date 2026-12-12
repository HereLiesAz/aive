package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunBookTest {
    @Test
    fun theOldestRunsAreDroppedPastTheLimit() {
        val book = RunBook<Int>(keep = 3)
        (1..5).forEach { book.remember("r$it", it) }

        assertNull(book["r1"])
        assertNull(book["r2"])
        assertEquals(listOf("r3", "r4", "r5"), book.snapshot().keys.toList())
    }

    @Test
    fun updateReplacesWhatWasKeptInOneStep() {
        val book = RunBook<List<String>>()
        book.update("r") { (it.orEmpty()) + "a" }
        book.update("r") { (it.orEmpty()) + "b" }

        assertEquals(listOf("a", "b"), book["r"])
    }

    @Test
    fun rememberIfAbsentKeepsWhatIsThere() {
        val book = RunBook<String>()
        book.remember("r", "first")
        book.rememberIfAbsent("r", "second")
        book.rememberIfAbsent("s", "other")

        assertEquals("first", book["r"])
        assertEquals("other", book["s"])
        assertTrue("r" in book)
        assertFalse("t" in book)
    }

    @Test
    fun theSnapshotIsACopyThatLaterWritesDoNotChange() {
        val book = RunBook<Int>()
        book.remember("a", 1)
        val before = book.snapshot()
        book.remember("b", 2)

        assertEquals(mapOf("a" to 1), before)
    }
}

package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.BinaryVectorIndex
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A big bank keeps sign bits in memory and the exact vectors on disk: the shortlist comes from the first, the exact vectors from the second. */
class MemoryBinaryShortlistTest {
    private val dim = 16
    private fun vec(seed: Int) = FloatArray(dim) { i -> if ((seed shr (i % 8)) and 1 == 1) 1f + i * 0.01f else -1f - i * 0.01f }

    @Test
    fun theShortlistHoldsTheNearestSignPatternFirst() {
        val index = BinaryVectorIndex(dim, keepFloats = false)
        (0 until 200).forEach { index.upsert("n$it", vec(it)) }
        val list = index.shortlist(vec(37), 5)
        assertEquals(5, list.size)
        assertTrue("n37" in list.take(1) || vec(37).contentEquals(vec(list.first().removePrefix("n").toInt())))
    }

    @Test
    fun theShortlistRespectsTheFilter() {
        val index = BinaryVectorIndex(dim, keepFloats = false)
        (0 until 20).forEach { index.upsert("n$it", vec(it)) }
        assertTrue(index.shortlist(vec(3), 20) { it != "n3" }.none { it == "n3" })
    }

    @Test
    fun fetchReturnsOnlyTheSavedOnesAsked() = runTest {
        val store = InMemoryVectorStore()
        store.save("s", listOf(StoredVector("a", 1, vec(1)), StoredVector("b", 2, vec(2))))
        val got = store.fetch("s", listOf("a", "zz"))
        assertEquals(setOf("a"), got.keys)
        assertTrue(got.getValue("a").contentEquals(vec(1)))
        assertEquals(emptyMap(), store.fetch("other", listOf("a")))
    }
}

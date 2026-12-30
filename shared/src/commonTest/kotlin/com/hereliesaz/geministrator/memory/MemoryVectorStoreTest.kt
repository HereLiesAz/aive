package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The vector store's fetch by id. */
class MemoryVectorStoreTest {
    private val dim = 16
    private fun vec(seed: Int) = FloatArray(dim) { i -> if ((seed shr (i % 8)) and 1 == 1) 1f + i * 0.01f else -1f - i * 0.01f }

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

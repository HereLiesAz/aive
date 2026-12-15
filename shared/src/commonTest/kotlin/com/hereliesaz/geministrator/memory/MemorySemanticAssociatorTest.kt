package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemorySemanticAssociatorTest {
    private fun node(id: String) = MemoryNode(MemoryNodeId(id), MemoryNodeKind.Phrase, "text $id", createdAtEpochMillis = 1L)

    @Test
    fun closeVectorsAreLinkedOnceAndFarOnesAreNot() = runTest {
        val vectors = InMemoryVectorStore()
        val store = InMemoryMemoryStore(vectors = vectors)
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(node("a"), node("b"), node("c")))))
        vectors.save("s", listOf(StoredVector("a", 0, floatArrayOf(1f, 0f)), StoredVector("b", 0, floatArrayOf(0.99f, 0.1f)), StoredVector("c", 0, floatArrayOf(0f, 1f))))
        val associator = MemorySemanticAssociator(store, vectors, "s")
        assertEquals(1, associator.link(listOf("a", "b"), 5L))
        val edge = store.read().edges.single()
        assertEquals(setOf("a", "b"), setOf(edge.from.value, edge.to.value))
        assertEquals("semantic-model", edge.metadata["evidenceClass"])
        assertEquals(0, associator.link(listOf("a", "b", "c"), 6L))
        assertTrue(store.read().edges.size == 1)
    }
}

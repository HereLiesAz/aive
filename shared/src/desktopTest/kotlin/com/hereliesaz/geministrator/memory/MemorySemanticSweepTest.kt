package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.space
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MemorySemanticSweepTest {
    /** A fake embedder: no device. Texts starting with "x" point one way, the rest another. */
    private object Fake : TextEmbedder {
        override val id = "fake"
        override val version = 1
        override val dimension = 2
        override suspend fun embed(texts: List<String>): List<FloatArray> = texts.map { if (it.startsWith("x")) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f) }
    }

    private fun node(id: String, text: String, at: Long) = MemoryNode(MemoryNodeId(id), MemoryNodeKind.Summary, text, createdAtEpochMillis = at)

    private suspend fun fixture(): MemoryStore {
        val vectors = InMemoryVectorStore()
        val store = rustMemoryStore(vectors = vectors)
        val nodes = listOf(node("a", "x one", 3), node("b", "x two", 2), node("c", "y three", 1))
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = nodes)))
        vectors.save(Fake.space, nodes.map { StoredVector(it.id.value, 0, Fake.embed(listOf(it.text)).single()) })
        return store
    }

    @Test
    fun noEmbedderIsASkipWithAReasonAndWritesNothing() = runTest {
        val store = fixture()
        val outcome = MemorySemanticSweep.run(store, null, 0, 10, 5L)
        assertEquals("no embedding model is installed", assertIs<SemanticSweepOutcome.Skipped>(outcome).reason)
        assertEquals(0, store.read().edges.size)
    }

    @Test
    fun closeMemoriesAreLinkedAddOnlyAndARerunWritesNothingTwice() = runTest {
        val store = fixture()
        val first = assertIs<SemanticSweepOutcome.Swept>(MemorySemanticSweep.run(store, Fake, 0, 10, 5L))
        assertEquals(3, first.examined)
        assertEquals(1, first.edgesAdded)
        assertEquals(0, first.nextOffset)
        val again = assertIs<SemanticSweepOutcome.Swept>(MemorySemanticSweep.run(store, Fake, 0, 10, 6L))
        assertEquals(0, again.edgesAdded)
        assertEquals(1, store.read().edges.size)
        assertEquals(3, store.read().nodes.size)
    }

    @Test
    fun theWindowIsBoundedByTheBudgetAndAdvances() = runTest {
        val store = fixture()
        val one = assertIs<SemanticSweepOutcome.Swept>(MemorySemanticSweep.run(store, Fake, 0, 2, 5L))
        assertEquals(2, one.examined)
        assertEquals(2, one.nextOffset)
        val two = assertIs<SemanticSweepOutcome.Swept>(MemorySemanticSweep.run(store, Fake, one.nextOffset, 2, 5L))
        assertEquals(1, two.examined)
        assertEquals(0, two.nextOffset)
    }

    @Test
    fun aBankWithoutVectorsIsSkipped() = runTest {
        assertIs<SemanticSweepOutcome.Skipped>(MemorySemanticSweep.run(
            object : MemoryStore by rustMemoryStore() { override val vectors: MemoryVectorStore? = null },
            Fake, 0, 10, 5L,
        ))
    }
}

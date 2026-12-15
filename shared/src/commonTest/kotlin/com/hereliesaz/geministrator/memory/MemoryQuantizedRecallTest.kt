package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Recall holds int8 codes between a few thousand memories and a quarter of a million, and still finds what it did before. */
class MemoryQuantizedRecallTest {
    private fun node(i: Int) = MemoryNode(
        MemoryNodeId("n$i"), MemoryNodeKind.Context, "Note $i about topic${i % 97} and quokka$i in the cache.", createdAtEpochMillis = i + 1L,
    )

    @Test
    fun aBankPastTheFlatLimitIsHeldAsInt8CodesAndStillFindsAMemory() = runBlocking {
        val store = InMemoryMemoryStore()
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = (0 until HNSW_THRESHOLD + 200).map(::node))))
        val tool = GraphMemoryTool(store, embedder = BuiltInTextEmbedder())
        val hits = tool.grip(MemoryQuery("quokka4321", resolution = MemoryResolution.Context)).hits.map { it.node.id.value }
        assertEquals("QuantizedVectorIndex", tool.semanticIndexKind())
        assertTrue("n4321" in hits, "the memory that names it is found: $hits")
    }

    @Test
    fun aSmallBankStaysFlatAndMovesToCodesWhenItGrowsPastTheLimit() = runBlocking {
        val store = InMemoryMemoryStore()
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = (0 until HNSW_THRESHOLD - 10).map(::node))))
        val tool = GraphMemoryTool(store, embedder = BuiltInTextEmbedder())
        val query = MemoryQuery("quokka17", resolution = MemoryResolution.Context)
        tool.grip(query)
        assertEquals("FlatVectorIndex", tool.semanticIndexKind())

        check(store.commit(store.read().revision, MemoryStoreMutation(nodesToAdd = (HNSW_THRESHOLD - 10 until HNSW_THRESHOLD + 30).map(::node))))
        val after = tool.grip(query).hits.map { it.node.id.value }
        assertEquals("QuantizedVectorIndex", tool.semanticIndexKind())
        assertTrue("n17" in after, "what was found before is found after: $after")
    }
}

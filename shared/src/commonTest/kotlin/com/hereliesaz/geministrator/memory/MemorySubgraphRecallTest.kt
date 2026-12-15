package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Recall that starts from entry points and reads a small subgraph finds what the whole-bank recall finds. */
class MemorySubgraphRecallTest {
    private val subjects = listOf("keystore", "gradle", "fern", "ledger", "lantern", "quokka", "harbor", "violin")

    private fun node(i: Int) = MemoryNode(
        MemoryNodeId("n$i"), MemoryNodeKind.Phrase, "Memory $i is about the ${subjects[i % subjects.size]} number$i and its upkeep.", createdAtEpochMillis = i + 1L,
    )

    private suspend fun bank(): InMemoryMemoryStore {
        val store = InMemoryMemoryStore(vectors = InMemoryVectorStore())
        val nodes = (0 until 160).map(::node)
        val edges = (0 until 150 step 3).map { i ->
            MemoryEdge(MemoryEdgeId("e$i"), MemoryNodeId("n$i"), MemoryNodeId("n${i + 1}"), MemoryRelationKind.AssociatedWith, createdAtEpochMillis = 1L)
        }
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = nodes, edgesToAdd = edges)))
        return store
    }

    private suspend fun top(tool: GraphMemoryTool, text: String) =
        tool.grip(MemoryQuery(text, resolution = MemoryResolution.Phrase)).hits.map { it.node.id.value }

    @Test
    fun aWordSearchFindsTheSameTopMemoryAsTheWholeBankPath() = runBlocking {
        val store = bank()
        val whole = GraphMemoryTool(store)
        val sub = GraphMemoryTool(store, subgraphRecall = true)
        listOf("keystore number8", "violin number47", "number101").forEach { query ->
            val expected = top(whole, query)
            val got = top(sub, query)
            assertTrue(expected.isNotEmpty(), query)
            assertEquals(expected.first(), got.first(), query)
        }
    }

    @Test
    fun meaningWithoutASharedWordStillReachesTheMemory() = runBlocking {
        val store = bank()
        val sub = GraphMemoryTool(store, embedder = BuiltInTextEmbedder(), subgraphRecall = true)
        val found = top(sub, "the quokka number5 upkeep")
        assertTrue("n5" in found, "found: $found")
        assertEquals("FlatVectorIndex", sub.semanticIndexKind())
    }

    @Test
    fun theTermFrequencyComesFromTheIndexNotTheBank() = runBlocking {
        val store = bank()
        val sub = GraphMemoryTool(store, subgraphRecall = true)
        val frequency = sub.termFrequency("keystore")
        assertEquals(160, frequency.total)
        assertEquals(20, frequency.memories)
    }

    @Test
    fun theFlagDoesNothingOnAStoreThatCannotAnswerByKey() = runBlocking {
        val inner = bank()
        val plain = object : MemoryStore by inner {
            override val supportsKeyedRecall: Boolean get() = false
        }
        val tool = GraphMemoryTool(plain, subgraphRecall = true)
        assertTrue(top(tool, "keystore number8").isNotEmpty())
    }
}

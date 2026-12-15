package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The reads that ask for part of a bank (docs/architecture/BOUNDED_MEMORY.md); the default answers from the snapshot. */
class MemoryIndexedReadsTest {
    private fun node(id: String) = MemoryNode(MemoryNodeId(id), MemoryNodeKind.NounTag, id, createdAtEpochMillis = 1L)
    private fun edge(id: String, from: String, to: String) =
        MemoryEdge(MemoryEdgeId(id), MemoryNodeId(from), MemoryNodeId(to), MemoryRelationKind.AssociatedWith, createdAtEpochMillis = 1L)

    private val store = InMemoryMemoryStore(
        MemorySnapshot(
            nodes = listOf(node("a"), node("b"), node("c")),
            edges = listOf(edge("e1", "a", "b"), edge("e2", "c", "a"), edge("e3", "b", "c")),
        ),
    )

    @Test
    fun nodesByIdsReturnsOnlyTheKnownOnesAsked() = runTest {
        val got = store.nodesByIds(listOf(MemoryNodeId("a"), MemoryNodeId("c"), MemoryNodeId("zz")))
        assertEquals(setOf("a", "c"), got.map { it.id.value }.toSet())
    }

    @Test
    fun edgesTouchingReturnsBothDirectionsOldestFirstUpToTheLimit() = runTest {
        assertEquals(listOf("e1", "e2"), store.edgesTouching(MemoryNodeId("a"), 10).map { it.id.value })
        assertEquals(listOf("e1"), store.edgesTouching(MemoryNodeId("a"), 1).map { it.id.value })
        assertEquals(emptyList(), store.edgesTouching(MemoryNodeId("a"), 0))
    }

    @Test
    fun candidatesByTermsRanksByHowManyWordsAMemoryHolds() = runTest {
        val words = InMemoryMemoryStore(
            MemorySnapshot(
                nodes = listOf(
                    MemoryNode(MemoryNodeId("x"), MemoryNodeKind.Phrase, "signing keystore release", createdAtEpochMillis = 1L),
                    MemoryNode(MemoryNodeId("y"), MemoryNodeKind.Phrase, "keystore only", createdAtEpochMillis = 1L),
                    MemoryNode(MemoryNodeId("z"), MemoryNodeKind.Phrase, "unrelated", createdAtEpochMillis = 1L),
                ),
            ),
        )
        assertEquals(listOf("x", "y"), words.candidatesByTerms(memoryQueryTerms("keystore signing"), 5).map { it.value })
    }
}

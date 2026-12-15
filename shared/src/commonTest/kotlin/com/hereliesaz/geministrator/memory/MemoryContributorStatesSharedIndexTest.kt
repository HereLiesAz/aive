package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A pass that writes many pair summaries works out the node map and the evidence index once and hands them to each summary; the result must be
 * the same as when each summary works them out for itself (the old way, which walked the whole bank per summary and filled a phone's heap).
 */
class MemoryContributorStatesSharedIndexTest {
    private fun node(id: String, at: Long, salience: Float = .5f) =
        MemoryNode(MemoryNodeId(id), MemoryNodeKind.Context, "Memory $id says the cache is warm and the build is green.", salience = salience, createdAtEpochMillis = at)

    private fun edge(id: String, from: String, to: String, relation: MemoryRelationKind = MemoryRelationKind.AssociatedWith, at: Long = 10L) =
        MemoryEdge(MemoryEdgeId(id), MemoryNodeId(from), MemoryNodeId(to), relation, createdAtEpochMillis = at)

    private val snapshot = MemorySnapshot(
        nodes = listOf(node("a", 1L, .9f), node("b", 2L), node("c", 3L, .2f), node("d", 4L)),
        edges = listOf(
            edge("e1", "a", "b"), edge("e2", "b", "c"), edge("e3", "c", "a", at = 11L), edge("e4", "d", "d"),
            edge("e5", "a", "d", MemoryRelationKind.Diverges),
        ),
    )

    @Test
    fun theSharedEvidenceIndexGivesTheSameStatesAsScanningTheEdges() {
        val byId = snapshot.nodes.associateBy(MemoryNode::id)
        val shared = snapshot.evidenceByNode()
        for (ids in listOf(listOf("a", "b"), listOf("c", "d"), listOf("a", "d"), listOf("d"), listOf("a", "missing"))) {
            val wanted = ids.map(::MemoryNodeId)
            assertEquals(snapshot.contributorStates(wanted), snapshot.contributorStates(wanted, byId, shared), "ids $ids")
        }
    }

    @Test
    fun aSelfLinkIsListedOnceForItsMemory() {
        val shared = snapshot.evidenceByNode()
        assertEquals(1, shared[MemoryNodeId("d")].orEmpty().count { it.id == MemoryEdgeId("e4") })
    }

    @Test
    fun pairSummariesWrittenTogetherMatchThoseWrittenOneByOne() = runBlocking {
        val edges = listOf(snapshot.edges[0], snapshot.edges[1], snapshot.edges[2])
        val byId = snapshot.nodes.associateBy(MemoryNode::id)
        val shared = snapshot.evidenceByNode()
        val together = edges.map { MemoryPairSummaries.summaryFor(snapshot, it, 99L, MemorySummarizerChain(), byId, shared) }
        val alone = edges.map { MemoryPairSummaries.summaryFor(snapshot, it, 99L, MemorySummarizerChain()) }
        assertEquals(alone.map { it.text }, together.map { it.text })
        // The sizes and pass come from the contributor states; the summarizer's timing differs from run to run, so it is left out.
        val sizes = { n: MemoryNode -> listOf(n.metadata[MEMORY_ORIGINAL_SIZE], n.metadata[MEMORY_REWRITE_PASS]) }
        assertEquals(alone.map(sizes), together.map(sizes))
    }
}

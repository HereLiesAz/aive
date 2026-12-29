package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals

/** How much of a recalled memory is shown, and so saved again, follows its size and importance at the deepest level (RECONSOLIDATION.md). */
class MemoryRecallCharsTest {
    private fun node(length: Int, salience: Float, confidence: Float = 1f) =
        MemoryNode(MemoryNodeId("n"), MemoryNodeKind.Context, "x".repeat(length), salience = salience, confidence = confidence, createdAtEpochMillis = 1L)

    @Test
    fun theShallowerLevelsKeepTheGistLineWhateverTheMemoryIs() {
        for (depth in listOf(MemoryDepth.Gist, MemoryDepth.Phrases, MemoryDepth.Summaries)) {
            assertEquals(GIST_CHARS, recallChars(node(5_000, 1f), depth))
        }
    }

    @Test
    fun aLargeImportantMemoryShowsMuchOfItAtTheDeepestLevelUpToTheCeiling() {
        assertEquals(1_200, recallChars(node(2_000, .6f), MemoryDepth.Detail), "size 2000 x importance 0.6")
        assertEquals(DETAIL_RECALL_CEILING_CHARS, recallChars(node(10_000, .9f), MemoryDepth.Detail))
    }

    @Test
    fun aSlightMemoryShowsNoLessThanTheDetailGistLine() {
        assertEquals(DETAIL_GIST_CHARS, recallChars(node(2_000, .05f), MemoryDepth.Detail))
    }

    @Test
    fun aMemoryShorterThanThatShowsAllOfItAndNeverMore() {
        assertEquals(300, recallChars(node(300, .9f), MemoryDepth.Detail))
        assertEquals(40, recallChars(node(40, .1f), MemoryDepth.Detail))
    }

    @Test
    fun associationsRaiseImportanceAtDelivery() {
        val id = MemoryNodeId("n")
        fun edge(name: String, relation: MemoryRelationKind, to: MemoryNodeId = MemoryNodeId(name)) =
            MemoryEdge(MemoryEdgeId(name), id, to, relation, weight = .5f, createdAtEpochMillis = 1L)
        val edges = listOf(
            edge("a", MemoryRelationKind.SimilarTo),
            edge("b", MemoryRelationKind.AssociatedWith),
            edge("c", MemoryRelationKind.ConsolidatedFrom),
            MemoryEdge(MemoryEdgeId("d"), MemoryNodeId("x"), MemoryNodeId("y"), MemoryRelationKind.SimilarTo, .5f, 1L),
        )
        val strength = associativeStrength(id, edges)
        assertEquals(.75, strength, 1e-6, "two associative links of 0.5; the consolidation and a link elsewhere are not counted")
        assertEquals(DETAIL_GIST_CHARS, recallChars(node(1_500, .2f), MemoryDepth.Detail), "unlinked: 1500 x 0.2 is below the gist line")
        assertEquals(1_200, recallChars(node(1_500, .2f), MemoryDepth.Detail, strength), "1500 x (1 - 0.8 x 0.25)")
    }

    @Test
    fun confidenceLowersImportance() {
        assertEquals(DETAIL_GIST_CHARS, recallChars(node(2_000, .5f, confidence = .1f), MemoryDepth.Detail), "2000 x (0.1 x 0.5) is below the gist line")
    }
}

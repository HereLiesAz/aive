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
    fun confidenceLowersImportance() {
        assertEquals(DETAIL_GIST_CHARS, recallChars(node(2_000, .5f, confidence = .1f), MemoryDepth.Detail), "2000 x (0.1 x 0.5) is below the gist line")
    }
}

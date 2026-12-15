package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Small, urgent work goes ahead of the long: the keeper's own memories before the backlog, the older first, and upkeep stops between chunks. */
class MemorySchedulingTest {
    private fun entry(id: String, priority: MemoryQueuePriority, created: Long) = MemoryQueueEntry(
        id = MemoryQueueId(id), sequence = created, episodeId = MemoryEpisodeId("e-$id"), stage = MemoryConsolidationStage.entries.first(),
        priority = priority, createdAtEpochMillis = created,
    )

    @Test
    fun theKeepersOwnMemoriesComeBeforeAnOlderBacklog() {
        val backlog = "a" to entry("old", MemoryQueuePriority.Normal, created = 1L)
        val deliberate = "b" to entry("new", MemoryQueuePriority.Next, created = 99L)
        assertEquals("b", mostUrgent(backlog, deliberate).first)
        assertEquals("b", mostUrgent(deliberate, backlog).first)
    }

    @Test
    fun ofTheSamePriorityTheOlderGoesFirstAcrossBanks() {
        val older = "a" to entry("x", MemoryQueuePriority.Normal, created = 5L)
        val newer = "b" to entry("y", MemoryQueuePriority.Normal, created = 9L)
        assertEquals("a", mostUrgent(newer, older).first)
        assertEquals("a", mostUrgent(older, newer).first)
        assertEquals("a", mostUrgent(null, older).first)
    }

    private fun edge(i: Int) = MemoryEdge(
        MemoryEdgeId("e$i"), MemoryNodeId("a"), MemoryNodeId("b$i"), MemoryRelationKind.AssociatedWith, createdAtEpochMillis = 1L,
    )

    @Test
    fun aLongPassStopsBetweenChunksWhenSmallerWorkIsWaiting() = runTest {
        val store = InMemoryMemoryStore(
            MemorySnapshot(nodes = listOf(MemoryNode(MemoryNodeId("a"), MemoryNodeKind.Phrase, "a", createdAtEpochMillis = 1L)) +
                (0 until 10).map { MemoryNode(MemoryNodeId("b$it"), MemoryNodeKind.Phrase, "b$it", createdAtEpochMillis = 1L) }),
        )
        var asked = 0
        val added = store.commitEdgesInChunks(chunkSize = 3, shouldYield = { ++asked >= 1 }) { (0 until 10).map(::edge) }
        assertEquals(3, added, "one chunk went in, then it stopped")
        assertEquals(3, store.read().edges.size)
        // Run again with nothing waiting: the rest goes in.
        val rest = store.commitEdgesInChunks(chunkSize = 3) { snapshot -> (0 until 10).map(::edge).filter { e -> snapshot.edges.none { it.id == e.id } } }
        assertEquals(7, rest)
        assertTrue(store.read().edges.size == 10)
    }
}

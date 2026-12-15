package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MemoryLoadLineTest {
    @Test
    fun theLineCountsRecordsAndNeverQuotesThem() {
        val a = MemoryNode(MemoryNodeId("a"), MemoryNodeKind.Context, "The vault code is 4417.", createdAtEpochMillis = 1L)
        val b = MemoryNode(MemoryNodeId("b"), MemoryNodeKind.Context, "Cache is warm.", createdAtEpochMillis = 2L)
        val edge = MemoryEdge(MemoryEdgeId("e"), a.id, b.id, MemoryRelationKind.AssociatedWith, createdAtEpochMillis = 3L)
        val line = memoryLoadLine(MemorySnapshot(revision = 7L, nodes = listOf(a, b), edges = listOf(edge)), 42L)
        assertEquals("AiveMemory bank loaded: revision 7, 0 episodes, 0 sections, 2 nodes, 1 links, 0 queued, in 42 ms", line)
        assertFalse("4417" in line, "A memory's text must not reach the log")
    }
}

package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertFailsWith

/** A graph that is imported (a backup restore) must be whole: no link to a memory it does not hold, no episode twice. */
class MemoryConsistentGraphTest {
    private val episode = MemoryEpisode(
        id = MemoryEpisodeId("e0"),
        sourceSessionId = "s0",
        userPrompt = "prompt 0",
        chunks = emptyList(),
        createdAtEpochMillis = 0L,
    )

    @Test
    fun importedGraphMustBeWhole() {
        val dangling = MemorySnapshot(
            episodes = listOf(episode),
            edges = listOf(
                MemoryEdge(
                    id = MemoryEdgeId("edge"),
                    from = MemoryNodeId("a"),
                    to = MemoryNodeId("b"),
                    relation = MemoryRelationKind.entries.first(),
                    createdAtEpochMillis = 0,
                ),
            ),
        )
        assertFailsWith<IllegalArgumentException> { dangling.requireConsistentGraph() }
        assertFailsWith<IllegalArgumentException> {
            MemorySnapshot(episodes = listOf(episode, episode)).requireConsistentGraph()
        }
        MemorySnapshot(episodes = listOf(episode)).requireConsistentGraph()
    }
}

package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** The keyed history of a memory in a two-bank lineage equals the history read from the merged snapshot. */
class MemoryHistoryKeyedEqualityTest {
    @Test
    fun keyedHistoryEqualsTheMergedHistoryAcrossBanks() = runBlocking<Unit> {
        repeat(6) { seed ->
            val random = Random(seed)
            fun node(id: String, at: Long) = MemoryNode(
                MemoryNodeId(id), MemoryNodeKind.Context, "text $id", sourceEpisodeIds = setOf(MemoryEpisodeId("e-$id")), createdAtEpochMillis = at,
            )
            fun episode(id: String) = MemoryEpisode(MemoryEpisodeId("e-$id"), "s-$id", projectId = "p", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
            val old = (0 until 8).map { node("a$it", 10L + it) }
            val recent = (0 until 8).map { node("o$it", 100L + it) }
            val ancestor = InMemoryMemoryStore(MemorySnapshot(episodes = old.map { episode(it.id.value) }, nodes = old))
            val edges = recent.flatMapIndexed { index, version ->
                val targets = (old + recent.take(index)).shuffled(random).take(1 + random.nextInt(3))
                targets.map { target ->
                    MemoryEdge(
                        MemoryEdgeId("${version.id.value}>${target.id.value}"), version.id, target.id,
                        if (random.nextBoolean()) MemoryRelationKind.Supersedes else MemoryRelationKind.CondensedFrom, createdAtEpochMillis = 200L,
                    )
                }
            }
            val own = InMemoryMemoryStore(MemorySnapshot(episodes = recent.map { episode(it.id.value) }, nodes = recent, edges = edges), allowExternalReferences = true)
            val view = LineageMemoryStore("w", own) { listOf(ancestor) }
            val merged = view.read()
            (old + recent).forEach { start ->
                assertEquals(merged.historyOf(start.id).map { it.id }, view.historyOfKeyed(start.id).map { it.id }, "seed $seed from ${start.id.value}")
            }
        }
    }
}

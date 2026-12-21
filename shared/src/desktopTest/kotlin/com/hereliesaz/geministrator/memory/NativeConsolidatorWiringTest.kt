package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * docs/RUST-MEMORY-SWITCHOVER.md, slice 7. [MemoryConsolidator] runs the contrast step, the size-budget fit and the cluster search in Rust, over a
 * bank with a file (Rust-owned, as the app opens it) or, for a store with none, over a Rust-owned mirror of it ([NativeBankMirror]). The same bridge
 * fold run over both ends with the same memories and links.
 * Not yet run: Gradle is not run for this change.
 */
class NativeConsolidatorWiringTest {
    private val orders = "The billing service stores orders in Postgres. It runs in the staging cluster behind the gateway."
    private val bridge = "The billing service stores orders in Postgres, not MySQL, and runs in the staging cluster."

    private class Spec(val id: String, val text: String, val at: Long)

    private fun mutation(specs: List<Spec>): MemoryStoreMutation {
        val episodes = specs.map {
            MemoryEpisode(id = MemoryEpisodeId("e-${it.id}"), sourceSessionId = "session-${it.id}", projectId = "project", userPrompt = "prompt", chunks = emptyList(), createdAtEpochMillis = it.at)
        }
        val nodes = specs.map {
            MemoryNode(MemoryNodeId(it.id), MemoryNodeKind.Context, it.text, sourceEpisodeIds = setOf(MemoryEpisodeId("e-${it.id}")), createdAtEpochMillis = it.at)
        }
        val ids = nodes.map { it.id }
        val edges = ids.flatMapIndexed { i, from ->
            ids.drop(i + 1).map { to -> MemoryEdge(MemoryEdgeId("sim-${from.value}-${to.value}"), from, to, MemoryRelationKind.SimilarTo, 0.95f, 5L) }
        }
        return MemoryStoreMutation(
            episodesToAdd = episodes,
            nodesToAdd = nodes,
            edgesToAdd = edges,
            queueUpserts = episodes.mapIndexed { index, episode ->
                MemoryQueueEntry(MemoryQueueId("q-${index + 1}"), index + 1L, episode.id, stage = MemoryConsolidationStage.Condensation, createdAtEpochMillis = 1L)
            },
        )
    }

    /** No clerk is asked for a bridge fold: the wording is the engine's own. */
    private object NoClerk : MemoryManagerAgent {
        override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch = error("no clerk is asked for a bridge fold")
    }

    private suspend fun consolidate(store: MemoryStore): MemorySnapshot {
        val specs = listOf(Spec("a", orders, 1L), Spec("b", orders.replace("Postgres", "MySQL"), 2L), Spec("m", bridge, 5L))
        assertTrue(store.commit(store.read().revision, mutation(specs)))
        val consolidator = MemoryConsolidator(store, NoClerk, MemoryConsolidationPolicy(maxSimilarPerKind = MemoryConsolidationPolicy().maxSimilarPerKind + (MemoryNodeKind.Context to 2)))
        repeat(80) {
            val result = consolidator.processNext(10L)
            if (result is MemoryConsolidationResult.Idle) return store.read()
            assertTrue(result !is MemoryConsolidationResult.Failed, "consolidation failed: $result")
        }
        error("consolidation did not finish")
    }

    private fun MemorySnapshot.shape(): Triple<Set<Pair<String, String>>, Set<List<String>>, Boolean> = Triple(
        nodes.map { it.id.value to it.text }.toSet(),
        edges.map { listOf(it.id.value, it.relation.name, it.from.value, it.to.value) }.toSet(),
        queue.all { it.status == MemoryQueueStatus.Complete },
    )

    @Test
    fun aBankWithAFileAndAStoreWithoutOneConsolidateToTheSameMemories() = runBlocking<Unit> {
        NativeCore.require()
        val file = File.createTempFile("aive-native-consolidator", ".db").apply { delete(); deleteOnExit() }
        val rustBank = desktopMemoryBank(file)
        try {
            assertTrue(rustBank.bankFilePath != null, "a Rust-owned bank is a file")
            val native = consolidate(rustBank).shape()
            val mirrored = consolidate(InMemoryMemoryStore()).shape()
            assertTrue(native.first.any { it.first.startsWith("bridge:") }, "the bridge fold was made")
            assertEquals(mirrored, native)
        } finally {
            rustBank.close()
        }
    }
}

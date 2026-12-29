package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The variant register and divergence markers. What counts as a contrast is tested in Rust (`consolidate/contrast.rs`). */
class MemoryContrastRegisterTest {
    // ---- engine: register, divergence ---------------------------------------------

    @Test
    fun aContrastIsRegisteredAndMarkedAndNothingIsRanked() = runBlocking<Unit> {
        val store = store(
            "c-1" to "I chose Postgres for the database.",
            "c-2" to "I chose MySQL for the database.",
            "c-3" to "I chose Postgres for the database.",
        )
        drain(MemoryConsolidator(store, noClerk, policy))

        val snapshot = store.read()
        val divergences = snapshot.edges.filter { it.relation == MemoryRelationKind.Diverges }.map { "${it.from.value}|${it.to.value}" }.toSet()
        assertTrue(divergences.containsAll(setOf("c-1|c-2", "c-2|c-3")), "$divergences")

        val frame = snapshot.nodes.single { it.kind == MemoryNodeKind.Frame && it.text == "I chose _ for the database" }
        val variantNodes = snapshot.edges.filter { it.relation == MemoryRelationKind.VariantOf && it.to == frame.id }
            .map { edge -> snapshot.nodes.single { it.id == edge.from } }
        assertTrue(variantNodes.map { it.text }.containsAll(listOf("Postgres", "MySQL")))
        fun attestations(filler: String) = snapshot.edges.filter { edge ->
            edge.relation == MemoryRelationKind.Attests && edge.to == variantNodes.single { it.text == filler }.id
        }
        assertTrue(attestations("Postgres").map { it.from.value }.containsAll(listOf("c-1", "c-3")))
        val mysql = attestations("MySQL").single { it.from.value == "c-2" }
        assertEquals("2", mysql.metadata["recordedAt"])
        assertEquals("I chose", mysql.metadata["subject"])
        assertEquals("session-e-c-2", mysql.metadata["sessions"])
        assertEquals("project", mysql.metadata["projectId"])
        assertEquals("e-c-2", mysql.metadata["sourceEpisodeIds"])
        // Nothing is ranked or hidden: all three are still recalled.
        val recalled = NativeBackedMemoryTool(store).grip(MemoryQuery("database", resolution = MemoryResolution.Context)).hits.map { it.node.id.value }
        assertTrue(recalled.containsAll(listOf("c-1", "c-2", "c-3")), "$recalled")
    }

    @Test
    fun registerIsAddOnlyAndIdempotent() = runBlocking<Unit> {
        val store = store("c-1" to "The release ships on Tuesday 2026-05-04.", "c-2" to "The release ships on Friday 2026-05-07.")
        val snapshot = store.read()
        val first = store.nativeContrast(MemoryEpisodeId("e-c-1"), 10L)
        assertTrue(store.commit(snapshot.revision, first))
        val again = store.nativeContrast(MemoryEpisodeId("e-c-2"), 11L)
        assertTrue(again.nodesToAdd.isEmpty() && again.edgesToAdd.isEmpty())
        val after = store.read()
        val attestation = after.edges.single { it.relation == MemoryRelationKind.Attests && it.metadata.containsKey("eventAt") && it.from.value == "c-1" }
        assertEquals("2026-05-04", attestation.metadata["eventAt"])
    }

    @Test
    fun recallReturnsDivergentPartnersTogether() = runBlocking<Unit> {
        val store = store("c-1" to "I chose Postgres for the database.", "c-2" to "I chose MySQL for the database.")
        val snapshot = store.read()
        val register = store.nativeContrast(MemoryEpisodeId("e-c-1"), 10L)
        assertTrue(store.commit(snapshot.revision, register))
        val tool = NativeBackedMemoryTool(store)

        // Default query: divergence surfacing is on.
        val hit = tool.grip(MemoryQuery("Postgres database", resolution = MemoryResolution.Context)).hits.single { it.node.id.value == "c-1" }
        assertEquals(listOf("c-2"), hit.conflicts.map { it.id.value })
    }

    // ---- clerks ------------------------------------------------------------------------------

    @Test
    fun modelDecodersRefuseEngineOwnedRelations() = runBlocking<Unit> {
        val packet = MemoryWorkPacket(
            queueId = MemoryQueueId("q"),
            episodeId = MemoryEpisodeId("e"),
            stage = MemoryConsolidationStage.Summaries,
            packetKey = "s0",
            items = listOf(
                MemoryWorkItem("n1", "node:Context", "one"),
                MemoryWorkItem("n2", "node:Context", "two"),
            ),
            instruction = "summarize",
        )
        listOf("ConsolidatedFrom", "Diverges").forEach { relation ->
            val agent = StructuredMemoryMicroAgent(
                role = MemoryMicroAgentRole.SummarySynthesizer,
                model = MemoryMicroAgentModelSpec("portable-memory"),
                runtime = FixedRuntime("""{"links":[{"from":"n1","to":"n2","relation":"$relation"}]}"""),
                nowEpochMillis = { 1L },
            )
            assertFailsWith<IllegalArgumentException>(relation) { agent.process(packet) }
        }
        assertFalse(MemoryRelationKind.ConsolidatedFrom in MODEL_WRITABLE_RELATIONS)
    }

    // ---- helpers -------------------------------------------------------------------------------

    private val policy = MemoryConsolidationPolicy()

    /** One Context node per pair, each from its own episode in one project, chained by SimilarTo; queued at Consolidation. */
    private suspend fun store(vararg texts: Pair<String, String>): MemoryStore {
        val episodes = texts.map { (id, _) ->
            MemoryEpisode(
                id = MemoryEpisodeId("e-$id"),
                sourceSessionId = "session-e-$id",
                projectId = "project",
                userPrompt = "prompt",
                chunks = emptyList(),
                createdAtEpochMillis = 1L,
            )
        }
        val nodes = texts.mapIndexed { index, (id, text) ->
            MemoryNode(MemoryNodeId(id), MemoryNodeKind.Context, text, sourceEpisodeIds = setOf(MemoryEpisodeId("e-$id")), createdAtEpochMillis = index + 1L)
        }
        val edges = nodes.flatMapIndexed { i, a ->
            nodes.drop(i + 1).map { b -> MemoryEdge(MemoryEdgeId("sim-${a.id.value}-${b.id.value}"), a.id, b.id, MemoryRelationKind.SimilarTo, 0.95f, 5L) }
        }
        return rustMemoryStore().apply {
            commit(
                0,
                MemoryStoreMutation(
                    episodesToAdd = episodes,
                    nodesToAdd = nodes,
                    edgesToAdd = edges,
                    queueUpserts = episodes.mapIndexed { index, episode ->
                        MemoryQueueEntry(MemoryQueueId("q-$index"), index + 1L, episode.id, stage = MemoryConsolidationStage.Consolidation, createdAtEpochMillis = 1L)
                    },
                ),
            )
        }
    }

    private val noClerk = object : MemoryManagerAgent {
        override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch = error("consolidation asks no clerk")
    }

    private suspend fun drain(consolidator: MemoryConsolidator) {
        repeat(50) { if (consolidator.processNext(10L) is MemoryConsolidationResult.Idle) return }
        error("consolidation did not finish")
    }

    private class FixedRuntime(private val answer: String) : MemoryGenerativeInferenceRuntime {
        override val platform = MemoryMicroAgentPlatform.entries.first()
        override val computePreference = MemoryComputePreference.AUTO
        override val capabilityDetector = object : HardwareCapabilityDetector {
            override suspend fun discover(): List<MemoryComputeDevice> = listOf(
                MemoryComputeDevice("CPUExecutionProvider", "CPU", MemoryComputeDeviceType.CPU),
            )
        }

        override suspend fun isAvailable(model: MemoryMicroAgentModelSpec, artifact: MemoryMicroAgentArtifact) = true

        override suspend fun generate(request: MemoryGenerativeInferenceRequest) = MemoryGenerativeInferenceResult(answer)
    }
}

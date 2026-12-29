package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class MemoryAssociationIntegrationTest {
    @Test
    fun unequalIndependentEvidenceUsesComplementaryExponentialCurve() {
        val combined = accumulateAssociationStrength(listOf(0.40f, 0.60f))

        // 1 - ((1 - .40) * (1 - .60)) = .76. This is reinforcement with diminishing returns,
        // not linear addition and not hard doubling.
        assertClose(0.76f, combined)
    }

    @Test
    fun aNewerLinkAddsToAnOlderOneAndNeverReplacesIt() = runBlocking {
        val episode = MemoryEpisode(
            id = MemoryEpisodeId("evidence"),
            sourceSessionId = "session",
            projectId = "project",
            userPrompt = "remember evidence",
            chunks = emptyList(),
            createdAtEpochMillis = 1L,
        )
        val seed = node("seed", MemoryNodeKind.Phrase, "older seed", episode.id)
        val target = node("target", MemoryNodeKind.Summary, "newer target", episode.id)
        val latest = mapOf("evidenceFamily" to "temporal-co-bucket", "evidencePolicy" to "latest")
        val store = rustMemoryStore(
            MemorySnapshot(
                episodes = listOf(episode),
                nodes = listOf(seed, target),
                edges = listOf(
                    association("older", seed.id, target.id, 0.50f, createdAt = 10L, metadata = latest),
                    association("newer", seed.id, target.id, 0.50f, createdAt = 20L, metadata = latest),
                ),
            ),
        )

        val hit = NativeBackedMemoryTool(store).expand(seed.id, MemoryResolution.Summary, maxResults = 1).single()

        assertClose(weightedTraversalScore(0.75f, 1), hit.score)
        assertClose(0.75f, accumulateAssociationEvidence(store.read().edges))
    }

    private fun node(
        id: String,
        kind: MemoryNodeKind,
        text: String,
        episodeId: MemoryEpisodeId,
    ) = MemoryNode(
        id = MemoryNodeId(id),
        kind = kind,
        text = text,
        sourceEpisodeIds = setOf(episodeId),
        createdAtEpochMillis = 2L,
    )

    private fun association(
        id: String,
        from: MemoryNodeId,
        to: MemoryNodeId,
        weight: Float,
        createdAt: Long = 3L,
        metadata: Map<String, String> = emptyMap(),
    ) = MemoryEdge(
        id = MemoryEdgeId(id),
        from = from,
        to = to,
        relation = MemoryRelationKind.AssociatedWith,
        weight = weight,
        createdAtEpochMillis = createdAt,
        metadata = metadata,
    )

    private fun assertClose(expected: Float, actual: Float, tolerance: Float = 0.0001f) {
        assertTrue(abs(expected - actual) <= tolerance, "Expected $expected, got $actual")
    }
}

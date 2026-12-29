package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun temporalRebucketingReplacesItsOwnEvidenceButStillCombinesWithIndependentSupport() = runBlocking {
        val episode = MemoryEpisode(
            id = MemoryEpisodeId("temporal-evidence"),
            sourceSessionId = "session",
            projectId = "project",
            userPrompt = "remember temporal evidence",
            chunks = emptyList(),
            createdAtEpochMillis = 1L,
        )
        val seed = node("temporal-seed", MemoryNodeKind.NounTag, "temporal seed", episode.id)
        val target = node("temporal-target", MemoryNodeKind.Summary, "temporal target", episode.id)

        fun temporalEdge(id: String, basis: String, weight: Float, createdAt: Long) = MemoryEdge(
            id = MemoryEdgeId(id),
            from = seed.id,
            to = target.id,
            relation = MemoryRelationKind.AssociatedWith,
            weight = weight,
            createdAtEpochMillis = createdAt,
            metadata = mapOf(
                "basis" to basis,
                "deterministic" to "true",
                "evidenceFamily" to "temporal-co-bucket",
                "evidencePolicy" to "latest",
            ),
        )

        val rebucketedStore = rustMemoryStore(
            MemorySnapshot(
                episodes = listOf(episode),
                nodes = listOf(seed, target),
                edges = listOf(
                    temporalEdge("fine", "temporal:FifteenMinutes", 0.88f, 10L),
                    temporalEdge("coarse", "temporal:Week", 0.50f, 20L),
                ),
            ),
        )

        val rebucketedHit = NativeBackedMemoryTool(rebucketedStore)
            .expand(seed.id, MemoryResolution.Summary, maxResults = 1)
            .single()

        // The week edge is the newer representation of the same temporal fact. It replaces the old
        // fine-grained representation instead of reinforcing it to 0.94.
        assertClose(weightedTraversalScore(0.50f, 1), rebucketedHit.score)

        val reinforcedStore = rustMemoryStore(
            rebucketedStore.read().copy(
                edges = rebucketedStore.read().edges + association(
                    id = "independent",
                    from = seed.id,
                    to = target.id,
                    weight = 0.50f,
                    createdAt = 30L,
                    metadata = mapOf("basis" to "scope:independent"),
                ),
            ),
        )

        val reinforcedHit = NativeBackedMemoryTool(reinforcedStore)
            .expand(seed.id, MemoryResolution.Summary, maxResults = 1)
            .single()

        // The current temporal 0.50 and a genuinely independent 0.50 fact do reinforce: 0.75.
        assertClose(weightedTraversalScore(0.75f, 1), reinforcedHit.score)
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

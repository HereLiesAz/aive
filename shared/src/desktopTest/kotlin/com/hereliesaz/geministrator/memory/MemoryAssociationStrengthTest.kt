package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemoryAssociationStrengthTest {
    @Test
    fun repeatedEvidenceUsesSaturatingExponentialAccumulation() {
        val one = accumulateAssociationStrength(listOf(0.50f))
        val two = accumulateAssociationStrength(listOf(0.50f, 0.50f))
        val three = accumulateAssociationStrength(listOf(0.50f, 0.50f, 0.50f))
        val four = accumulateAssociationStrength(listOf(0.50f, 0.50f, 0.50f, 0.50f))
        val twenty = accumulateAssociationStrength(List(20) { 0.50f })

        assertClose(0.50f, one)
        assertClose(0.75f, two)
        assertClose(0.875f, three)
        assertClose(0.9375f, four)
        assertTrue(two - one > three - two)
        assertTrue(three - two > four - three)
        assertTrue(twenty > four)
        assertTrue(twenty < 1f)
    }

    @Test
    fun gripTraversalPreservesWeakAndStrongEdgeWeights() = runBlocking {
        val episode = episode("weighted", "project")
        val seed = node("seed", MemoryNodeKind.NounTag, "router", episode.id)
        val strong = node("strong", MemoryNodeKind.Summary, "strong relationship", episode.id)
        val weak = node("weak", MemoryNodeKind.Summary, "weak relationship", episode.id)
        val store = rustMemoryStore(
            MemorySnapshot(
                episodes = listOf(episode),
                nodes = listOf(seed, strong, weak),
                edges = listOf(
                    edge("strong-edge", seed.id, strong.id, 1f),
                    edge("weak-edge", seed.id, weak.id, 0.50f),
                ),
            ),
        )

        val hits = NativeBackedMemoryTool(store).expand(seed.id, MemoryResolution.Summary, maxResults = 2)

        assertEquals(listOf(strong.id, weak.id), hits.map { it.node.id })
        assertTrue(hits[0].score > hits[1].score)
        assertClose(weightedTraversalScore(1f, 1), hits[0].score)
        assertClose(weightedTraversalScore(0.50f, 1), hits[1].score)
    }

    @Test
    fun parallelAssociationsAccumulateBeforeTraversal() = runBlocking {
        val episode = episode("parallel", "project")
        val seed = node("seed", MemoryNodeKind.NounTag, "wasm", episode.id)
        val target = node("target", MemoryNodeKind.Summary, "verification result", episode.id)
        val store = rustMemoryStore(
            MemorySnapshot(
                episodes = listOf(episode),
                nodes = listOf(seed, target),
                edges = listOf(
                    edge("parallel-one", seed.id, target.id, 0.50f),
                    edge("parallel-two", seed.id, target.id, 0.50f),
                ),
            ),
        )

        val hit = NativeBackedMemoryTool(store)
            .expand(seed.id, MemoryResolution.Summary, maxResults = 1)
            .single()

        assertClose(weightedTraversalScore(0.75f, 1), hit.score)
    }

    private fun episode(id: String, projectId: String) = MemoryEpisode(
        id = MemoryEpisodeId(id),
        sourceSessionId = "session-$id",
        projectId = projectId,
        userPrompt = "prompt-$id",
        chunks = emptyList(),
        createdAtEpochMillis = 1L,
    )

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

    private fun edge(
        id: String,
        from: MemoryNodeId,
        to: MemoryNodeId,
        weight: Float,
    ) = MemoryEdge(
        id = MemoryEdgeId(id),
        from = from,
        to = to,
        relation = MemoryRelationKind.AssociatedWith,
        weight = weight,
        createdAtEpochMillis = 3L,
    )

    private fun assertClose(expected: Float, actual: Float, tolerance: Float = 0.0001f) {
        assertTrue(abs(expected - actual) <= tolerance, "Expected $expected, got $actual")
    }
}

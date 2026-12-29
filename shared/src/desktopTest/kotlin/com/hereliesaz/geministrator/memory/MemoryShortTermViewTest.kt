package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Consolidation works on the workflow's own bank; the ancestors (long-term memory) are read by key, never merged in. */
class MemoryShortTermViewTest {
    private fun node(id: String, episode: String) = MemoryNode(
        MemoryNodeId(id), MemoryNodeKind.Phrase, "text of $id", sourceEpisodeIds = setOf(MemoryEpisodeId(episode)), createdAtEpochMillis = 1L,
    )

    private fun episode(id: String, workflow: String) = MemoryEpisode(
        id = MemoryEpisodeId(id), sourceSessionId = "s-$id", workflowRunId = workflow, userPrompt = id, chunks = emptyList(), createdAtEpochMillis = 1L,
    )

    private fun edge(id: String, from: String, to: String) =
        MemoryEdge(MemoryEdgeId(id), MemoryNodeId(from), MemoryNodeId(to), MemoryRelationKind.AssociatedWith, createdAtEpochMillis = 1L)

    private fun lineage(): Pair<LineageMemoryStore, MemoryStore> {
        val ancestor = rustMemoryStore(MemorySnapshot(episodes = listOf(episode("old-e", "past")), nodes = listOf(node("old", "old-e"))))
        val own = rustMemoryStore(MemorySnapshot(episodes = listOf(episode("new-e", "now")), nodes = listOf(node("new", "new-e"))), allowExternalReferences = true)
        return LineageMemoryStore("now", own) { listOf(ancestor) } to own
    }

    @Test
    fun theShortTermViewHoldsOnlyTheOwnBank() = runTest {
        val (store, _) = lineage()
        assertEquals(listOf("new"), ShortTermView(store).read().nodes.map { it.id.value })
        assertEquals(setOf("new", "old"), store.read().nodes.map { it.id.value }.toSet())
    }

    @Test
    fun itsKeyedReadsAreTheOwnBanksAndOnlyMemoriesAndLinksReachAnAncestor() = runTest {
        val (store, _) = lineage()
        val view = ShortTermView(store)
        assertEquals(listOf("new-e"), view.episodeIds().map { it.value })
        assertEquals(listOf("new-e"), view.episodesByIds(listOf(MemoryEpisodeId("new-e"), MemoryEpisodeId("old-e"))).map { it.id.value })
        assertEquals(emptyList(), view.nodesInEpisode(MemoryEpisodeId("old-e"), setOf(MemoryNodeKind.Phrase)))
        assertEquals(setOf("new", "old"), view.nodesByIds(listOf(MemoryNodeId("new"), MemoryNodeId("old"))).mapTo(hashSetOf()) { it.id.value })
        assertEquals(2, store.episodeIds().size)
    }

    @Test
    fun anEdgeMayCiteAnAncestorsMemoryAfterItIsLookedUpByKey() = runTest {
        val (store, own) = lineage()
        val view = ShortTermView(store)
        assertTrue(view.commit(view.read().revision, MemoryStoreMutation(edgesToAdd = listOf(edge("e1", "new", "old")))))
        assertEquals(listOf("e1"), own.read().edges.map { it.id.value })
    }

    @Test
    fun anEdgeCitingAMemoryNoBankHoldsIsRefused() = runTest {
        val (store, own) = lineage()
        val view = ShortTermView(store)
        assertFailsWith<IllegalArgumentException> {
            view.commit(view.read().revision, MemoryStoreMutation(edgesToAdd = listOf(edge("e2", "new", "nowhere"))))
        }
        assertEquals(emptyList(), own.read().edges)
    }
}

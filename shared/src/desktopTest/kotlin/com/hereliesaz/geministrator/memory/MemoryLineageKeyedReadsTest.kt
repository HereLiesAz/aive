package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A lineage view reads its banks by key: a commit through it reads only the records it names (docs/architecture/BOUNDED_MEMORY.md). */
class MemoryLineageKeyedReadsTest {
    /** A bank that must never be read whole. */
    private class NeverWhole(private val inner: MemoryStore) : MemoryStore by inner {
        override suspend fun read(): MemorySnapshot = error("the bank was read whole")
    }

    private fun node(id: String, text: String = id) = MemoryNode(MemoryNodeId(id), MemoryNodeKind.Phrase, text, createdAtEpochMillis = 1L)

    @Test
    fun aCommitThroughALineageViewReadsOnlyWhatItNames() = runTest {
        val parentInner = rustMemoryStore(allowExternalReferences = true)
        val parentEpisode = MemoryEpisode(MemoryEpisodeId("pe"), "parent-session", workflowRunId = "parent", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        assertTrue(parentInner.commit(0, MemoryStoreMutation(episodesToAdd = listOf(parentEpisode), nodesToAdd = listOf(node("p")))))
        val ownInner = rustMemoryStore(allowExternalReferences = true)
        val view = LineageMemoryStore("w", NeverWhole(ownInner)) { listOf(parentInner) }

        val episode = MemoryEpisode(MemoryEpisodeId("e"), "own-session", userPrompt = "q", chunks = emptyList(), createdAtEpochMillis = 2L)
        val written = MemoryStoreMutation(
            episodesToAdd = listOf(episode),
            nodesToAdd = listOf(MemoryNode(MemoryNodeId("m"), MemoryNodeKind.Phrase, "m", sourceEpisodeIds = setOf(episode.id), createdAtEpochMillis = 2L)),
            edgesToAdd = listOf(MemoryEdge(MemoryEdgeId("x"), MemoryNodeId("m"), MemoryNodeId("p"), MemoryRelationKind.AssociatedWith, createdAtEpochMillis = 2L)),
            queueUpserts = listOf(MemoryQueueEntry(MemoryQueueId("q"), 1L, episode.id, createdAtEpochMillis = 2L)),
        )
        assertFalse(view.commit(7, written), "a stale revision is refused")
        assertTrue(view.commit(0, written))
        val held = ownInner.read()
        val memory = held.nodes.single()
        assertEquals("w", memory.metadata[PRODUCED_BY_WORKFLOW], "the memory is stamped with its workflow")
        assertEquals("own-session", memory.metadata[PRODUCED_BY_SESSION], "and with the session of its one source episode, read by key")
        assertEquals("w", held.episodes.single().workflowRunId)
        assertEquals(1, held.edges.size, "the link to the ancestor's memory was accepted")

        // The same rules as ever.
        assertFailsWith<IllegalArgumentException>("a queue entry for an ancestor's episode") {
            view.commit(1, MemoryStoreMutation(queueUpserts = listOf(MemoryQueueEntry(MemoryQueueId("qp"), 2L, parentEpisode.id, createdAtEpochMillis = 3L))))
        }
        assertFailsWith<IllegalArgumentException>("a link to a memory no bank holds") {
            view.commit(1, MemoryStoreMutation(edgesToAdd = listOf(MemoryEdge(MemoryEdgeId("y"), MemoryNodeId("m"), MemoryNodeId("ghost"), MemoryRelationKind.AssociatedWith, createdAtEpochMillis = 3L))))
        }
        assertFailsWith<IllegalArgumentException>("an id the bank already holds") {
            view.commit(1, MemoryStoreMutation(nodesToAdd = listOf(node("m"))))
        }
        assertFailsWith<MemoryCrossBankException>("an episode of another workflow") {
            view.commit(1, MemoryStoreMutation(episodesToAdd = listOf(episode.copy(id = MemoryEpisodeId("f"), workflowRunId = "other"))))
        }
        assertEquals(1L, ownInner.read().revision, "nothing refused reached the bank")
    }

    @Test
    fun aLineageViewsRevisionQueueAndEpisodeIdsAreTheOnesTheMergedViewHas() = runTest {
        val parent = rustMemoryStore(allowExternalReferences = true)
        val own = rustMemoryStore(allowExternalReferences = true)
        val pe = MemoryEpisode(MemoryEpisodeId("pe"), "ps", workflowRunId = "parent", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        val oe = MemoryEpisode(MemoryEpisodeId("oe"), "os", workflowRunId = "w", userPrompt = "o", chunks = emptyList(), createdAtEpochMillis = 2L)
        assertTrue(parent.commit(0, MemoryStoreMutation(episodesToAdd = listOf(pe), nodesToAdd = listOf(node("p")))))
        assertTrue(own.commit(0, MemoryStoreMutation(episodesToAdd = listOf(oe), queueUpserts = listOf(MemoryQueueEntry(MemoryQueueId("q"), 1L, oe.id, createdAtEpochMillis = 2L)))))
        val view = LineageMemoryStore("w", own) { listOf(parent) }
        val merged = view.read()
        assertEquals(merged.revision, view.revision())
        assertEquals(merged.episodes.map { it.id }, view.episodeIds())
        assertEquals(merged.queue.filter { it.status == MemoryQueueStatus.Pending }, view.queueEntries(MemoryQueueStatus.Pending))
        assertEquals(merged.nodes.firstOrNull()?.id, view.firstNodeId())
        assertEquals(merged.episodes.filter { it.sourceSessionId == "ps" }, view.episodesBySource("ps"))
    }
}

package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Remembering is part of the memory: a session that had memories delivered into it saved the recollection, and once the session is
 * consolidated the engine links what it produced to what it recalled, and memories recalled together to each other
 * (docs/architecture/RECONSOLIDATION.md).
 */
class MemoryRecollectionLinkerTest {
    private fun node(id: String, at: Long, from: Set<MemoryEpisodeId> = emptySet(), salience: Float = .5f, kind: MemoryNodeKind = MemoryNodeKind.Context) =
        MemoryNode(MemoryNodeId(id), kind, "Memory $id says the cache is warm.", sourceEpisodeIds = from, salience = salience, createdAtEpochMillis = at)

    /** An episode of one session that recalled [recalled] (its recollection chunk), with its queue entry [status]. */
    private fun session(n: Int, recalled: List<String>, status: MemoryQueueStatus = MemoryQueueStatus.Complete): Pair<MemoryEpisode, MemoryQueueEntry> {
        val id = MemoryEpisodeId("s$n")
        val episode = MemoryEpisode(
            id = id, sourceSessionId = "session-$n", userPrompt = "prompt $n",
            chunks = listOf(
                MemorySourceChunk(MemoryChunkId("s$n:0"), id, 0, MemorySourceKind.Message, "Agent thinking", "thinking $n"),
                MemorySourceChunk(MemoryChunkId("s$n:1"), id, 1, MemorySourceKind.Message, RECOLLECTION_LABEL, "- recalled", recalled = recalled),
            ),
            createdAtEpochMillis = n.toLong(),
        )
        return episode to MemoryQueueEntry(MemoryQueueId("q$n"), n.toLong(), id, status = status, createdAtEpochMillis = n.toLong())
    }

    private suspend fun add(store: InMemoryMemoryStore, sessions: List<Pair<MemoryEpisode, MemoryQueueEntry>>, nodes: List<MemoryNode> = emptyList()) {
        check(store.commit(store.read().revision, MemoryStoreMutation(
            episodesToAdd = sessions.map { it.first }, queueUpserts = sessions.map { it.second }, nodesToAdd = nodes,
        )))
    }

    @Test
    fun aConsolidatedSessionIsLinkedToWhatItRecalledThroughItsStrongestMemories() = runBlocking {
        val store = InMemoryMemoryStore()
        val s = session(1, listOf("old1", "old2"))
        val from = setOf(s.first.id)
        add(store, listOf(s), listOf(
            node("old1", 1L), node("old2", 1L),
            node("a", 2L, from, salience = .9f), node("b", 2L, from, salience = .8f), node("c", 2L, from, salience = .7f), node("d", 2L, from, salience = .1f),
            node("tag", 2L, from, salience = 1f, kind = MemoryNodeKind.NounTag),
        ))
        val linker = MemoryRecollectionLinker(store)
        assertEquals(6, linker.refresh(10L), "the three strongest of the session's memories each link to both recalled memories")

        val recalled = store.read().edges.filter { it.relation == MemoryRelationKind.Recalled }
        assertEquals(setOf("a", "b", "c"), recalled.map { it.from.value }.toSet(), "a tag is not a recalling memory, and the weakest is left out")
        assertEquals(setOf("old1", "old2"), recalled.map { it.to.value }.toSet())
        assertEquals(0, linker.refresh(11L), "running again writes nothing twice")
        assertEquals(0, MemoryRecollectionLinker(store).refresh(12L), "nor does a fresh linker after a restart")
    }

    @Test
    fun aBudgetBoundsTheEdgesWrittenAndTheRestComeOnTheNextPass() = runBlocking {
        val store = InMemoryMemoryStore()
        val s = session(1, listOf("old1", "old2"))
        val from = setOf(s.first.id)
        add(store, listOf(s), listOf(
            node("old1", 1L), node("old2", 1L),
            node("a", 2L, from, salience = .9f), node("b", 2L, from, salience = .8f), node("c", 2L, from, salience = .7f),
        ))
        val linker = MemoryRecollectionLinker(store)
        assertEquals(0, linker.refresh(10L, maxEdges = 0), "a pass with no budget does nothing")
        assertEquals(0, store.read().edges.size)
        assertEquals(2, linker.refresh(10L, maxEdges = 2))
        assertEquals(2, store.read().edges.size)
        assertEquals(4, linker.refresh(11L), "the remainder is found, and nothing is written twice")
        assertEquals(6, store.read().edges.size)
    }

    @Test
    fun aSessionStillBeingConsolidatedWaitsAndIsLinkedWhenItCompletes() = runBlocking {
        val store = InMemoryMemoryStore()
        val s = session(1, listOf("old1"), MemoryQueueStatus.Pending)
        add(store, listOf(s), listOf(node("old1", 1L), node("a", 2L, setOf(s.first.id))))
        val linker = MemoryRecollectionLinker(store)
        assertEquals(0, linker.refresh(10L))

        check(store.commit(store.read().revision, MemoryStoreMutation(queueUpserts = listOf(s.second.copy(status = MemoryQueueStatus.Complete)))))
        assertEquals(1, linker.refresh(11L))
        assertTrue(store.read().edges.any { it.relation == MemoryRelationKind.Recalled && it.from.value == "a" && it.to.value == "old1" })
    }

    @Test
    fun memoriesRecalledTogetherAgainAndAgainGetLinkedAndNothingElseChanges() = runBlocking {
        val store = InMemoryMemoryStore()
        val nodes = listOf(node("x", 1L), node("y", 1L), node("z", 1L))
        add(store, emptyList(), nodes)
        val linker = MemoryRecollectionLinker(store)
        var written = 0
        for (n in 1..14) {
            add(store, listOf(session(n, listOf("x", "y", "z"))))
            written += linker.refresh(100L + n)
        }
        val links = store.read().edges.filter { it.relation == MemoryRelationKind.AssociatedWith }
        // Three pairs, each linked on the 3rd, 6th, 9th and 12th time together, and no more than four.
        assertEquals(3 * MemoryRecollectionLinker.MAX_LINKS, links.size, "links stop at the cap: ${links.map { it.id.value }}")
        assertEquals(nodes, store.read().nodes, "nodes are untouched")
        val strength = accumulateAssociationEvidence(links.filter { it.from.value == "x" && it.to.value == "y" })
        assertTrue(strength > .7f && strength < .8f, "independent links accumulate: $strength")
        assertEquals(links.size, written, "no recalled-by-session links here: nothing consolidated produced a memory")
    }

    @Test
    fun theCountsComeFromWhatIsStoredSoARestartDoesNotResetThem() = runBlocking {
        val store = InMemoryMemoryStore()
        add(store, emptyList(), listOf(node("x", 1L), node("y", 1L)))
        for (n in 1..2) add(store, listOf(session(n, listOf("x", "y"))))
        assertEquals(0, MemoryRecollectionLinker(store).refresh(10L), "two together is not yet a link")

        add(store, listOf(session(3, listOf("x", "y"))))
        assertEquals(1, MemoryRecollectionLinker(store).refresh(11L), "a new linker counts all three from the stored recollections")
    }

    @Test
    fun aRecalledMemoryThatIsNotInThisBankIsLeftOut() = runBlocking {
        val store = InMemoryMemoryStore()
        val s = session(1, listOf("elsewhere"))
        add(store, listOf(s), listOf(node("a", 2L, setOf(s.first.id))))
        assertEquals(0, MemoryRecollectionLinker(store).refresh(10L))
    }
}

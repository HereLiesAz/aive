package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A bank is decoded once and held once, under the memory budget, however many readers want it (docs/architecture/BOUNDED_MEMORY.md): the
 * store keeps no copy of its own, a bank's [WorkflowBankStore.read] returns the budget's copy advanced by the rows written since, and a commit
 * through a lineage view reads only the records it names.
 */
class MemoryBankSnapshotHeldOnceTest {
    /** Counts how the bank is read; everything else is the inner store. */
    private class Spy(private val inner: MemoryStore) : MemoryStore by inner {
        var wholeReads = 0
        var tailReads = 0
        override suspend fun read(): MemorySnapshot { wholeReads++; return inner.read() }
        override suspend fun readSince(previous: MemorySnapshot): MemorySnapshot { tailReads++; return inner.readSince(previous) }
    }

    /** A bank that must never be read whole. */
    private class NeverWhole(private val inner: MemoryStore) : MemoryStore by inner {
        override suspend fun read(): MemorySnapshot = error("the bank was read whole")
    }

    private fun node(id: String, text: String = id) = MemoryNode(MemoryNodeId(id), MemoryNodeKind.Phrase, text, createdAtEpochMillis = 1L)

    private fun nodes(prefix: String, count: Int) = (0 until count).map { node("$prefix$it") }

    @Test
    fun aBanksReadIsHeldAndAdvancedByWhatWasWrittenSince() = runTest {
        val spy = Spy(rustMemoryStore(allowExternalReferences = true))
        val banks = MemoryBanks({ spy })
        val budget = BankSnapshotBudget(Long.MAX_VALUE)
        banks.snapshotBudget = budget
        val bank = banks.store("a")
        assertTrue(bank.commit(0, MemoryStoreMutation(nodesToAdd = nodes("n", 4))))
        val first = bank.read()
        assertSame(first, bank.read(), "the bank has not changed: the held copy is handed back")
        assertEquals(1, spy.wholeReads, "the bank was decoded once for any number of reads")
        assertTrue(bank.commit(first.revision, MemoryStoreMutation(nodesToAdd = nodes("m", 2))))
        val advanced = bank.read()
        assertEquals(1, spy.tailReads, "a changed bank is advanced by the rows added, not read whole again")
        assertEquals(1, spy.wholeReads)
        assertEquals(spy.read(), advanced, "the advanced copy equals the bank")
        assertEquals(6, advanced.nodes.size)
        assertEquals(1, budget.heldSnapshotCount())
    }

    @Test
    fun withoutABudgetEveryReadIsTheStoresOwn() = runTest {
        val spy = Spy(rustMemoryStore(allowExternalReferences = true))
        val bank = MemoryBanks({ spy }).store("a")
        bank.read()
        bank.read()
        assertEquals(2, spy.wholeReads)
        assertEquals(0, spy.tailReads)
    }

    @Test
    fun aBudgetKeepsTheNewestReadsAndDropsTheRestWithoutChangingWhatIsRead() = runTest {
        val stores = listOf("a", "b", "c").associateWith { rustMemoryStore(MemorySnapshot(nodes = nodes("$it-", 4)), allowExternalReferences = true) }
        val banks = rustMemoryBanks(stores)
        val oneBank = BankSnapshotBudget.snapshotSize(stores.getValue("a").read())
        val budget = BankSnapshotBudget(oneBank * 3 / 2)
        banks.snapshotBudget = budget
        for (id in listOf("a", "b", "c", "a")) {
            val read = banks.store(id).read()
            assertEquals(stores.getValue(id).read(), read)
            assertEquals(1, budget.heldSnapshotCount(), "past the budget only the bank just read is held (room for one and a half)")
            assertEquals(4L, budget.heldSnapshotMemories())
        }
    }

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

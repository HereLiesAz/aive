package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Banking and consolidating a chat read what they need by key; neither loads the bank (docs/architecture/BOUNDED_MEMORY.md). */
class MemoryKeyedConsolidationTest {
    private class NeverWhole(private val inner: MemoryStore) : MemoryStore by inner {
        override suspend fun read(): MemorySnapshot = error("the bank was read whole")
        override suspend fun readSince(previous: MemorySnapshot): MemorySnapshot = error("the bank was read whole")
    }

    private fun envelope(session: String, text: String) = MemorySessionEnvelope(
        sourceSessionId = session, userPrompt = text, parts = emptyList(), closedAtEpochMillis = 1L,
    )

    private fun request(text: String) = MemoryBankRequest(sourceSessionId = "s", text = text, bankedAtEpochMillis = 1L)

    @Test
    fun aChatIsBankedAndConsolidatedWithoutTheBankBeingReadWhole() = runTest {
        val bank = rustMemoryStore(allowExternalReferences = true)
        val layer = AgentMemoryLayer.createWithMicroAgents(NeverWhole(bank), ProgrammaticMemoryClerks.all { 1L })
        layer.queue.enqueueSession(envelope("a", "The kiln vent cracked at cone six."))
        layer.queue.enqueueBank(request("The glaze for the bowls is celadon."))
        var steps = 0
        while (layer.consolidateOne(10L) != MemoryConsolidationResult.Idle) check(++steps < 500) { "consolidation did not settle" }
        val made = bank.read()
        assertEquals(2, made.queue.size)
        assertTrue(made.queue.all { it.status == MemoryQueueStatus.Complete }, "${made.queue.map { it.lastError }}")
        assertTrue(made.nodes.any { it.kind == MemoryNodeKind.Context })
        assertEquals(emptyList(), layer.pendingEpisodes())
        assertEquals(made.episodes.mapTo(hashSetOf()) { it.id }, layer.temporalIndex().buckets.flatMapTo(hashSetOf()) { it.episodeIds })
    }

    @Test
    fun aChatBankedTwiceIsQueuedOnceAndMayBeMovedForward() = runTest {
        val bank = rustMemoryStore()
        val queue = MemoryConsolidationQueue(NeverWhole(bank))
        val first = queue.enqueueSession(envelope("a", "The kiln vent cracked."))
        assertEquals(1L, first.sequence)
        assertEquals(first, queue.enqueueSession(envelope("a", "The kiln vent cracked.")))
        val moved = queue.enqueueSession(envelope("a", "The kiln vent cracked."), MemoryQueuePriority.Next)
        assertEquals(first.copy(priority = MemoryQueuePriority.Next), moved)
        // Done, it is not queued again, and the next chat's number is after it.
        assertTrue(bank.commit(bank.revision(), MemoryStoreMutation(queueUpserts = listOf(moved.copy(status = MemoryQueueStatus.Complete)))))
        assertEquals(MemoryQueueStatus.Complete, queue.enqueueSession(envelope("a", "The kiln vent cracked.")).status)
        assertEquals(2L, queue.enqueueSession(envelope("b", "The glaze is celadon.")).sequence)
        assertEquals(2, bank.read().queue.size)
    }

    @Test
    fun aHistoryIsBankedOnlyIntoABankNothingWasWrittenTo() = runTest {
        val fresh = rustMemoryStore()
        val queue = MemoryConsolidationQueue(NeverWhole(fresh))
        assertTrue(queue.enqueueBankBatch(listOf(request("one"), request("two"))))
        assertEquals(listOf(1L, 2L), fresh.read().queue.map { it.sequence })
        assertFalse(queue.enqueueBankBatch(listOf(request("three"))))
        assertEquals(2, fresh.read().episodes.size)
    }
}

package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemoryBankIsolationTest {
    /** A bank whose database cannot be read. */
    private object UnreadableStore : MemoryStore {
        override suspend fun read(): MemorySnapshot = throw MemoryStoreCorruptionException("unreadable")
        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean = throw MemoryStoreCorruptionException("unreadable")
        override suspend fun replace(snapshot: MemorySnapshot) = throw MemoryStoreCorruptionException("unreadable")
        override suspend fun replaceIfRevision(expectedRevision: Long, snapshot: MemorySnapshot): Boolean =
            throw MemoryStoreCorruptionException("unreadable")
    }

    private class OpenCountingStore(
        private val key: String,
        private val opens: MutableMap<String, Int>,
        private val inner: MemoryStore = InMemoryMemoryStore(allowExternalReferences = true),
    ) : ClosableMemoryStore {
        init { opens[key] = (opens[key] ?: 0) + 1 }
        override fun close() {}
        override suspend fun read(): MemorySnapshot = inner.read()
        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean = inner.commit(expectedRevision, mutation)
        override suspend fun replace(snapshot: MemorySnapshot) = inner.replace(snapshot)
        override suspend fun replaceIfRevision(expectedRevision: Long, snapshot: MemorySnapshot): Boolean =
            inner.replaceIfRevision(expectedRevision, snapshot)
    }

    private fun controller(banks: MemoryBanks) = MemoryLayerController(
        banks = banks,
        settingsStore = MemoryLayerSettingsStore(MapSettings()),
        engineProvider = object : MemoryEngineProvider {},
        scope = CoroutineScope(Dispatchers.Unconfined),
        nowEpochMillis = { 1_000L },
        pause = {},
    )

    @Test
    fun anUnreadableBankDoesNotStopTheBanksAfterIt() = runBlocking {
        // "a-bad" sorts before "wf", so the old loop met it first and never reached "wf".
        val banks = MemoryBanks({ key -> if (key == "a-bad") UnreadableStore else InMemoryMemoryStore(allowExternalReferences = true) })
        banks.store("a-bad")
        val good = banks.store("wf")
        MemoryConsolidationQueue(good).enqueueSession(
            MemorySessionEnvelope("s1", workflowRunId = "wf", userPrompt = "Use SQLDelight.", parts = emptyList(), closedAtEpochMillis = 5L),
        )
        val controller = controller(banks)

        controller.drain()

        assertTrue(good.read().queue.all { it.status == MemoryQueueStatus.Complete }, "the readable bank was consolidated")
        assertEquals(setOf("a-bad"), controller.unreadableBanks.value)
        // One episode whose 15-character prompt is also kept as one 15-character chunk: 15 + 15 = 30.
        assertEquals(MemoryRawUsage(characters = 30, episodes = 1, purgedEpisodes = 0), controller.rawUsage.value)
    }

    @Test
    fun rawRetentionStillRunsWhenABankIsUnreadable() = runBlocking {
        val banks = MemoryBanks({ key -> if (key == "a-bad") UnreadableStore else InMemoryMemoryStore(allowExternalReferences = true) })
        banks.store("a-bad")
        banks.store("wf")
        val controller = controller(banks)
        // Nothing to purge; the point is that the pass completes instead of throwing at the first bank.
        assertEquals(emptyList(), controller.applyRawRetention())
        assertEquals(setOf("a-bad"), controller.unreadableBanks.value)
    }

    @Test
    fun anIdleBankIsNotReopenedByLaterDrainsAndPublishes() = runBlocking {
        val opens = mutableMapOf<String, Int>()
        val banks = MemoryBanks({ key -> OpenCountingStore(key, opens) }, maxOpen = 1)
        listOf("a", "b", "c").forEach { banks.store(it) }
        val controller = controller(banks)

        controller.drain()
        controller.drain()

        // "a" is the selected bank and is read for display on every publish; "b" and "c" are idle, so each was
        // opened once (to total it) and never again, though only one bank may stay open.
        assertEquals(1, opens["b"])
        assertEquals(1, opens["c"])
    }
}

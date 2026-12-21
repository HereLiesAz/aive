package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DeferredMemoryStoreTest {
    @Test
    fun callsWaitForTheStoreToOpenThenDelegate() = runTest {
        val opening = CompletableDeferred<MemoryStore>()
        val store = DeferredMemoryStore(opening)
        val read = async { store.read() }
        yield()
        assertFalse(read.isCompleted)

        val backing = rustMemoryStore()
        opening.complete(backing)

        assertEquals(0, read.await().revision)
        val episode = MemoryEpisode(MemoryEpisodeId("e"), "s", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        assertEquals(true, store.commit(0, MemoryStoreMutation(episodesToAdd = listOf(episode))))
        assertEquals(1, backing.read().revision)
        assertEquals(1, backing.read().episodes.size)
    }
}

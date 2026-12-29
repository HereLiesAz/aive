package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemoryBanksEvictionTest {
    private class CountingStore(private val inner: MemoryStore = rustMemoryStore(allowExternalReferences = true)) : ClosableMemoryStore {
        var closed = false
        override fun close() { closed = true }
        override suspend fun read(): MemorySnapshot = inner.read()
        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean = inner.commit(expectedRevision, mutation)
    }

    @Test
    fun idleBanksPastTheLimitAreClosedAndReopenedOnUse() = runBlocking {
        val opened = mutableListOf<CountingStore>()
        val banks = MemoryBanks({ CountingStore().also(opened::add) }, maxOpen = 2)
        val handles = listOf("a", "b", "c").map { banks.store(it) }
        handles.forEach { it.read() }
        assertEquals(3, opened.size)
        assertEquals(1, opened.count { it.closed })
        assertTrue(opened[0].closed, "the least recently used bank is the one closed")
        handles[0].read()
        assertEquals(4, opened.size, "a closed bank is reopened by its next use")
    }

    @Test
    fun aBankWithNoConnectionIsNeverDropped() = runBlocking {
        val banks = MemoryBanks({ rustMemoryStore(allowExternalReferences = true) }, maxOpen = 1)
        val a = banks.store("a")
        assertTrue(a.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(MemoryNode(MemoryNodeId("kept"), MemoryNodeKind.Context, "kept", createdAtEpochMillis = 1L)))))
        banks.store("b").read()
        banks.store("c").read()
        assertEquals(listOf("kept"), a.read().nodes.map { it.text }, "a new empty bank in its place would have nothing")
    }
}

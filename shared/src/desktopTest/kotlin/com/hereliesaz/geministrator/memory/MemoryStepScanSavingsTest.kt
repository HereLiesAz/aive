package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** A workflow with no ancestors reads its own bank as it is, instead of a copy made of the union. */
class MemoryStepScanSavingsTest {
    private fun node(id: String, at: Long) =
        MemoryNode(MemoryNodeId(id), MemoryNodeKind.Context, "Memory $id says the cache is warm and the build is green on every branch.", createdAtEpochMillis = at)

    @Test
    fun aWorkflowWithNoAncestorsReadsItsOwnBankAsItIs() = runBlocking {
        val own = rustMemoryStore()
        check(own.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(node("a", 1L)))))
        // A Rust bank decodes a new snapshot on each read, so what the view was handed is kept to compare with what it hands on.
        var handed: MemorySnapshot? = null
        val recording = object : MemoryStore by own {
            override suspend fun read(): MemorySnapshot = own.read().also { handed = it }
        }
        val read = LineageMemoryStore("w", recording) { emptyList() }.read()
        assertSame(handed, read)
    }

    @Test
    fun aWorkflowWithAnAncestorStillReadsTheUnion() = runBlocking {
        val parent = rustMemoryStore()
        check(parent.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(node("p", 1L)))))
        val own = rustMemoryStore()
        check(own.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(node("a", 2L)))))
        val lineage = LineageMemoryStore("w", own) { listOf(parent) }
        assertEquals(setOf("a", "p"), lineage.read().nodes.map { it.id.value }.toSet())
    }
}

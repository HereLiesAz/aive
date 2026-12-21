package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Consolidation runs a step per packet, and each step used to walk the whole bank for things that had not changed. These hold the
 * shortcuts to the same results as the walk: a new link still gets its summary, and a workflow with no ancestors reads its own bank.
 */
class MemoryStepScanSavingsTest {
    private fun node(id: String, at: Long) =
        MemoryNode(MemoryNodeId(id), MemoryNodeKind.Context, "Memory $id says the cache is warm and the build is green on every branch.", createdAtEpochMillis = at)

    private fun link(id: String, from: String, to: String, at: Long) =
        MemoryEdge(MemoryEdgeId(id), MemoryNodeId(from), MemoryNodeId(to), MemoryRelationKind.AssociatedWith, createdAtEpochMillis = at)

    @Test
    fun aLinkAddedAfterTheBankSettledStillGetsItsPairSummary() = runBlocking {
        val store = InMemoryMemoryStore()
        val layer = AgentMemoryLayer.createWithMicroAgents(store, ProgrammaticMemoryClerks.all { 1L })
        check(store.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(node("a", 1L), node("b", 2L)), edgesToAdd = listOf(link("e1", "a", "b", 3L)))))

        // Settle: the first link is summarized, then nothing is pending and the search stands down.
        var settled = 0
        while (layer.consolidateOne(11L) != MemoryConsolidationResult.Idle) settled += 1
        assertTrue(settled < 5, "the bank should settle quickly, took $settled steps")
        assertEquals(1, store.read().nodes.count { it.kind == MemoryNodeKind.PairSummary })

        // A new link after settling must be noticed even though the search stood down.
        val revision = store.read().revision
        check(store.commit(revision, MemoryStoreMutation(nodesToAdd = listOf(node("c", 4L)), edgesToAdd = listOf(link("e2", "b", "c", 5L)))))
        var seen = 0
        while (true) {
            val result = layer.consolidateOne(12L)
            if (result is MemoryConsolidationResult.PairSummaries) seen += result.count
            if (result == MemoryConsolidationResult.Idle) break
        }
        assertEquals(2, store.read().nodes.count { it.kind == MemoryNodeKind.PairSummary }, "the new link got no pair summary (summaries seen: $seen)")
    }

    @Test
    fun aWorkflowWithNoAncestorsReadsItsOwnBankAsItIs() = runBlocking {
        val own = InMemoryMemoryStore()
        check(own.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(node("a", 1L)))))
        val lineage = LineageMemoryStore("w", own) { emptyList() }
        assertSame(own.read(), lineage.read())
    }

    @Test
    fun aWorkflowWithAnAncestorStillReadsTheUnion() = runBlocking {
        val parent = InMemoryMemoryStore()
        check(parent.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(node("p", 1L)))))
        val own = InMemoryMemoryStore()
        check(own.commit(0L, MemoryStoreMutation(nodesToAdd = listOf(node("a", 2L)))))
        val lineage = LineageMemoryStore("w", own) { listOf(parent) }
        assertEquals(setOf("a", "p"), lineage.read().nodes.map { it.id.value }.toSet())
    }
}

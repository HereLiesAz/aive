package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A recall reads and tokenizes every memory of a bank to build its index: seconds, for a large one. A phone's log showed the main thread held for
 * 18 seconds inside it, so the index is built where [GraphMemoryTool.indexDispatcher] says (Dispatchers.Default), not on the caller.
 */
class MemoryRecallOffCallerThreadTest {
    private class Recording : CoroutineDispatcher() {
        var dispatched = 0
        override fun dispatch(context: CoroutineContext, block: Runnable) { dispatched++; block.run() }
    }

    private suspend fun toolWithOneMemory(): GraphMemoryTool {
        val store = InMemoryMemoryStore()
        val node = MemoryNode(MemoryNodeId("n"), MemoryNodeKind.Context, "The connection pool is shared by every swarm.", createdAtEpochMillis = 1L)
        assertTrue(store.commit(store.read().revision, MemoryStoreMutation(nodesToAdd = listOf(node))))
        return GraphMemoryTool(store)
    }

    @Test
    fun theIndexIsBuiltWhereTheToolSaysNotOnTheCaller() = runBlocking {
        val tool = toolWithOneMemory()
        val where = Recording()
        tool.indexDispatcher = where
        assertEquals(1, tool.termFrequency("pool").memories)
        assertTrue(where.dispatched > 0, "the index was built on the caller's thread")
    }

    @Test
    fun aRecallAsOfATimeBuildsItsIndexThereToo() = runBlocking {
        val tool = toolWithOneMemory()
        val where = Recording()
        tool.indexDispatcher = where
        tool.grip(MemoryQuery("connection pool", MemoryResolution.Context, validAtEpochMillis = 5L))
        assertTrue(where.dispatched > 0)
    }
}

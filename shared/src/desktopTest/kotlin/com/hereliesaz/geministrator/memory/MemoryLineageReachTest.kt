package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Joining two lineage logs, and looking at one within a reach. */
class MemoryLineageReachTest {
    /** a, then b continues a, c continues b, d continues c; beside is of the same project and on nobody's line. */
    private suspend fun line() = MemoryLineage().apply {
        registerWorkflow("a", "p", atEpochMillis = 1)
        registerWorkflow("b", "p", listOf("a"), atEpochMillis = 2)
        registerWorkflow("c", "p", listOf("b"), atEpochMillis = 3)
        registerWorkflow("d", "p", listOf("c"), atEpochMillis = 4)
        registerWorkflow("beside", "p", atEpochMillis = 5)
    }

    private suspend fun seen(lineage: MemoryLineage) = lineage.log().workflows.map { it.workflowId }.toSet()

    @Test
    fun aReachCutsTheLineBothWaysAndLeavesTheLogWhole() = runBlocking {
        val whole = line()
        assertEquals(setOf("a", "b", "c", "d", "beside"), seen(whole.withinReach("b", emptyList(), MemoryReach())))
        assertEquals(setOf("b", "c", "beside"), seen(whole.withinReach("b", emptyList(), MemoryReach(back = 0, forward = 1))))
        assertEquals(setOf("b", "c", "beside"), seen(whole.withinReach("new", listOf("c"), MemoryReach(back = 2))) - "d")
        assertEquals(listOf("b"), whole.withinReach("c", emptyList(), MemoryReach(back = 1)).ancestorsOf("c").toList())
        assertEquals(setOf("a", "b", "c", "d", "beside"), seen(whole))
    }

    @Test
    fun twoLogsBecomeOneOnce() = runBlocking {
        val here = line()
        val there = MemoryLineage().apply {
            registerWorkflow("a", "p", atEpochMillis = 1)
            registerWorkflow("x", "p", listOf("a"), atEpochMillis = 9, repositoryId = "local:/r")
            expandProject("p", "q", by = "user", reason = "test", atEpochMillis = 9)
        }.log()
        assertTrue(here.absorb(there))
        assertEquals(listOf("a"), here.parentsOf("x"))
        assertEquals(1, here.log().expansions.size)
        assertFalse(here.absorb(there), "nothing is new the second time")
    }

    @Test
    fun aLinkThatWouldCloseACircleIsLeftOut() = runBlocking {
        val here = line()
        here.absorb(MemoryLineageLog(parents = listOf(MemoryParentRecord("a", "d", 9))))
        assertEquals(emptyList(), here.parentsOf("a"))
    }
}

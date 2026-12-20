package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** Heredity is never truncated: the lineage keeps every record it was ever given, however many (storage is never the concern). */
class MemoryLineageNeverCutTest {
    @Test
    fun sixThousandWorkflowRecordsAllSurvive() = runBlocking {
        val lineage = MemoryLineage()
        // More than the 5,000 workflows an earlier version kept.
        for (n in 1..6_000) lineage.registerWorkflow("w$n", "P", emptyList(), n.toLong())
        assertEquals(6_000, lineage.log().workflows.size)
        assertEquals("w1", lineage.log().workflows.first().workflowId)
    }

    @Test
    fun overTenThousandParentLinksAndAThousandExpansionsAllSurvive() = runBlocking {
        val lineage = MemoryLineage()
        lineage.registerWorkflow("root", null, emptyList(), 0)
        // A chain keeps every link a real ancestor link, so the lineage stays acyclic.
        var previous = "root"
        for (n in 1..10_050) {
            val id = "c$n"
            lineage.registerWorkflow(id, null, listOf(previous), n.toLong())
            previous = id
        }
        for (n in 1..1_050) lineage.expandProject("P$n", "Q$n", "keeper", "reason", n.toLong())
        val log = lineage.log()
        assertEquals(10_050, log.parents.size)
        assertEquals(10_051, log.workflows.size)
        assertEquals(1_050, log.expansions.size)
        // The oldest ancestor is still read as one.
        assertEquals(true, "root" in lineage.ancestorsOf(previous))
    }

    @Test
    fun aLinkIsNeverDroppedBecauseItsWorkflowIsOld() = runBlocking {
        val lineage = MemoryLineage()
        lineage.registerWorkflow("old", null, emptyList(), 1)
        lineage.registerWorkflow("child", null, listOf("old"), 2)
        for (n in 1..6_000) lineage.registerWorkflow("filler$n", null, emptyList(), n + 10L)
        assertEquals(listOf("old"), lineage.ancestorsOf("child"))
    }
}

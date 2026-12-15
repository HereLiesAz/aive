package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A lineage view carries its own bank's revision; the trigger table must still notice an ancestor's new tags. */
class MemoryKeywordTriggersLineageTest {
    private fun tag(id: String, text: String) =
        MemoryNode(MemoryNodeId(id), MemoryNodeKind.NounTag, text, createdAtEpochMillis = 1L)

    @Test
    fun anAncestorsNewTagReachesATableBuiltAtTheSameRevision() = runTest {
        val triggers = MemoryKeywordTriggers()
        val before = MemorySnapshot(revision = 3, nodes = listOf(tag("a", "kiln")))
        triggers.ensureCurrent(before)
        assertTrue(triggers.match(listOf("glaze")).isEmpty())

        // The ancestor committed: the merged view has the same (own) revision and one more memory.
        val after = before.copy(nodes = before.nodes + tag("b", "glaze"))
        triggers.ensureCurrent(after)
        assertEquals(setOf(MemoryNodeId("b")), triggers.match(listOf("glaze")).keys)
    }
}

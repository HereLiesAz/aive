package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.ConsolidateNowState
import com.hereliesaz.geministrator.memory.MemoryActivity
import com.hereliesaz.geministrator.memory.MemoryConsolidationStage
import com.hereliesaz.geministrator.memory.MemoryElapsedUnit
import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import com.hereliesaz.geministrator.memory.MemoryLineageLog
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryNodeId
import com.hereliesaz.geministrator.memory.MemoryNodeKind
import com.hereliesaz.geministrator.memory.MemoryProjectExpansion
import com.hereliesaz.geministrator.memory.MemoryQueueEntry
import com.hereliesaz.geministrator.memory.MemoryQueueId
import com.hereliesaz.geministrator.memory.MemoryQueueStatus
import com.hereliesaz.geministrator.memory.MemorySnapshot
import com.hereliesaz.geministrator.memory.MemorySummaryMetricsView
import com.hereliesaz.geministrator.memory.MemoryWorkflowRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemoryPanelLogicTest {
    private fun entry(id: String, sequence: Long, status: MemoryQueueStatus, error: String? = null) = MemoryQueueEntry(
        id = MemoryQueueId(id), sequence = sequence, episodeId = MemoryEpisodeId("e"), status = status, attempt = 3,
        lastError = error, createdAtEpochMillis = 0L,
    )

    @Test
    fun onlyFailedEntriesAreParkedOldestFirst() {
        val snapshot = MemorySnapshot(queue = listOf(
            entry("b", 2, MemoryQueueStatus.Failed, "down"), entry("c", 3, MemoryQueueStatus.Complete),
            entry("a", 1, MemoryQueueStatus.Failed), entry("d", 4, MemoryQueueStatus.Pending),
        ))
        val rows = parkedRows(snapshot)
        assertEquals(listOf("a", "b"), rows.map { it.id.value })
        assertNull(rows[0].error)
        assertEquals("down", rows[1].error)
    }

    @Test
    fun activityLineSaysWorkingThenWaitingThenSinceThenQuiet() {
        val waiting = MemorySnapshot(queue = listOf(entry("a", 1, MemoryQueueStatus.Pending)))
        val none = MemorySnapshot()
        val working = MemoryActivity(working = MemoryConsolidationStage.Tags)
        assertEquals(ActivityLine.Working(3, 8), activityLine(working, waiting, 0L))
        assertEquals(ActivityLine.Waiting(1), activityLine(MemoryActivity(), waiting, 0L))
        val since = activityLine(MemoryActivity(lastConsolidatedAtEpochMillis = 0L), none, 2 * 60 * 60_000L) as ActivityLine.Since
        assertEquals(MemoryElapsedUnit.Hours, since.elapsed.unit)
        assertEquals(2L, since.elapsed.amount)
        assertEquals(ActivityLine.Quiet, activityLine(MemoryActivity(), none, 0L))
    }

    @Test
    fun consolidateNowIsOfferedOnlyWhenReady() {
        assertTrue(canConsolidateNow(ConsolidateNowState.Ready))
        assertFalse(canConsolidateNow(ConsolidateNowState.Paused))
    }

    @Test
    fun parkedErrorIsOneShortLine() {
        assertNull(parkedErrorLine(null))
        assertEquals("first", parkedErrorLine("\n first \nsecond"))
        assertEquals(10, parkedErrorLine("x".repeat(50), max = 10)!!.length)
    }

    @Test
    fun bankRowsMarkSelectedAndUnreadableAndFallBackToTheFirst() {
        val rows = bankRows(listOf("a", "b"), null, setOf("b"))
        assertEquals(listOf(true, false), rows.map { it.selected })
        assertEquals(listOf(false, true), rows.map { it.unreadable })
        assertEquals(listOf("a", "b", "z"), bankRows(listOf("a", "b"), "z", emptySet()).map { it.bank })
        assertTrue(bankRows(listOf("a", "b"), "b", emptySet())[1].selected)
    }

    @Test
    fun neighborhoodsAndExpansionsComeFromTheLineageLog() {
        val log = MemoryLineageLog(
            workflows = listOf(MemoryWorkflowRecord("w1", "p2", 1L), MemoryWorkflowRecord("w2", null, 2L)),
            expansions = listOf(
                MemoryProjectExpansion("p1", "p2", "you", "r", 5L),
                MemoryProjectExpansion("p3", "p1", "you", "r", 9L),
            ),
        )
        assertEquals(listOf("p1", "p2", "p3"), lineageNeighborhoods(log))
        assertEquals(listOf("p3" to "p1", "p1" to "p2"), expansionRows(log))
        val known = lineageNeighborhoods(log)
        assertTrue(canExpand(known, "p1", "p3"))
        assertFalse(canExpand(known, "p1", "p1"))
        assertFalse(canExpand(known, "p1", "zz"))
        assertFalse(canExpand(known, null, "p1"))
    }

    private fun node(id: String, kind: MemoryNodeKind, text: String, at: Long) =
        MemoryNode(MemoryNodeId(id), kind, text, createdAtEpochMillis = at)

    @Test
    fun inspectableListsNewestFirstAndSkipsTreeLevels() {
        val snapshot = MemorySnapshot(nodes = listOf(
            node("old", MemoryNodeKind.Summary, "old one", 1L),
            node("new", MemoryNodeKind.Summary, "new one", 9L),
            node("lvl", MemoryNodeKind.Outline, "level", 20L),
        ))
        assertEquals(listOf("new", "old"), inspectableMemories(snapshot).map { it.id.value })
        assertEquals(MemoryNodeId("old"), findMemory(snapshot, MemoryNodeId("old"))?.id)
        assertNull(findMemory(snapshot, MemoryNodeId("nope")))
    }

    @Test
    fun inspectDropsTheMemoryItselfFromItsHistory() {
        val a = node("a", MemoryNodeKind.Summary, "now", 2L)
        val before = node("b", MemoryNodeKind.Summary, "before", 1L)
        val result = inspect(MemorySnapshot(nodes = listOf(a, before)), a, listOf(before, a))
        assertEquals(listOf("b"), result.history.map { it.id.value })
        assertTrue(result.links.isEmpty())
        assertTrue(result.outline.isEmpty())
    }

    @Test
    fun titleIsTheFirstNonBlankLineCut() {
        assertEquals("hello", memoryTitle(node("a", MemoryNodeKind.Summary, "\n  hello \nmore", 0L)))
        assertEquals(5, memoryTitle(node("a", MemoryNodeKind.Summary, "abcdefghij", 0L), max = 5).length)
    }

    @Test
    fun summaryCostIsShownOnlyOnceSomethingWasSummarized() {
        assertFalse(hasSummaryCost(MemorySummaryMetricsView()))
        assertTrue(hasSummaryCost(MemorySummaryMetricsView(summaries = 1)))
        assertEquals(3L, summarySeconds(MemorySummaryMetricsView(millis = 3999L)))
    }

    @Test
    fun importLooksForOneJsonObjectAndMapsFailures() {
        assertTrue(looksLikeBankExport(" {\"a\":1}\n"))
        assertFalse(looksLikeBankExport("[1]"))
        assertEquals(MemoryImportOutcome.OtherSwarm, importOutcomeOf(com.hereliesaz.geministrator.memory.MemoryCrossBankException("x")))
        assertEquals(MemoryImportOutcome.NoBank, importOutcomeOf(IllegalStateException("No workflow's memory bank is selected")))
        assertEquals(MemoryImportOutcome.NotAnExport, importOutcomeOf(kotlinx.serialization.SerializationException("bad")))
        assertEquals(MemoryImportOutcome.Failed, importOutcomeOf(RuntimeException("x")))
    }
}

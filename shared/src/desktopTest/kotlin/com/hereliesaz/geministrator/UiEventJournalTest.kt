package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.InMemoryWorkflowEventSink
import com.hereliesaz.geministrator.workflow.UiEventJournal
import com.hereliesaz.geministrator.workflow.upTo
import com.hereliesaz.geministrator.workflow.uiRecords
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The UI-event records of a run: numbered, placed at the journal's position, refused when malformed (needs the native core). */
class UiEventJournalTest {
    @Test
    fun recordsAreNumberedPlacedAndReadBackByTick() = runTest {
        val sink = InMemoryWorkflowEventSink()
        var tick = 0L
        val journal = UiEventJournal(WorkflowRunId("r"), sink, { tick }, { 1_000L })
        journal.record("card.shown", """{"id":"c1"}""", 1.0, 2.0)
        tick = 5
        journal.record("widget.set", """{"id":"w"}""", 0.0, 0.0)
        val records = sink.snapshot().uiRecords()
        assertEquals(listOf(0L, 1L), records.map { it.seq })
        assertEquals(listOf(0L, 5L), records.map { it.tick })
        assertEquals(1, records.upTo(4).size)
        assertEquals(2, records.upTo(5).size)
    }

    @Test
    fun aMalformedRecordIsRefusedAndWritesNothing() = runTest {
        val sink = InMemoryWorkflowEventSink()
        val journal = UiEventJournal(WorkflowRunId("r"), sink, { 0L }, { 0L })
        assertFailsWith<IllegalArgumentException> { journal.record("Bad Kind", "{}", 0.0, 0.0) }
        assertFailsWith<IllegalArgumentException> { journal.record("card.shown", "[1]", 0.0, 0.0) }
        assertEquals(0, sink.snapshot().size)
    }
}

package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CognitiveThreadTest {
    private fun event(id: String, at: Long, replyTo: String? = null, kind: CognitiveEventKind = CognitiveEventKind.NoteSent,
                       intent: PeerIntent = PeerIntent.Inquiry) =
        CognitiveEvent(at, kind, "from-$id", "to-$id", id, replyTo, intent, "said $id")

    @Test
    fun rowsNestRepliesAndFoldAnAcknowledgementIntoItsNote() {
        val rows = cognitiveThreadRows(listOf(
            event("a", 1),
            event("a", 2, kind = CognitiveEventKind.NoteAcknowledged).copy(text = ""),
            event("b", 3, replyTo = "a", intent = PeerIntent.Objection),
            event("c", 4, replyTo = "b", kind = CognitiveEventKind.NoteRejected),
        ))
        assertEquals(listOf("a", "b", "c"), rows.map { it.noteId })
        assertEquals(listOf(0, 1, 2), rows.map { it.depth })
        assertEquals(2L, rows[0].acknowledgedAt)
        assertEquals("said a", rows[0].text, "the acknowledgement does not replace the note's text")
        assertNull(rows[1].acknowledgedAt)
        assertEquals(PeerIntent.Objection, rows[1].intent)
        assertEquals(CognitiveOutcome.Rejected, rows[2].outcome)
    }

    @Test
    fun aReplyCycleCannotLoopForever() {
        val rows = cognitiveThreadRows(listOf(event("a", 1, replyTo = "b"), event("b", 2, replyTo = "a")))
        assertEquals(2, rows.size)
    }

    @Test
    fun threadsGroupByTheirFirstNoteAndTheNewestComesFirst() {
        val threads = cognitiveThreads(listOf(
            event("a", 1), event("b", 2, replyTo = "a"), event("x", 10), event("y", 11, replyTo = "gone"),
        ))
        assertEquals(listOf(listOf("y"), listOf("x"), listOf("a", "b")), threads.map { thread -> thread.map { it.noteId } })
        assertEquals(1, cognitiveThreads(listOf(event("a", 1), event("x", 2)), limit = 1).size)
    }

    @Test
    fun queueSummaryCountsOnlyObservedOutcomes() {
        val summary = cognitiveQueueSummary(listOf(
            event("a", 1), event("a", 2, kind = CognitiveEventKind.NoteAcknowledged),
            event("b", 3), event("c", 4).copy(toRole = "to-b"),
            event("d", 5, kind = CognitiveEventKind.NoteRejected), event("e", 6, kind = CognitiveEventKind.NoteUncertain),
        ))
        assertEquals(listOf("to-b" to 2), summary.waiting)
        assertEquals(1, summary.answered)
        assertEquals(1, summary.refused)
        assertEquals(1, summary.uncertain)
    }

    @Test
    fun extraCausesAreLinksToKnownNotesAndNeverChangeTheNesting() {
        val rows = cognitiveThreadRows(listOf(
            event("a", 1), event("b", 2),
            event("c", 3, replyTo = "a").copy(alsoCauses = listOf("b", "gone", "c")),
        ))
        val c = rows.single { it.noteId == "c" }
        assertEquals("a", c.replyTo)
        assertEquals(1, c.depth)
        assertEquals(listOf("b"), c.alsoCauses)
        assertEquals(0, rows.single { it.noteId == "b" }.depth)
    }
}

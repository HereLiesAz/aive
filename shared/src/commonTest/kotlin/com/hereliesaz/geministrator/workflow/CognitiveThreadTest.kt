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

    @Test
    fun furtherCausesAreFoundInOtherThreadsAndMarkedWhenTheyCameFromAnotherRun() {
        val threads = cognitiveThreads(listOf(
            event("a", 1).copy(run = "r1"), event("b", 2).copy(run = "r2"),
            event("c", 3, replyTo = "a").copy(run = "r2", alsoCauses = listOf("b", "gone")),
            event("d", 4).copy(run = "r2", alsoCauses = listOf("a")),
        ))
        val rows = threads.flatten().associateBy { it.noteId }
        assertEquals(listOf("b" to false), furtherCauses(rows.getValue("c"), threads).map { it.note.noteId to it.otherRun })
        assertEquals(listOf("a" to true), furtherCauses(rows.getValue("d"), threads).map { it.note.noteId to it.otherRun })
        assertEquals(emptyList(), furtherCauses(rows.getValue("a"), threads))
    }

    @Test
    fun aCreaturesCollaborationCountsOnlyObservedNotesToAndFromItsRole() {
        fun ev(id: String, at: Long, from: String, to: String, kind: CognitiveEventKind = CognitiveEventKind.NoteSent) =
            CognitiveEvent(at, kind, from, to, id, null, PeerIntent.Inquiry, "said $id")
        val events = listOf(
            ev("a", 1, "architect", "reviewer"), ev("a", 2, "reviewer", "architect", CognitiveEventKind.NoteAcknowledged),
            ev("b", 3, "architect", "reviewer"),
            ev("c", 4, "architect", "tester", CognitiveEventKind.NoteRejected),
            ev("d", 5, "architect", "tester", CognitiveEventKind.NoteUncertain),
            ev("e", 6, "tester", "architect"),
        )
        val architect = creatureCollaboration("architect", events)
        assertEquals(CreatureCollaboration(sent = 2, answered = 1, refused = 1, unconfirmed = 1, received = 1, waitingForIt = 1), architect)
        val reviewer = creatureCollaboration("reviewer", events)
        assertEquals(2, reviewer.received)
        assertEquals(1, reviewer.waitingForIt)
        assertEquals(0, reviewer.sent)
        assertEquals(0, reviewer.calledIn)
        assertEquals(1, creatureCollaboration("reviewer", events + ev("f", 7, "architect", "reviewer").copy(recruited = true)).calledIn)
        // A role nobody wrote to or heard from, and a creature with no role, say nothing rather than zeros.
        assertEquals(true, creatureCollaboration("planner", events).isEmpty)
        assertEquals(true, creatureCollaboration(null, events).isEmpty)
    }
}

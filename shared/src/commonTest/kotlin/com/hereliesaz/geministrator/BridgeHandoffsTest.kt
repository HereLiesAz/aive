package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.workflow.CognitiveEvent
import com.hereliesaz.geministrator.workflow.CognitiveEventKind
import com.hereliesaz.geministrator.workflow.PeerIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the hive tells the bridge cards about two specialists who keep writing to each other. */
class BridgeHandoffsTest {
    private val build = TaskDefinitionId("build")
    private val check = TaskDefinitionId("check")

    private val run = WorkflowRun(
        WorkflowRunId("w"), ProjectId("p"), WorkflowDefinitionId("d"), "o", WorkflowRunStatus.Running,
        mapOf(build to "coder", check to "reviewer").entries.associate { (task, role) ->
            task to TaskRun(TaskRunId("r-${task.value}"), task, TaskRunStatus.Running, assignedRoleId = RoleDefinitionId(role))
        },
        createdAtEpochMillis = 0, updatedAtEpochMillis = 0,
    )

    private val signals = RunSignals(
        uses = listOf(SporeUse(build, "node:a", 1), SporeUse(build, "node:a", 2)), pulses = emptyList(), bursts = emptyList(),
        parses = emptyMap(), released = mapOf(check to setOf("node:b")),
    )

    private fun note(at: Long, from: String, intent: PeerIntent = PeerIntent.Objection, runId: String? = "w", kind: CognitiveEventKind = CognitiveEventKind.NoteSent) =
        CognitiveEvent(at, kind, from, if (from == "coder") "reviewer" else "coder", "n$at", intent = intent, runId = runId)

    private val rounds = (1L..6L).map { note(it, if (it % 2 == 1L) "coder" else "reviewer") }

    @Test
    fun aNoteEachWayIsOneRoundTripAndEachSideHasItsOwnNotes() {
        val found = handoffSignals(run, rounds, emptyList(), signals).single()
        assertEquals("build" to "check", found.first to found.second)
        assertEquals(3, found.roundTrips)
        assertFalse(found.progressed)
        assertEquals(listOf("node:a"), found.firstNotes)
        assertEquals(listOf("node:b"), found.secondNotes)
    }

    @Test
    fun severalNotesBeforeAnAnswerAreOneHandOver() {
        val found = handoffSignals(run, listOf(note(1, "coder"), note(2, "coder"), note(3, "reviewer")), emptyList(), signals).single()
        assertEquals(1, found.roundTrips)
    }

    @Test
    fun aCompletedTaskOrAResolutionStartsTheCountAgain() {
        val completed = TaskCompleted(run.id, build, 4)
        assertEquals(1, handoffSignals(run, rounds, listOf(completed), signals).single().roundTrips)
        val settled = handoffSignals(run, rounds + note(7, "coder", PeerIntent.Resolution), emptyList(), signals).single()
        assertTrue(settled.progressed)
        assertEquals(0, settled.roundTrips)
    }

    @Test
    fun aNoteOfAnotherRunOrOneThatNeverArrivedIsNoHandOver() {
        val others = listOf(
            note(1, "coder", runId = "other"), note(2, "reviewer", runId = null), note(3, "coder", kind = CognitiveEventKind.NoteRejected),
        )
        assertTrue(handoffSignals(run, others, emptyList(), signals).isEmpty())
    }
}

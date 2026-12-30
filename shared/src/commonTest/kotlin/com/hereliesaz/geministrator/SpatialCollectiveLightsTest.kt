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
import com.hereliesaz.geministrator.workflow.CognitiveEvent
import com.hereliesaz.geministrator.workflow.CognitiveEventKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialCollectiveLightsTest {
    private fun task(id: String, role: String) = TaskDefinitionId(id) to TaskRun(
        id = TaskRunId("run-$id"), taskDefinitionId = TaskDefinitionId(id), status = TaskRunStatus.Running, assignedRoleId = RoleDefinitionId(role),
    )
    private val run = WorkflowRun(
        id = WorkflowRunId("r"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("d"), objective = "o",
        status = WorkflowRunStatus.Running, taskRuns = mapOf(task("a", "builder"), task("b", "reviewer")),
        createdAtEpochMillis = 0L, updatedAtEpochMillis = 0L,
    )
    private fun note(kind: CognitiveEventKind = CognitiveEventKind.NoteSent, run: String? = "r", to: String? = "run-b", recruited: Boolean = false) =
        CognitiveEvent(1_000L, kind, "builder", "reviewer", "n", run = run, fromTask = "run-a", toTask = to, recruited = recruited)
    private fun body(id: String, x: Float) = SpatialRenderBody(id, SpatialPoint(x, 0f, 0f), 1, "Neuron", "Active", 1f, .5f)
    private val bodies = listOf(body("a", 0f), body("b", 4f), body("queen", 9f))

    @Test
    fun onlyADeliveredNoteBetweenTwoBodiesOfThisRunIsDrawn() {
        assertEquals(listOf(NoteFlight("a", "b", 1_000L, chosen = false)), noteFlights(run, listOf(note())))
        val notDrawn = listOf(
            note(CognitiveEventKind.NoteRejected), note(CognitiveEventKind.NoteUncertain), note(CognitiveEventKind.NoteAcknowledged),
            note(run = "other"), note(run = null), note(to = null), note(to = "run-a"),
        )
        assertTrue(noteFlights(run, notDrawn).isEmpty())
    }

    @Test
    fun aNoteTravelsToItsReceiverThenGoesOutAndAChosenReceiverGlows() {
        val flights = noteFlights(run, listOf(note(recruited = true)))
        val mid = collectiveLights(2_200L, bodies, flights, emptySet(), reduced = false)
        assertEquals(2, mid.size)
        assertEquals(2f, mid[0].at.x, .01f)
        assertEquals(4f, mid[1].at.x)
        assertTrue(collectiveLights(1_000L + NOTE_LIGHT_MILLIS, bodies, flights, emptySet(), reduced = false).isEmpty())
        assertTrue(collectiveLights(999L, bodies, flights, emptySet(), reduced = false).isEmpty())
        assertEquals(4f, collectiveLights(2_200L, bodies, flights, emptySet(), reduced = true)[0].at.x, "with reduced motion nothing travels")
    }

    @Test
    fun aDisputeLightsTheQueenAndItsPartiesOnlyInItsOwnRun() {
        val open = DisputeInProgress("case", "r", setOf("reviewer", "someone-without-a-task"))
        assertEquals(setOf("queen", "b"), bodiesInDispute(run, "queen", listOf(open)))
        assertTrue(bodiesInDispute(run, "queen", listOf(open.copy(runId = "other"))).isEmpty())
        assertEquals(2, collectiveLights(0L, bodies, emptyList(), setOf("queen", "b"), reduced = false).size)
    }

    @Test
    fun theStrongestLightsAreKeptWhenThereAreTooMany() {
        val frame = List(MAX_SPATIAL_LIGHTS) { SpatialLight(SpatialPoint.Origin, 1f, 1f, 1f, 1f, .5f) }
        val bright = SpatialLight(SpatialPoint.Origin, 1f, 1f, 0f, 0f, 1f)
        val merged = mergedLights(frame, listOf(bright))
        assertEquals(MAX_SPATIAL_LIGHTS, merged.size)
        assertEquals(bright, merged.first())
    }
}

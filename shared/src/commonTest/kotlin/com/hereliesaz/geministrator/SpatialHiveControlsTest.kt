package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.queen.qTaskRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.queen.qDefinition
import com.hereliesaz.geministrator.queen.qRun
import com.hereliesaz.geministrator.queen.qTask

/** The controls inside the world: the bar's camera buttons reach the spatial camera, and a creature's waits sit beside it. */
class SpatialHiveControlsTest {
    @Test
    fun theBarsCameraButtonsDriveTheSpatialCamera() {
        val start = SpatialCameraState()
        val farther = start.applying(SpatialCameraCommand.ZoomOut) { error("not the widest yet") }
        val nearer = start.applying(SpatialCameraCommand.ZoomIn) { error("zoom in never goes to the district") }
        assertTrue(farther.pose.distance > start.pose.distance && nearer.pose.distance < start.pose.distance)
        // At the widest, Zoom out goes on to the district, as the old camera's did, and the camera stays put.
        val widest = start.copy(pose = start.pose.copy(distance = SPATIAL_WIDEST_DISTANCE))
        var district = 0
        assertEquals(widest, widest.applying(SpatialCameraCommand.ZoomOut) { district++ })
        assertEquals(1, district)
        // Centre: back to the swarm around the nucleus, from memory view or a selection's focus.
        val wandered = start.memory(listOf(SpatialPoint(0f, 6f, 0f))).copy(selected = true)
        val centred = wandered.applying(SpatialCameraCommand.Centre) { error("never") }
        assertEquals(SpatialCameraMode.Swarm, centred.mode)
        assertEquals(SpatialCameraPose(), centred.target)
        assertTrue(!centred.selected && !centred.manual)
    }

    @Test
    fun aPointIsWhereTheShaderPutsIt() {
        val camera = SpatialRenderCamera(SpatialPoint(0f, 0f, 10f), SpatialPoint.Origin, false)
        val centre = assertNotNull(camera.screenOf(SpatialPoint.Origin, 1.5f))
        assertEquals(.5f, centre.first, .001f)
        assertEquals(.5f, centre.second, .001f)
        // Right of the gaze is right on the surface, and above it is higher up (smaller y).
        val aside = assertNotNull(camera.screenOf(SpatialPoint(2f, 1f, 0f), 1.5f))
        assertTrue(aside.first > .5f && aside.second < .5f)
        // The same offset shows wider on a narrower surface, and nearer shows bigger.
        assertTrue(camera.screenOf(SpatialPoint(2f, 0f, 0f), 1f)!!.first > aside.first)
        // Behind the camera, or far off the side, is nowhere.
        assertNull(camera.screenOf(SpatialPoint(0f, 0f, 11f), 1.5f))
        assertNull(camera.screenOf(SpatialPoint(60f, 0f, 0f), 1.5f))
        assertNull(camera.screenOf(SpatialPoint.Origin, 0f))
    }

    @Test
    fun aCreatureShowsOnlyWhatItActuallyWaitsOnTheKeeperFor() {
        assertEquals(listOf(CreatureAction.Approve, CreatureAction.RejectPlan), creatureActionsFor(qTaskRun("a", TaskRunStatus.AwaitingApproval)))
        assertEquals(listOf(CreatureAction.Retry, CreatureAction.Stop), creatureActionsFor(qTaskRun("a", TaskRunStatus.Escalated)))
        listOf(TaskRunStatus.Running, TaskRunStatus.Completed, TaskRunStatus.Ready, TaskRunStatus.Blocked, TaskRunStatus.Failed).forEach {
            assertEquals(emptyList(), creatureActionsFor(qTaskRun("a", it)), "$it waits on no one")
        }
        assertEquals(emptyList(), creatureActionsFor(null))
    }

    @Test
    fun anOutputIsHeldOnlyWhileAStepAfterItIsStillToStart() {
        val b = qTask("b").copy(dependsOn = setOf(TaskDefinitionId("a")))
        val definition = qDefinition(qTask("a"), b)
        fun run(second: TaskRunStatus, status: WorkflowRunStatus = WorkflowRunStatus.Running, held: Boolean = false) =
            qRun(qTaskRun("a", TaskRunStatus.Running), qTaskRun("b", second), status = status).copy(
                definitionSnapshot = definition.copy(tasks = listOf(qTask("a").copy(holdOutput = held), b)),
            )
        assertEquals(false, keeperHoldOf(run(TaskRunStatus.Created), "a"))
        assertEquals(true, keeperHoldOf(run(TaskRunStatus.Created, held = true), "a"))
        assertNull(keeperHoldOf(run(TaskRunStatus.Running), "a"), "the only step after it already has it")
        assertEquals(true, keeperHoldOf(run(TaskRunStatus.Running, held = true), "a"), "a held one can be released")
        assertNull(keeperHoldOf(run(TaskRunStatus.Created), "b"), "nothing builds on it")
        assertNull(keeperHoldOf(run(TaskRunStatus.Created, WorkflowRunStatus.Completed, held = true), "a"), "the run is over")
    }

    @Test
    fun aCreatureCanBeSpokenToOnlyWhileItsSessionIsLive() {
        val live = qTaskRun("a", TaskRunStatus.Running).copy(
            assignedProviderId = com.hereliesaz.geministrator.domain.AgentProviderId("p"),
            providerRunId = com.hereliesaz.geministrator.domain.ProviderRunId("r"),
        )
        assertTrue(canMessageTask(live, runFinished = false))
        assertFalse(canMessageTask(live, runFinished = true), "a finished run has no session")
        assertFalse(canMessageTask(live.copy(status = TaskRunStatus.Completed), runFinished = false))
        assertFalse(canMessageTask(live.copy(providerRunId = null), runFinished = false), "no session to speak into")
        assertFalse(canMessageTask(live.copy(assignedProviderId = null), runFinished = false))
        assertFalse(canMessageTask(null, runFinished = false))
    }
}

/** The world fits the surface it is on: a phone held upright stands farther back than a wide window. */
class SpatialHiveFitTest {
    private val frame = SpatialRenderFrame(
        listOf(SpatialRenderBody("a", SpatialPoint(5f, 1f, 0f), 1, "Creature", "Running", 0f, .5f),
            SpatialRenderBody("b", SpatialPoint(-4f, -1f, 3f), 2, "Creature", "Running", 0f, .5f)),
        emptyList(), emptyList(),
    )

    @Test
    fun aNarrowSurfaceStandsFartherBackThanAWideOne() {
        val phone = fitDistance(frame, .47f)
        val window = fitDistance(frame, 2.2f)
        assertTrue(phone > window * 2f, "phone $phone vs window $window")
        // Wide enough, only the height matters, and it stays the same however much wider it gets.
        assertEquals(fitDistance(frame, 4f), fitDistance(frame, 8f), .001f)
        assertEquals(0f, fitDistance(SpatialRenderFrame(emptyList(), emptyList(), emptyList()), 1f))
        assertEquals(0f, fitDistance(frame, 0f))
    }

    @Test
    fun theCameraTravelsToWhereTheSurfaceNeedsItAndNeverJumps() {
        val state = SpatialCameraState().withFit(60f)
        // Told how far back to stand, it stays where it is and heads there: the eye is the pose's, never an override.
        assertEquals(SpatialCameraState().pose.eye(), state.renderCamera().eye)
        assertEquals(60f, state.reach)
        // The field's frame step: the destination is set (clear of the scene), then the pose eases toward it.
        val underway = state.avoiding(emptyList()).advance(.1f, false)
        assertTrue(underway.pose.distance > state.pose.distance && underway.pose.distance < 60f)
        // Already farther than needed: the fit asks for nothing.
        assertEquals(state.home, SpatialCameraState().withFit(.1f).reach)
    }

    @Test
    fun takingTheCameraMidTravelMovesNothingAndKeepsGoing() {
        val underway = SpatialCameraState().withFit(60f).avoiding(emptyList()).advance(.3f, false)
        val eye = underway.renderCamera().eye
        for (touched in listOf(underway.orbit(0f, 0f), underway.pan(SpatialPoint.Origin), underway.zoom(1f))) {
            // The first touch of an orbit, pan or zoom does not move the eye at all.
            assertEquals(eye, touched.renderCamera().eye)
            assertTrue(touched.manual)
        }
        // The distance it was travelling to is now the keeper's own, so it carries on there rather than falling back to the default.
        assertEquals(60f, underway.orbit(5f, 0f).reach)
        assertEquals(60f, underway.orbit(5f, 0f).avoiding(emptyList()).target.distance)
    }

    @Test
    fun aKeepersZoomStaysTheirsWhateverTheSurfaceNeeds() {
        val zoomed = SpatialCameraState().withFit(60f).zoom(.8f)
        assertEquals(zoomed.home, zoomed.reach)
        assertEquals(zoomed.reach, zoomed.withFit(200f).reach)
    }

    @Test
    fun theSwarmIsFittedWithoutItsNotesAndMemoryWithThem() {
        val withNotes = SpatialRenderFrame(frame.bodies, listOf(SpatialRenderBody("n", SpatialPoint(0f, -20f, 0f), 3, "Spore", "Pending", 0f, .2f)), emptyList())
        assertEquals(fitDistance(frame, .47f), fitDistance(withNotes, .47f, includeSpores = false), .001f)
        assertTrue(fitDistance(withNotes, .47f) > fitDistance(withNotes, .47f, includeSpores = false))
    }
}

/** The tour rings a creature in the 3D world where it actually is. */
class SpatialHiveSpotTest {
    private val camera = SpatialRenderCamera(SpatialPoint(0f, 0f, 10f), SpatialPoint.Origin, false)

    @Test
    fun theRingIsCentredOnTheCreatureAndGrowsAsItComesNearer() {
        val far = assertNotNull(camera.spotRect(SpatialPoint.Origin, .5f, 900f, 600f))
        assertEquals(450f, (far.left + far.right) / 2f, 1f)
        assertEquals(300f, (far.top + far.bottom) / 2f, 1f)
        val near = assertNotNull(SpatialRenderCamera(SpatialPoint(0f, 0f, 4f), SpatialPoint.Origin, false).spotRect(SpatialPoint.Origin, .5f, 900f, 600f))
        assertTrue(near.width > far.width)
        // A creature to the right is ringed to the right of the middle.
        val right = assertNotNull(camera.spotRect(SpatialPoint(3f, 0f, 0f), .5f, 900f, 600f))
        assertTrue(right.left + right.width / 2f > 450f)
    }

    @Test
    fun aFarCreatureIsStillBigEnoughToRingAndOneOffTheSurfaceHasNoRing() {
        val tiny = assertNotNull(camera.spotRect(SpatialPoint.Origin, .01f, 900f, 600f))
        assertTrue(tiny.width >= 56f)
        assertNull(camera.spotRect(SpatialPoint(0f, 0f, 11f), .5f, 900f, 600f)) // behind the camera
        assertNull(camera.spotRect(SpatialPoint.Origin, .5f, 0f, 600f))
    }
}

/** The Antagonist is a long coil: a click along it hits it, and the world is fitted to its reach. */
class SpatialHiveAntagonistReachTest {
    @Test
    fun aClickAlongTheCoilHitsTheAntagonistAndNotTheEmptyWorldBeyondIt() {
        val antagonist = SpatialRenderBody(SPATIAL_ANTAGONIST_ID, SpatialPoint.Origin, 77, "Antagonist", "Pending", 0f, .5f)
        val frame = SpatialRenderFrame(listOf(antagonist), emptyList(), emptyList())
        val camera = SpatialRenderCamera(SpatialPoint(0f, 0f, 10f), SpatialPoint.Origin, false)
        // A point 1.4 units to the side: outside a ball of radius .5, inside the coil's reach.
        val x = (1.4f / (10f * SPATIAL_FOCAL_SCALE))
        assertEquals(SPATIAL_ANTAGONIST_ID, frame.pick(camera, x, 0f, 1f)?.id)
        // Well past the reach, nothing.
        assertNull(frame.pick(camera, 3f / (10f * SPATIAL_FOCAL_SCALE), 0f, 1f))
    }

    @Test
    fun theWorldIsFittedToTheCoilsReachNotItsRadius() {
        fun fit(form: String) = fitDistance(
            SpatialRenderFrame(listOf(SpatialRenderBody("a", SpatialPoint(6f, 0f, 0f), 1, form, "Pending", 0f, .5f)), emptyList(), emptyList()), 1f,
        )
        assertTrue(fit("Antagonist") > fit("Creature"))
    }
}

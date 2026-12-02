package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.queen.qTaskRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        // Centre: back to the colony around the nucleus, from memory view or a selection's focus.
        val wandered = start.memory(listOf(SpatialPoint(0f, 6f, 0f))).copy(selected = true)
        val centred = wandered.applying(SpatialCameraCommand.Centre) { error("never") }
        assertEquals(SpatialCameraMode.Colony, centred.mode)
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
    fun theCameraStandsBackOnlyUntilTheKeeperTakesIt() {
        val state = SpatialCameraState()
        val default = state.renderCamera()
        val fitted = state.renderCamera(fitDistance = 60f)
        assertTrue((fitted.eye - fitted.gaze).length() > (default.eye - default.gaze).length())
        // A camera the keeper has taken is theirs; nothing pushes it back.
        val manual = state.zoom(.8f)
        assertEquals(manual.renderCamera().eye, manual.renderCamera(fitDistance = 60f).eye)
        // Already farther than needed: unchanged.
        assertEquals(default.eye, state.renderCamera(fitDistance = .1f).eye)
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

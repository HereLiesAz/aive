package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.testing.PreferencesLimitedSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SpatialHivePersistenceAndCameraTest {
    @Test fun layoutPersistsAcrossStoreInstancesAndLargeDesktopValues() {
        val settings = PreferencesLimitedSettings()
        val id = WorkflowDefinitionId("a-long-definition-identifier")
        val ids = (1..100).map { "long-subject-identifier-$it" }
        val first = SpatialHiveLayoutStore(settings).resolve(id, ids, "queen")
        val reopened = SpatialHiveLayoutStore(settings).resolve(id, ids.reversed() + "new", "queen")
        assertEquals(101, first.size)
        assertEquals(102, reopened.size)
        assertEquals(SpatialPoint(0f, 0f, 0f), reopened["queen"])
        first.forEach { (key, point) -> assertEquals(point, reopened[key]) }
        assertTrue(settings.keys.all { it.length <= PreferencesLimitedSettings.MAX_KEY_LENGTH })
    }

    @Test fun memoryCameraReturnsToTheSameSwarm() {
        val swarm = SpatialCameraState().orbit(32f, 5f)
        val memory = swarm.memory(listOf(SpatialPoint(0f, -2f, 0f))).advance(1f, true)
        assertEquals(SpatialCameraMode.Memory, memory.mode)
        // Memory orbits the bed of notes, so its height is measured from the bed, not from the swarm's nucleus.
        assertEquals(SpatialPoint(0f, -2f, 0f), memory.pose.center)
        assertTrue(memory.pose.eye().y - memory.pose.center.y > 12f)
        assertTrue(memory.pose.distance > swarm.pose.distance)
        assertEquals(SpatialPoint(0f, -2f, 0f), memory.pose.gaze)
        assertEquals(swarm.pose, memory.swarm().advance(1f, true).pose)
    }

    @Test fun directOrbitCancelsAnAutomaticTransition() {
        val focus = SpatialPoint(3f, 1f, 0f)
        val camera = SpatialCameraState().focus(focus, explicit = true)
        val manual = camera.orbit(25f, -2f)
        assertEquals(manual.pose, manual.advance(10f, false).pose)
        assertEquals(manual, manual.focus(SpatialPoint(0f, 1f, 4f), explicit = false))
        assertEquals(focus, manual.focus(focus, explicit = true).advance(0f, true).pose.gaze)
    }

    @Test fun pathClearanceChecksBetweenSamples() {
        assertEquals(2f, spatialSegmentClearance(SpatialPoint(0f, 0f, 0f), SpatialPoint(4f, 0f, 0f), SpatialPoint(2f, 2f, 0f)))
        assertEquals(1f, spatialSegmentClearance(SpatialPoint(0f, 0f, 0f), SpatialPoint(4f, 0f, 0f), SpatialPoint(5f, 0f, 0f)))
    }

    private fun scene(runId: String): SpatialHiveScene {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint(0f, 0f, 0f), 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val a = SpatialCreature("a", "A", null, SpatialPoint(3f, 0f, 0f), 2, H2g2WorkflowState.Pending, SpatialForm.Creature)
        val b = SpatialCreature("b", "B", null, SpatialPoint(0f, 0f, 4f), 3, H2g2WorkflowState.Pending, SpatialForm.Creature)
        return SpatialHiveScene(runId, "workflow", queen, listOf(a, b), emptyList(), SpatialMemoryProjection(emptyList(), emptyList()))
    }

    @Test fun tissueReopensWithoutReplayingOrReplacingCenterlines() {
        val settings = PreferencesLimitedSettings()
        val world = scene("run-one")
        val first = SpatialTissueStore(settings).advance(world, "opening-one")
        assertEquals(setOf("a", "b"), first.branches.mapNotNull { it.to.organismId }.toSet())
        val store = SpatialTissueStore(settings)
        assertEquals(first, store.load("run-one"))
        assertEquals(first, store.advance(world, "opening-one"))
        val second = store.advance(world, "opening-two")
        assertEquals(2, second.events.size)
        assertEquals(first.events.single(), second.events.first())
        assertTrue(second.branches.size > first.branches.size)
        assertEquals(second, SpatialTissueStore(settings).load("run-one"))
        assertNotEquals(first.branches.map { it.points }, store.advance(scene("run-two"), "opening-one").branches.map { it.points })
    }
}

/** The camera keeps a clear view by itself, and the keeper zooms only on something selected. */
class SpatialCameraAvoidanceTest {
    private val pose = SpatialCameraPose(azimuth = 0f, elevation = 0f, distance = 9.2f)

    @Test
    fun anOpenSceneLeavesTheDistanceAlone() {
        assertEquals(9.2f, clearDistance(pose, 9.2f, listOf(SpatialObstacle(SpatialPoint(30f, 0f, 0f), .5f))))
    }

    @Test
    fun anObstacleAtTheEyeMovesTheCameraToAClearDistance() {
        val wall = listOf(SpatialObstacle(pose.eye(), 1.2f))
        val d = clearDistance(pose, 9.2f, wall)
        assertTrue(d != 9.2f)
        assertTrue(clearView(pose.copy(distance = d).eye(), pose.gaze, wall))
    }

    @Test
    fun anObstacleBetweenEyeAndGazeIsDollied() {
        val between = listOf(SpatialObstacle(SpatialPoint(0f, 0f, 4f), .6f))
        assertTrue(!clearView(pose.eye(), pose.gaze, between))
        val d = clearDistance(pose, 9.2f, between)
        assertTrue(clearView(pose.copy(distance = d).eye(), pose.gaze, between))
        // Hand-derived: only 2.6 to 2.7 are clear; 2.8 is blocked and nothing nearer than CLEAR_MIN (2.6) is allowed.
        assertEquals(2.6f, d, .001f)
    }

    @Test
    fun theThingBeingLookedAtNeverBlocksTheView() {
        assertTrue(clearView(pose.eye(), pose.gaze, listOf(SpatialObstacle(pose.gaze, .6f))))
    }

    @Test
    fun avoidingMovesTheTargetAndLeavesHomeToReturnTo() {
        val state = SpatialCameraState(pose = pose)
        val blocked = state.avoiding(listOf(SpatialObstacle(pose.eye(), 1.2f)))
        assertTrue(blocked.target.distance != 9.2f)
        assertEquals(9.2f, blocked.home)
        assertEquals(9.2f, blocked.avoiding(emptyList()).target.distance)
    }

    @Test
    fun zoomNeedsASelection() {
        val state = SpatialCameraState()
        assertEquals(state, state.zoom(.5f, allowed = false))
        assertTrue(state.zoom(.5f, allowed = true).pose.distance < state.pose.distance)
        assertEquals(state.zoom(.5f).pose.distance, state.zoom(.5f).home)
    }
}

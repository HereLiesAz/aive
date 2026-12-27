package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialCameraSidestepTest {
    private val start = SpatialCameraState()
    private val aspect = .5f
    private val height = 800f
    private val inTheWay = listOf(SpatialObstacle(start.pose.eye() * .6f, 1f))

    private fun share(state: SpatialCameraState, things: List<SpatialObstacle>) = state.renderCamera().blockedShare(things, aspect, height)

    private fun run(state: SpatialCameraState, sidestep: SpatialSidestep, things: List<SpatialObstacle>, seconds: Float): SpatialCameraState {
        var now = state
        repeat((seconds * 30).toInt()) {
            now = sidestep.step(now, things, 1f / 30, aspect, height, SpatialLens.DEFAULT_FOCAL_MM, SPATIAL_FOCAL_SCALE)
        }
        return now
    }

    @Test fun whatCoversMoreThanAQuarterIsOrbitedOutOfTheWay() {
        assertTrue(share(start, inTheWay) > SIDESTEP_SHARE)
        val after = run(start, SpatialSidestep(), inTheWay, 30f)
        assertTrue(share(after, inTheWay) <= SIDESTEP_SHARE)
        assertEquals(start.pose.distance, after.pose.distance, "an orbit, not a dolly")
    }

    @Test fun theOrbitIsEasyGoing() {
        val after = run(start, SpatialSidestep(), inTheWay, .5f)
        assertTrue(kotlin.math.abs(after.pose.azimuth) < 3f)
    }

    @Test fun whatIsLookedAtOrBehindItOrSmallIsLeftAlone() {
        val things = listOf(
            SpatialObstacle(SpatialPoint.Origin, 2f),
            SpatialObstacle(start.pose.eye() * -.6f, 1f),
            SpatialObstacle(start.pose.eye() * .6f, .05f),
        )
        assertEquals(0f, share(start, things))
        assertEquals(start, run(start, SpatialSidestep(), things, 5f))
    }

    @Test fun itDoesNotWaitAndGoesTheKeepersWay() {
        val sidestep = SpatialSidestep()
        sidestep.turnedByHand(-4f)
        val after = run(start, sidestep, inTheWay, .5f)
        assertTrue(after.pose.azimuth < 0f)
    }

    @Test fun aDragUnderWayKeepsTheTurnTheCameraMadeByItself() {
        val tanHalf = SPATIAL_FOCAL_SCALE
        val held = spatialGrabAt(start.pose, tanHalf, .1f, .1f)!!
        val turned = start.pose.copy(azimuth = 10f)
        val turn = spatialGrabTurn(turned, tanHalf, spatialGrabCarried(held, 10f), .1f, .1f)!!
        assertEquals(0f, turn.azimuth, .01f)
        assertEquals(0f, turn.elevation, .01f)
    }
}

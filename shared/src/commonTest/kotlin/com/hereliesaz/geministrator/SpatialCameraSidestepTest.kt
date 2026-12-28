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

    @Test fun aMoteAgainstTheLensIsInTheWay() {
        val frame = SpatialRenderFrame(emptyList(), emptyList(), emptyList(), substrateSeed = 1)
        val mote = substrateMotes(2, frame.quality).first()
        assertTrue(SpatialObstacle(mote.position, SUBSTRATE_MOTE_RADII[2]) in frame.occluders())
        val eye = start.pose.eye()
        val close = SpatialObstacle(eye * .93f, SUBSTRATE_MOTE_RADII[2])
        assertTrue(share(start, listOf(close)) > SIDESTEP_SHARE)
        assertTrue(share(run(start, SpatialSidestep(), listOf(close), 30f), listOf(close)) <= SIDESTEP_SHARE)
    }

    @Test fun whatCountsIsTheScreenCoveredNotTheSizeOfAnyOneThing() {
        val eye = start.pose.eye()
        val right = start.renderCamera().basis().right
        val up = start.renderCamera().basis().up
        val together = (-2..2).flatMap { i -> (-3..3).map { j -> SpatialObstacle(eye * .6f + right * (i * .3f) + up * (j * .42f), .15f) } }
        assertTrue(together.all { share(start, listOf(it)) < SIDESTEP_SHARE })
        assertTrue(share(start, together) > SIDESTEP_SHARE)
    }

    @Test fun creaturesAreTheSwarmAndNeverInItsWay() {
        val body = SpatialRenderBody("b", start.pose.eye() * .6f, 1, "Form", "Label", 0f, 1f)
        assertTrue(SpatialRenderFrame(listOf(body), emptyList(), emptyList()).occluders().isEmpty())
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
        // What is looked at and what is behind it cover nothing; the small thing covers its own little, which is not enough to move for.
        assertEquals(0f, share(start, things.take(2)))
        assertTrue(share(start, things) < SIDESTEP_SHARE)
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

    @Test
    fun theEyeIsNotLeftInsideScenery() {
        val pose = SpatialCameraPose(0f, 0f, 8f, SpatialPoint.Origin, SpatialPoint.Origin)
        val around = SpatialObstacle(pose.eye(), .5f)
        val distance = outOfScenery(pose, 8f, emptyList(), listOf(around))
        // Closer in, until it is behind the eye: farther out would leave it in front of the swarm.
        assertTrue(distance < 8f && distance >= 6f)
        assertTrue((pose.copy(distance = distance).eye() - around.center).length() >= around.radius)
        // Scenery already behind the eye hides nothing.
        val behind = SpatialObstacle(pose.copy(distance = 8.4f).eye(), .3f)
        assertEquals(8f, outOfScenery(pose, 8f, emptyList(), listOf(behind)))
        // Beside the lens but not around it: the framing distance is kept.
        val beside = SpatialObstacle(pose.eye() + SpatialPoint(0f, .65f, 0f), .5f)
        assertEquals(8f, outOfScenery(pose, 8f, emptyList(), listOf(beside)))
        // Scenery part of the way to the gaze does not move the eye: stepping round it is the sidestep's work.
        val between = SpatialObstacle(pose.copy(distance = 4f).eye(), .5f)
        assertEquals(8f, outOfScenery(pose, 8f, emptyList(), listOf(between)))
    }
}

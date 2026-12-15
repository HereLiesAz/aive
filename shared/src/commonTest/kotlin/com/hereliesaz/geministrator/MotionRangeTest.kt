package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Motion is a range from none to all: the platform's request for none wins, otherwise the keeper's range; the camera settles quicker the less there is. */
class MotionRangeTest {
    @Test
    fun thePlatformsRequestForNoneBeatsAnyRange() {
        assertEquals(0f, effectiveMotionScale(platformReduceMotion = true, keeperMotion = 1f))
        assertEquals(0.4f, effectiveMotionScale(platformReduceMotion = false, keeperMotion = 0.4f))
    }

    @Test
    fun aRangeOutsideZeroToOneIsClamped() {
        assertEquals(1f, effectiveMotionScale(false, 3f))
        assertEquals(0f, effectiveMotionScale(false, -1f))
    }

    private fun apart(): SpatialCameraState {
        val from = SpatialCameraPose(0f, 10f, 20f, SpatialPoint.Origin, SpatialPoint.Origin)
        val to = from.copy(azimuth = 90f, distance = 10f)
        return SpatialCameraState(pose = from, target = to)
    }

    @Test
    fun noMotionAppliesTheTargetAtOnce() {
        val start = apart()
        assertEquals(start.target, start.advance(0.016f, 0f).pose)
    }

    @Test
    fun theLessMotionTheNearerTheCameraGetsInAFrame() {
        val start = apart()
        val full = start.advance(0.05f, 1f).pose.distance
        val half = start.advance(0.05f, 0.5f).pose.distance
        assertTrue(kotlin.math.abs(half - 10f) < kotlin.math.abs(full - 10f), "full=$full half=$half")
    }

    @Test
    fun theOldTwoStateCallStillWorks() {
        val start = apart()
        assertEquals(start.advance(0.05f, 1f), start.advance(0.05f, false))
        assertEquals(start.advance(0.05f, 0f), start.advance(0.05f, true))
    }
}

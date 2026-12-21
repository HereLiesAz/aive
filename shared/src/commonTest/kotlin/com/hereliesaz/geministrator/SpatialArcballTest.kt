package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Drag to orbit takes hold of the globe: the point under the finger stays under it. */
class SpatialArcballTest {
    private val tan = .45f
    private val pose = SpatialCameraPose(azimuth = 30f, elevation = 20f, distance = 9.2f)

    private fun turned(p: SpatialCameraPose, t: SpatialGrabTurn) = p.copy(azimuth = p.azimuth + t.azimuth, elevation = p.elevation + t.elevation)

    /** Where (height units) the globe's world point [world] (from the centre) shows in [p]. */
    private fun screenOf(p: SpatialCameraPose, world: SpatialPoint): Pair<Float, Float> {
        val a = p.azimuth * PI.toFloat() / 180f; val e = p.elevation * PI.toFloat() / 180f
        val back = SpatialPoint(sin(a) * cos(e), sin(e), cos(a) * cos(e))
        val right = SpatialPoint(cos(a), 0f, -sin(a)); val up = SpatialPoint(-sin(a) * sin(e), cos(e), -cos(a) * sin(e))
        val rel = world - back * p.distance
        val depth = -(rel.x * back.x + rel.y * back.y + rel.z * back.z)
        return Pair((rel.x * right.x + rel.y * right.y + rel.z * right.z) / depth / tan, (rel.x * up.x + rel.y * up.y + rel.z * up.z) / depth / tan)
    }

    /** The globe point under a screen position in [p] (the same ray the grab casts). */
    private fun globeAt(p: SpatialCameraPose, x: Float, y: Float): SpatialPoint {
        val a = p.azimuth * PI.toFloat() / 180f; val e = p.elevation * PI.toFloat() / 180f
        val back = SpatialPoint(sin(a) * cos(e), sin(e), cos(a) * cos(e))
        val right = SpatialPoint(cos(a), 0f, -sin(a)); val up = SpatialPoint(-sin(a) * sin(e), cos(e), -cos(a) * sin(e))
        val ray = (back * -1f + right * (x * tan) + up * (y * tan)).unit()
        val eye = back * p.distance
        val r = p.distance * SPATIAL_GLOBE_FRACTION
        val along = -(eye.x * ray.x + eye.y * ray.y + eye.z * ray.z)
        val c = eye + ray * along
        return eye + ray * (along - kotlin.math.sqrt(r * r - (c.x * c.x + c.y * c.y + c.z * c.z)))
    }

    @Test
    fun theGrabbedPointStaysUnderTheFinger() {
        val held = globeAt(pose, .02f, -.03f)
        val turn = assertNotNull(spatialGrabTurn(pose, tan, .02f, -.03f, .12f, .05f))
        val (x, y) = screenOf(turned(pose, turn), held)
        assertEquals(.12f, x, 2e-3f); assertEquals(.05f, y, 2e-3f)
    }

    @Test
    fun nearTheCentreTheSurfaceMovesTheFingersOwnDistance() {
        val heightPx = 1000f
        val dx = 12f / (heightPx / 2f)
        val held = globeAt(pose, 0f, 0f)
        val turn = assertNotNull(spatialGrabTurn(pose, tan, 0f, 0f, dx, 0f))
        val (x, y) = screenOf(turned(pose, turn), held)
        assertEquals(dx, x, dx * .03f)
        assertEquals(0f, y, 1e-3f)
    }

    @Test
    fun theSurfaceFollowsTheFingersDirection() {
        val right = assertNotNull(spatialGrabTurn(pose, tan, 0f, 0f, .1f, 0f))
        val held = globeAt(pose, 0f, 0f)
        assertTrue(screenOf(turned(pose, right), held).first > 0f)
        val up = assertNotNull(spatialGrabTurn(pose, tan, 0f, 0f, 0f, .1f))
        assertTrue(screenOf(turned(pose, up), held).second > 0f)
        // Surface to the right means the camera went round the other way: azimuth falls.
        assertTrue(right.azimuth < 0f)
    }

    @Test
    fun draggingThereAndBackReturnsToStart() {
        val away = turned(pose, assertNotNull(spatialGrabTurn(pose, tan, -.1f, .05f, .2f, -.1f)))
        val back = turned(away, assertNotNull(spatialGrabTurn(away, tan, .2f, -.1f, -.1f, .05f)))
        assertEquals(pose.azimuth, back.azimuth, 1e-2f)
        assertEquals(pose.elevation, back.elevation, 1e-2f)
    }

    @Test
    fun aFingerOffTheGlobeStillTurnsItAndNeverReturnsNonsense() {
        val turn = assertNotNull(spatialGrabTurn(pose, tan, 0f, 0f, 1.5f, 0f))
        assertTrue(turn.azimuth.isFinite() && turn.elevation.isFinite() && abs(turn.azimuth) < 180f)
        assertNull(spatialGrabTurn(pose, tan, Float.NaN, 0f, 0f, 0f))
        assertNull(spatialGrabTurn(pose, 0f, 0f, 0f, .1f, 0f))
    }

    @Test
    fun noMovementIsNoTurn() {
        val turn = assertNotNull(spatialGrabTurn(pose, tan, .3f, -.2f, .3f, -.2f))
        assertEquals(0f, turn.azimuth, 1e-3f); assertEquals(0f, turn.elevation, 1e-3f)
        assertEquals(0f, hypot(turn.azimuth, turn.elevation), 1e-3f)
    }
}

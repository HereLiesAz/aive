package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Drag to orbit takes hold of the globe: the point under the finger stays under it. */
class SpatialArcballTest {
    private val tan = .178f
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
        val r = spatialGlobeRadius(p.distance, tan)
        val along = -(eye.x * ray.x + eye.y * ray.y + eye.z * ray.z)
        val c = eye + ray * along
        return eye + ray * (along - kotlin.math.sqrt(r * r - (c.x * c.x + c.y * c.y + c.z * c.z)))
    }

    private fun grab(x: Float, y: Float) = assertNotNull(spatialGrabAt(pose, tan, x, y))

    @Test
    fun anywhereOnTheNearHalfTheGrabbedPointStaysUnderTheFinger() {
        // Centre, mid-way and near the rim: each is grabbed exactly, and follows the finger 1:1 wherever it goes.
        for ((fx, fy) in listOf(0f to 0f, .1f to -.05f, -.18f to .12f, .22f to .02f)) {
            val held = grab(fx, fy)
            assertTrue(held.dotWith(globeAt(pose, fx, fy)) > 0f && abs(held.length() - spatialGlobeRadius(pose.distance, tan)) < 1e-3f)
            val turn = assertNotNull(spatialGrabTurn(pose, tan, held, fx + .05f, fy - .03f))
            val (x, y) = screenOf(turned(pose, turn), held)
            assertEquals(fx + .05f, x, 2e-3f); assertEquals(fy - .03f, y, 2e-3f)
        }
    }

    @Test
    fun theGrabbedPointFacesTheCamera() {
        val back = SpatialPoint(sin(pose.azimuth * PI.toFloat() / 180f) * cos(pose.elevation * PI.toFloat() / 180f),
            sin(pose.elevation * PI.toFloat() / 180f), cos(pose.azimuth * PI.toFloat() / 180f) * cos(pose.elevation * PI.toFloat() / 180f))
        for ((fx, fy) in listOf(0f to 0f, .15f to .1f, -.2f to -.1f)) assertTrue(grab(fx, fy).dotWith(back) > 0f)
    }

    @Test
    fun aTouchOutsideTheSilhouetteGrabsTheNearestRimPointAndStillDrags() {
        val held = grab(1.5f, 0f)
        val radius = spatialGlobeRadius(pose.distance, tan)
        assertEquals(radius, held.length(), 1e-3f)
        val turn = assertNotNull(spatialGrabTurn(pose, tan, held, 1.4f, .1f))
        assertTrue(turn.azimuth.isFinite() && turn.elevation.isFinite() && abs(turn.azimuth) < 180f)
    }

    @Test
    fun nearTheCentreTheSurfaceMovesTheFingersOwnDistance() {
        val dx = 12f / 500f
        val held = grab(0f, 0f)
        val (x, y) = screenOf(turned(pose, assertNotNull(spatialGrabTurn(pose, tan, held, dx, 0f))), held)
        assertEquals(dx, x, dx * .03f); assertEquals(0f, y, 1e-3f)
    }

    @Test
    fun theSurfaceFollowsTheFingersDirection() {
        val held = grab(0f, 0f)
        val right = assertNotNull(spatialGrabTurn(pose, tan, held, .1f, 0f))
        assertTrue(screenOf(turned(pose, right), held).first > 0f && right.azimuth < 0f)
        val up = assertNotNull(spatialGrabTurn(pose, tan, held, 0f, .1f))
        assertTrue(screenOf(turned(pose, up), held).second > 0f)
    }

    @Test
    fun draggingThereAndBackReturnsToStart() {
        val held = grab(-.1f, .05f)
        val away = turned(pose, assertNotNull(spatialGrabTurn(pose, tan, held, .2f, -.1f)))
        val back = turned(away, assertNotNull(spatialGrabTurn(away, tan, held, -.1f, .05f)))
        assertEquals(pose.azimuth, back.azimuth, 1e-2f); assertEquals(pose.elevation, back.elevation, 1e-2f)
    }

    @Test
    fun badInputIsNoTurnAndNoMovementIsNone() {
        assertNull(spatialGrabAt(pose, tan, Float.NaN, 0f))
        assertNull(spatialGrabAt(pose, 0f, 0f, 0f))
        val held = grab(.3f, -.2f)
        val still = assertNotNull(spatialGrabTurn(pose, tan, held, .3f, -.2f))
        assertEquals(0f, still.azimuth, 1e-3f); assertEquals(0f, still.elevation, 1e-3f)
    }

    @Test
    fun aSelectedCreatureOffOriginIsTheGlobesCoreAndTheCentreOfTheScreen() {
        val creature = SpatialPoint(3f, 1f, -2f)
        val state = SpatialCameraState().focus(creature, explicit = true).advance(1f, true)
        assertEquals(creature, state.pose.center); assertEquals(creature, state.pose.gaze)
        // The eye looks straight at the creature: it is the centre of the screen.
        val eye = state.pose.eye()
        val look = (state.pose.gaze - eye).unit()
        val a = state.pose.azimuth * PI.toFloat() / 180f; val e = state.pose.elevation * PI.toFloat() / 180f
        val back = SpatialPoint(sin(a) * cos(e), sin(e), cos(a) * cos(e))
        assertEquals(1f, -(look.x * back.x + look.y * back.y + look.z * back.z), 1e-4f)
        // And a grab about it is exact: the held point stays under the finger.
        val held = assertNotNull(spatialGrabAt(state.pose, tan, .12f, -.07f))
        val turned = state.orbit(0f, 0f).pose.let { p -> turned(p, assertNotNull(spatialGrabTurn(p, tan, held, .2f, .04f))) }
        val (x, y) = screenOf(turned, held)
        assertEquals(.2f, x, 2e-3f); assertEquals(.04f, y, 2e-3f)
        // Letting go sends centre and gaze back to rest together.
        val freed = state.clearFocus().advance(1f, true).pose
        assertEquals(SpatialPoint.Origin, freed.center); assertEquals(SpatialPoint.Origin, freed.gaze)
    }

    /** A phone's lens: tan of half the field is about .18, so the globe is sized by the window, not by half the distance. */
    private val phoneTan = .178f
    private val phonePose = SpatialCameraPose(azimuth = -20f, elevation = 12f, distance = 9.2f)

    private fun screenOfAt(p: SpatialCameraPose, t: Float, world: SpatialPoint): Pair<Float, Float> {
        val a = p.azimuth * PI.toFloat() / 180f; val e = p.elevation * PI.toFloat() / 180f
        val back = SpatialPoint(sin(a) * cos(e), sin(e), cos(a) * cos(e))
        val right = SpatialPoint(cos(a), 0f, -sin(a)); val up = SpatialPoint(-sin(a) * sin(e), cos(e), -cos(a) * sin(e))
        val rel = world - back * p.distance
        val depth = -(rel.dotWith(back))
        return Pair(rel.dotWith(right) / depth / t, rel.dotWith(up) / depth / t)
    }

    @Test
    fun aHandOnTheCameraLooksAtTheOrbitCentre() {
        // Ambient focus moves only the gaze; the first touch (orbit, pan or zoom) makes the camera look at the centre the globe is about.
        val ambient = SpatialCameraState().focus(SpatialPoint(3f, 1f, -2f), explicit = false).advance(1f, true)
        assertTrue(ambient.pose.gaze != ambient.pose.center)
        for (touched in listOf(ambient.orbit(5f, 2f), ambient.pan(SpatialPoint(1f, 0f, 0f)), ambient.zoom(.9f))) {
            assertEquals(touched.pose.center, touched.pose.gaze); assertEquals(touched.pose.center, touched.target.gaze)
        }
    }

    @Test
    fun theGlobeIsAsBigAsTheWindowSeesNotHalfTheDistance() {
        assertEquals(phonePose.distance * phoneTan * SPATIAL_GLOBE_COVER, spatialGlobeRadius(phonePose.distance, phoneTan), 1e-4f)
        val held = assertNotNull(spatialGrabAt(phonePose, phoneTan, 0f, 0f))
        assertEquals(spatialGlobeRadius(phonePose.distance, phoneTan), held.length(), 1e-3f)
    }

    /** Drag [pixels] px (of a 1000 px tall window) in [frames] equal steps, the pose turned once per frame, as the field does; the held point ends within 1 px of the finger. */
    private fun dragFollows(fromX: Float, fromY: Float, dxPx: Float, dyPx: Float, frames: Int) {
        val half = 500f
        var p = phonePose
        val held = assertNotNull(spatialGrabAt(p, phoneTan, fromX, fromY))
        for (i in 1..frames) {
            val fx = fromX + dxPx / half * i / frames; val fy = fromY + dyPx / half * i / frames
            p = turned(p, assertNotNull(spatialGrabTurn(p, phoneTan, held, fx, fy)))
            val (x, y) = screenOfAt(p, phoneTan, held)
            assertEquals(fx, x, 1f / half); assertEquals(fy, y, 1f / half)
        }
    }

    @Test
    fun theSurfaceStaysUnderTheFingerWithinAPixelAtSixtyAndOneTwentyHertz() {
        // A 400 px swipe in a third of a second at several places on the screen: 20 frames at 60 Hz, 40 at 120 Hz.
        for ((x, y) in listOf(0f to 0f, -.25f to .4f, .3f to -.5f, .15f to .1f)) for (frames in listOf(20, 40)) {
            dragFollows(x, y, 160f, -120f, frames)
            dragFollows(x, y, -300f, 90f, frames)
        }
    }

    @Test
    fun theContentBesideTheGrabbedPointTravelsWithTheFinger() {
        // A point three quarters of the globe's radius toward the camera moves with the finger (not a fraction of it, as it did on the half-distance globe).
        val radius = spatialGlobeRadius(phonePose.distance, phoneTan)
        val a = phonePose.azimuth * PI.toFloat() / 180f; val e = phonePose.elevation * PI.toFloat() / 180f
        val back = SpatialPoint(sin(a) * cos(e), sin(e), cos(a) * cos(e))
        val content = back * (radius * .75f)
        val held = assertNotNull(spatialGrabAt(phonePose, phoneTan, 0f, 0f))
        val dx = .2f
        val turnedPose = turned(phonePose, assertNotNull(spatialGrabTurn(phonePose, phoneTan, held, dx, 0f)))
        val moved = screenOfAt(turnedPose, phoneTan, content).first - screenOfAt(phonePose, phoneTan, content).first
        assertTrue(moved > dx * .6f, "the content moved $moved for a finger that moved $dx")
    }

    private fun SpatialPoint.dotWith(o: SpatialPoint) = x * o.x + y * o.y + z * o.z
}

package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Drag-to-orbit as grabbing a globe. The orbit is a sphere about the camera's centre; the camera looks at that centre while a hand is on it (SpatialCameraState.orbit), and a selected creature is the centre, so the grab is exact; the finger takes hold of the point of it nearest the camera under
 * the touch, and as the finger moves that point stays under it, so the surface travels the finger's own way at the finger's own speed.
 *
 * Screen positions are in "height units": the window's height spans -1 (bottom) to 1 (top), x grows right and is zero at the middle (it reaches
 * ±aspect at the sides), so a pixel is the same distance either way and the lens needs only [tanHalf].
 */
/**
 * How far past the window's half-height the globe's silhouette reaches (1 is exactly the screen's top and bottom at the centre's depth). The lens is
 * narrow, so a globe sized by the distance alone is several screens tall and the surface under the finger turns only a fraction of what the content
 * beside it needs: the world trailed the finger. The globe is as big as the window sees, so what the finger takes hold of travels with it.
 */
internal const val SPATIAL_GLOBE_COVER = 1.2f

/** The globe's radius for a camera [distance] out through a lens of [tanHalf]. */
internal fun spatialGlobeRadius(distance: Float, tanHalf: Float): Float = distance * tanHalf * SPATIAL_GLOBE_COVER

/** What the camera turns by (degrees), as [SpatialCameraState.orbit] takes it. */
internal data class SpatialGrabTurn(val azimuth: Float, val elevation: Float)

/** A window position as the grab takes it: height units, y up. */
internal fun spatialGrabPoint(px: Float, py: Float, widthPx: Float, heightPx: Float): Pair<Float, Float> =
    Pair((px - widthPx / 2f) / (heightPx / 2f), (heightPx / 2f - py) / (heightPx / 2f))

private fun SpatialPoint.dotWith(o: SpatialPoint) = x * o.x + y * o.y + z * o.z
private const val DEG = (PI / 180.0).toFloat()
private const val ELEVATION_LIMIT = 87f

private class GrabFrame(azimuth: Float, elevation: Float) {
    val back: SpatialPoint; val right: SpatialPoint; val up: SpatialPoint
    init {
        val a = azimuth * DEG; val e = elevation * DEG
        back = SpatialPoint(sin(a) * cos(e), sin(e), cos(a) * cos(e))
        right = SpatialPoint(cos(a), 0f, -sin(a))
        up = SpatialPoint(-sin(a) * sin(e), cos(e), -cos(a) * sin(e))
    }
    /** World vector from the centre to the point of the globe under the screen position; off the globe's edge it is the nearest point of its rim. */
    fun globePoint(x: Float, y: Float, tanHalf: Float, distance: Float, radius: Float): SpatialPoint {
        val ray = (back * -1f + right * (x * tanHalf) + up * (y * tanHalf)).unit()
        val eye = back * distance
        val along = -eye.dotWith(ray)
        val closest = eye + ray * along
        val gap = radius * radius - closest.dotWith(closest)
        if (gap <= 0f) return closest.unit() * radius
        return eye + ray * (along - sqrt(gap))
    }
    fun coords(world: SpatialPoint) = SpatialPoint(world.dotWith(right), world.dotWith(up), world.dotWith(back))
}

/** The nearer of the two angles `±acos(c) - offset` to [near], all in radians. */
private fun nearestAngle(c: Float, offset: Float, near: Float): Float {
    val base = acos(c.coerceIn(-1f, 1f))
    fun wrapped(v: Float): Float { var d = v; while (d > PI) d -= 2 * PI.toFloat(); while (d < -PI) d += 2 * PI.toFloat(); return d }
    val one = -offset + base; val two = -offset - base
    return if (abs(wrapped(one - near)) <= abs(wrapped(two - near))) near + wrapped(one - near) else near + wrapped(two - near)
}

/** The point of the globe's camera-facing half under a touch at ([x], [y]), as a world vector from the centre; a touch outside the silhouette takes the nearest rim point. */
internal fun spatialGrabAt(pose: SpatialCameraPose, tanHalf: Float, x: Float, y: Float): SpatialPoint? {
    if (!(x.isFinite() && y.isFinite() && tanHalf.isFinite() && tanHalf > 0f && pose.distance > 0f)) return null
    return GrabFrame(pose.azimuth, pose.elevation).globePoint(x, y, tanHalf, pose.distance, spatialGlobeRadius(pose.distance, tanHalf))
}

/**
 * The turn that puts the grabbed point [held] (from [spatialGrabAt] at touch-down, kept for the whole drag) under the finger at ([toX], [toY]), [pose]
 * being the camera now. The camera only turns about the vertical and tilts (no roll), so the elevation is held at its limit where it cannot match.
 * Null if nothing finite comes of it.
 */
internal fun spatialGrabTurn(pose: SpatialCameraPose, tanHalf: Float, held: SpatialPoint, toX: Float, toY: Float): SpatialGrabTurn? {
    if (!(held.finite() && toX.isFinite() && toY.isFinite() && tanHalf.isFinite() && tanHalf > 0f && pose.distance > 0f)) return null
    // The globe the point was taken from, whatever the distance has done since (a pinch mid-drag).
    val radius = held.length()
    if (!(radius > 1e-4f)) return null
    val now = GrabFrame(pose.azimuth, pose.elevation)
    val want = now.coords(now.globePoint(toX, toY, tanHalf, pose.distance, radius))
    val flat = hypot(held.x, held.z)
    val azimuth = if (flat < 1e-4f) pose.azimuth * DEG
        else nearestAngle(want.x / flat, atan2(held.z, held.x), pose.azimuth * DEG)
    val horizontal = held.x * sin(azimuth) + held.z * cos(azimuth)
    val reach = hypot(horizontal, held.y)
    val elevation = if (reach < 1e-4f) pose.elevation * DEG
        else nearestAngle(want.y / reach, atan2(horizontal, held.y), pose.elevation * DEG)
    var dAz = azimuth / DEG - pose.azimuth
    while (dAz > 180f) dAz -= 360f
    while (dAz < -180f) dAz += 360f
    val dEl = elevation / DEG - pose.elevation
    return if (dAz.isFinite() && dEl.isFinite()) SpatialGrabTurn(dAz, dEl) else null
}

/** [held] carried [azimuth] degrees round the vertical, so a camera turning by itself mid-drag is not turned back by the finger's next move. */
internal fun spatialGrabCarried(held: SpatialPoint, azimuth: Float): SpatialPoint {
    val a = azimuth * DEG
    return SpatialPoint(held.x * cos(a) + held.z * sin(a), held.y, -held.x * sin(a) + held.z * cos(a))
}

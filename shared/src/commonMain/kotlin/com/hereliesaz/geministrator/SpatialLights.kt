package com.hereliesaz.geministrator

import kotlin.math.sqrt

/**
 * The hive's light, handed to the GPU: a small list of soft lights the fragment shader adds near a point. The mesh stays
 * static; only these change as the run's own records say something happened (SpatialSignals.kt): an activated memory
 * flipping blue, a pulse travelling down the tissue toward whom a creature is talking, a creature beating at its rate,
 * a creature bursting as it finishes. Rust works them out, once a frame, with the clocks (SpatialLiveSwarm.kt, `aive_core::live`), and the notes and disputes between creatures are added to them
 * (SpatialCollectiveLights.kt). Nothing
 * here is evidence of anything: it only draws what the records say.
 */
internal data class SpatialLight(
    val at: SpatialPoint, val radius: Float, val red: Float, val green: Float, val blue: Float, val strength: Float,
)

/** The most lights one frame may carry; the shader's arrays are this long. The strongest are kept. */
internal const val MAX_SPATIAL_LIGHTS = 48

/** The point [fraction] (0 to 1) of the way along a polyline, by length. A line of fewer than two points is its first point. */
internal fun pointAlong(points: List<SpatialPoint>, fraction: Float): SpatialPoint {
    if (points.size < 2) return points.firstOrNull() ?: SpatialPoint.Origin
    val lengths = points.zipWithNext { a, b ->
        val d = b - a
        sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
    }
    val total = lengths.sum()
    if (total <= 0f) return points.first()
    var remaining = fraction.coerceIn(0f, 1f) * total
    for (i in lengths.indices) {
        if (remaining <= lengths[i] || i == lengths.lastIndex) {
            val t = if (lengths[i] <= 0f) 0f else (remaining / lengths[i]).coerceIn(0f, 1f)
            return points[i] + (points[i + 1] - points[i]) * t
        }
        remaining -= lengths[i]
    }
    return points.last()
}

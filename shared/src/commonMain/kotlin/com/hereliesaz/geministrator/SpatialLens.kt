package com.hereliesaz.geministrator

import kotlin.math.sqrt

/**
 * The camera as a real one: a macro lens on a full-frame sensor, and the thin-lens equation for how far out of focus a thing is.
 *
 * A point at distance s2 from a lens of focal length f and f-number N, focused at s1, makes a disc on the sensor of diameter
 * `c = f^2 / (N (s1 - f)) * |s2 - s1| / s2`. The disc is the same function of depth in front of the focus and behind it; what makes a real lens
 * blur more in front is the division by s2 (the same depth difference is a larger share of a nearer distance). It saturates at
 * `f^2 / (N (s1 - f))` for what is infinitely far, and it needs no "slab" or gain: the depth of field is what is left when the disc is smaller
 * than a pixel.
 *
 * The picture is the sensor: [SENSOR_HEIGHT_MM] tall, shown at [DP_PER_MM] density-independent pixels to the millimetre, so a disc is the
 * same size in dp on a phone and on a desktop. The window is a crop of that image, not its scale: a bigger window shows more of the sensor.
 * What the frame decides is the focal length ([focalMm]): a larger frame uses a longer lens, so it frames the world narrower, and the field
 * of view ([tanHalf]) follows from the crop and the lens.
 */
internal object SpatialLens {
    const val SENSOR_HEIGHT_MM = 24f

    /** How many dp one millimetre of sensor is: a 900 dp window shows the whole 24 mm height. */
    const val DP_PER_MM = 37.5f

    /** The world is a small thing close up: one unit is two centimetres. */
    const val METERS_PER_UNIT = .02f

    /** Macro lenses open to f/2.8; the memory overview, which wants its whole depth in focus, stops down. */
    const val F_NUMBER = 2.8f
    const val F_NUMBER_OVERVIEW = 8f

    /** The macro range: 60 mm on a phone's frame up to 105 mm on a large window. */
    const val FOCAL_MIN_MM = 60f
    const val FOCAL_MAX_MM = 105f

    /** The focal length the shared default camera has: the field of view the projection has always had (tan of half of it is [SPATIAL_FOCAL_SCALE]). */
    const val DEFAULT_FOCAL_MM = 50f

    /** The frame, in dp (the geometric mean of its sides), between which the lens grows from the shortest focal length to the longest. */
    private const val FRAME_SMALL_DP = 480f
    private const val FRAME_LARGE_DP = 1100f

    /** The widest a blur disc is drawn, in dp of radius: what the gather can integrate, a limit of the renderer and not of the lens. */
    const val MAX_RADIUS_DP = 80f

    /** The focal length for a frame [widthDp] by [heightDp]: a smooth curve from [FOCAL_MIN_MM] to [FOCAL_MAX_MM]. */
    fun focalMm(widthDp: Float, heightDp: Float): Float {
        if (!widthDp.isFinite() || !heightDp.isFinite() || widthDp <= 0f || heightDp <= 0f) return DEFAULT_FOCAL_MM
        val t = ((sqrt(widthDp * heightDp) - FRAME_SMALL_DP) / (FRAME_LARGE_DP - FRAME_SMALL_DP)).coerceIn(0f, 1f)
        return FOCAL_MIN_MM + (FOCAL_MAX_MM - FOCAL_MIN_MM) * (t * t * (3f - 2f * t))
    }

    /** Tan of half the field of view, from the frame's height (the crop of the sensor) and the lens. */
    fun tanHalf(heightDp: Float, focalMm: Float): Float {
        if (!heightDp.isFinite() || heightDp <= 0f || !focalMm.isFinite() || focalMm <= 0f) return SPATIAL_FOCAL_SCALE
        return heightDp / DP_PER_MM / 2f / focalMm
    }

    /**
     * `f^2 / (N (s1 - f))` in dp: the disc, on the sensor, of a point at infinity when the lens is focused [focusUnits] away. The lens cannot
     * focus nearer than twice its focal length (life-size), so nearer than that it stays there.
     */
    fun infinityDiscDp(focusUnits: Float, focalMm: Float, fNumber: Float): Float {
        if (!focusUnits.isFinite() || !focalMm.isFinite() || !fNumber.isFinite() || fNumber <= 0f) return 0f
        val s1 = maxOf(focusUnits * METERS_PER_UNIT * 1000f, 2f * focalMm)
        return focalMm * focalMm / (fNumber * (s1 - focalMm)) * DP_PER_MM
    }
}

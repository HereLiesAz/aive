package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Camera context changes within the same world, not a destination or a new application screen. */
internal enum class SpatialCameraMode { Swarm, Memory }

/** Y is north. Orbit center and gaze differ only while the camera moves by itself (ambient focus); a hand on the camera (orbit, pan, zoom) makes the gaze the centre. */
internal data class SpatialCameraPose(
    val azimuth: Float = 0f,
    val elevation: Float = 7f,
    val distance: Float = 9.2f,
    val center: SpatialPoint = SpatialPoint.Origin,
    val gaze: SpatialPoint = SpatialPoint.Origin,
) {
    /** World-space eye, using angles in degrees. */
    fun eye(): SpatialPoint {
        val a = azimuth * PI.toFloat() / 180f
        val e = elevation * PI.toFloat() / 180f
        return center + SpatialPoint(sin(a) * cos(e), sin(e), cos(a) * cos(e)) * distance
    }
}

/**
 * Presentation-only camera controller. Direct gestures cancel automatic reframing; explicit focus
 * and context changes can resume it. The swarm orbit stays centered on the nucleus by default
 * even while the gaze follows a creature. Memory looks down at the same world.
 */
internal data class SpatialCameraState(
    val pose: SpatialCameraPose = SpatialCameraPose(),
    val target: SpatialCameraPose = pose,
    val mode: SpatialCameraMode = SpatialCameraMode.Swarm,
    val swarmReturn: SpatialCameraPose? = null,
    val manual: Boolean = false,
    val selected: Boolean = false,
    /** The distance the keeper (or the mode) wants; obstruction moves [target] off it and back, never this. */
    val home: Float = pose.distance,
    /** How far back the surface needs the camera to hold the world (zero when unknown). A narrow surface needs more than a wide one. */
    val fit: Float = 0f,
    /** Where the orbit centre and gaze rest with nothing selected: the nucleus in the swarm, the bed of notes in memory. */
    val rest: SpatialPoint = SpatialPoint.Origin,
) {
    /** The distance the camera is heading for: the keeper's own once they have taken the camera, otherwise at least as far back as the surface needs. */
    val reach: Float get() = if (manual || fit <= home) home else fit

    /** The same camera told how far back the surface needs it. Only the destination changes; the pose travels there like it does for any move. */
    fun withFit(distance: Float): SpatialCameraState = if (distance == fit) this else copy(fit = distance)

    /** A keeper's selection takes precedence over ambient interaction focus. */
    fun focus(point: SpatialPoint, explicit: Boolean): SpatialCameraState {
        if (!point.finite() || (!explicit && (manual || selected || mode == SpatialCameraMode.Memory))) return this
        // A selection becomes the core of the globe: the orbit centre is the creature, so the camera orbits it and looks straight at it.
        val aimed = if (explicit) target.copy(center = point, gaze = point) else target.copy(gaze = point)
        return copy(target = aimed, manual = false, selected = explicit)
    }

    /** Let go of a selection: the centre and gaze ease back to where they rest. With nothing selected, only the gaze returns to the centre. */
    fun clearFocus(): SpatialCameraState =
        if (selected) copy(target = target.copy(center = rest, gaze = rest), selected = false)
        else copy(target = target.copy(gaze = target.center), selected = false)

    /** Swing above the north pole, widening to fit actual spore positions. */
    fun memory(spores: List<SpatialPoint>): SpatialCameraState {
        if (mode == SpatialCameraMode.Memory) return this
        val finite = spores.filter(SpatialPoint::finite)
        val bed = if (finite.isEmpty()) SpatialPoint(0f, -2.3f, 0f)
            else finite.fold(SpatialPoint.Origin) { sum, p -> sum + p } * (1f / finite.size)
        val extent = finite.maxOfOrNull { (it - bed).length() } ?: 0f
        return copy(
            mode = SpatialCameraMode.Memory,
            swarmReturn = pose,
            target = SpatialCameraPose(pose.azimuth, 87f, maxOf(13f, extent * 2.8f + 3f), bed, bed),
            manual = false, selected = false, home = maxOf(13f, extent * 2.8f + 3f), rest = bed,
        )
    }

    /** Restore the previously viewed swarm composition. */
    fun swarm(): SpatialCameraState {
        if (mode == SpatialCameraMode.Swarm) return this
        return copy(mode = SpatialCameraMode.Swarm, target = swarmReturn ?: SpatialCameraPose(),
            swarmReturn = null, manual = false, selected = false, home = (swarmReturn ?: SpatialCameraPose()).distance, rest = SpatialPoint.Origin)
    }

    /** Direct input is applied to the current pose, not to an unfinished transition target. */
    fun orbit(deltaAzimuth: Float, deltaElevation: Float): SpatialCameraState {
        if (!deltaAzimuth.isFinite() || !deltaElevation.isFinite()) return this
        return interrupt(pose.copy(azimuth = wrap(pose.azimuth + deltaAzimuth),
            elevation = (pose.elevation + deltaElevation).coerceIn(-87f, 87f)))
    }

    /** Pan translates eye and gaze by the same world-space displacement. */
    fun pan(delta: SpatialPoint): SpatialCameraState =
        if (!delta.finite()) this else interrupt(pose.copy(center = pose.center + delta))

    /**
     * A multiplicative zoom keeps distance positive and bounds the closest approach. The keeper may zoom only on something
     * ([allowed]); with nothing selected the distance is the camera's own, kept clear of the scene by [avoiding].
     */
    fun zoom(factor: Float, allowed: Boolean = true): SpatialCameraState {
        if (!allowed || !factor.isFinite() || factor <= 0f) return this
        val next = (pose.distance * factor).coerceIn(2.6f, 80f)
        return interrupt(pose.copy(distance = next)).copy(home = next)
    }

    /**
     * The keeper's hand on the camera adopts the distance it was travelling to, so taking over never moves the eye, and looks at the orbit centre, so the
     * globe the drag grabs (SpatialArcball.kt) is centred on the middle of the screen with no offset to allow for.
     */
    private fun interrupt(next: SpatialCameraPose) = copy(pose = next.copy(gaze = next.center), target = next.copy(gaze = next.center), manual = true, selected = false, home = reach)

    /** Frame-rate-independent easing. Reduced motion applies the target without animation. */
    fun advance(seconds: Float, reducedMotion: Boolean): SpatialCameraState = advance(seconds, if (reducedMotion) 0f else 1f)

    /**
     * [advance] with a range of motion, 0 (none) to 1 (all): the less motion, the quicker the camera settles, so it swoops less; none
     * applies the target at once.
     */
    fun advance(seconds: Float, motionScale: Float): SpatialCameraState {
        if (motionScale < MOTION_STILL_BELOW) return copy(pose = target)
        if (!seconds.isFinite() || seconds <= 0f) return this
        val t = (1f - exp(-seconds * 5f / motionScale.coerceAtMost(1f))).coerceIn(0f, 1f)
        fun mix(a: Float, b: Float) = if (abs(a - b) < .0001f) b else a + (b - a) * t
        fun mixPoint(a: SpatialPoint, b: SpatialPoint) = SpatialPoint(mix(a.x, b.x), mix(a.y, b.y), mix(a.z, b.z))
        val angle = wrap(pose.azimuth + wrap(target.azimuth - pose.azimuth) * t)
        return copy(pose = SpatialCameraPose(angle, mix(pose.elevation, target.elevation),
            mix(pose.distance, target.distance), mixPoint(pose.center, target.center), mixPoint(pose.gaze, target.gaze)))
    }

    private fun wrap(degrees: Float): Float = ((degrees % 360f + 540f) % 360f) - 180f
}

private const val MOTION_STILL_BELOW = 0.05f

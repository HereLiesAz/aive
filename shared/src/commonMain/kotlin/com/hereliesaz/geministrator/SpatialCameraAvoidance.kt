package com.hereliesaz.geministrator

import kotlin.math.sqrt

/** Something in the world the eye must not enter or sit against, nor look through to reach the gaze. */
internal data class SpatialObstacle(val center: SpatialPoint, val radius: Float)

private const val CLEAR_MARGIN = .7f
private const val CLEAR_MIN = 2.6f
private const val CLEAR_MAX = 40f
private const val CLEAR_STEP = .4f
/** Scenery only has to be kept off the lens: there is far more of it, and what it hides from further off is stepped around. */
private const val SCENERY_MARGIN = .3f

/** Whether the eye at [eye] is outside every obstacle (plus margin) and its line to [gaze] passes through none but what the gaze is on. */
internal fun clearView(eye: SpatialPoint, gaze: SpatialPoint, obstacles: List<SpatialObstacle>): Boolean {
    val ray = gaze - eye
    val span = ray.length()
    for (o in obstacles) {
        val reach = o.radius + CLEAR_MARGIN
        if ((eye - o.center).length() < reach) return false
        if ((gaze - o.center).length() < reach) continue // the thing being looked at, or what sits against it
        if (span < .0001f) continue
        val t = (((o.center - eye).let { it.x * ray.x + it.y * ray.y + it.z * ray.z }) / (span * span)).coerceIn(0f, 1f)
        if ((eye + ray * t - o.center).length() < reach) return false
    }
    return true
}

/**
 * The distance nearest [pose]'s preferred [home] at which the eye is clear: closer in or farther out along the same bearing,
 * so an orbit that would put the camera in or behind the scene dollies instead. [home] if nothing is in the way, or nowhere is clear.
 */
internal fun clearDistance(pose: SpatialCameraPose, home: Float, obstacles: List<SpatialObstacle>, scenery: List<SpatialObstacle> = emptyList()): Float {
    if ((obstacles.isEmpty() && scenery.isEmpty()) || !home.isFinite()) return home
    fun clear(d: Float): Boolean {
        val eye = pose.copy(distance = d).eye()
        // The eye is never inside or against scenery; unlike a creature, scenery on the line of sight is left to the sidestep.
        return clearView(eye, pose.gaze, obstacles) && scenery.none { (eye - it.center).length() < it.radius + SCENERY_MARGIN }
    }
    if (clear(home)) return home
    var step = CLEAR_STEP
    var inwardSpent = home <= CLEAR_MIN
    while (!inwardSpent || home + step <= CLEAR_MAX) {
        if (!inwardSpent) {
            // The last inward try lands on CLEAR_MIN itself rather than skipping past it.
            val d = maxOf(home - step, CLEAR_MIN)
            if (clear(d)) return d
            inwardSpent = d <= CLEAR_MIN
        }
        if (home + step <= CLEAR_MAX && clear(home + step)) return home + step
        step += CLEAR_STEP
    }
    return home
}

/** The camera with its target distance moved off [SpatialCameraState.reach] just far enough to keep a clear view; the pose eases there. */
internal fun SpatialCameraState.avoiding(obstacles: List<SpatialObstacle>, scenery: List<SpatialObstacle> = emptyList()): SpatialCameraState {
    val d = clearDistance(pose, reach, obstacles, scenery)
    return if (d == target.distance) this else copy(target = target.copy(distance = d))
}

/** What the camera keeps clear of: every creature and note in the frame. */
internal fun SpatialRenderFrame.obstacles(): List<SpatialObstacle> =
    (bodies + spores).filter { it.position.finite() && it.radius.isFinite() }.map { SpatialObstacle(it.position, it.radius) }

package com.hereliesaz.geministrator

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/*
 * Stepping around what is in the way: when what is in front of what the camera looks at covers more than a quarter of the screen, the
 * camera orbits, slowly, until it no longer does. It does not wait for the keeper to let go: under their hand it is part of their own orbit,
 * going the way they are turning. [SpatialCameraState.avoiding] keeps the eye out of things; this keeps them out of the view.
 */

internal const val SIDESTEP_SHARE = .25f
/** An orbit under way goes on until the thing is this far out, so it does not rest on the edge of the rule. */
private const val SIDESTEP_CLEAR = .2f
private const val SIDESTEP_DEGREES_PER_SECOND = 7f
private const val SIDESTEP_EASE = 1.5f
/** How long the way the keeper last turned still says which way to go round. */
private const val SIDESTEP_LEAN_SECONDS = 1f
private const val SIDESTEP_LOOK_DEGREES = 15f
private const val SHARE_SAMPLES = 16

/**
 * The fraction of a screen of [aspect] (width over height) and [heightDp] that is hidden from what the camera looks at: what the scenery in
 * front of it covers all together, however small each piece is, or what one creature covers, whichever is more. Creatures are not added up:
 * they are the swarm being looked at. Nothing behind what is looked at counts, nor what is looked at. Lens blur widens a thing, by no more
 * than its own size: beyond that it is a haze that hides nothing.
 */
internal fun SpatialRenderCamera.blockedShare(things: List<SpatialObstacle>, aspect: Float, heightDp: Float): Float {
    if (aspect <= 0f || heightDp <= 0f) return 0f
    val view = basis()
    fun dot(a: SpatialPoint, b: SpatialPoint) = a.x * b.x + a.y * b.y + a.z * b.z
    val gazeDepth = dot(gaze - view.eye, view.forward)
    val s1 = (focusPoint - view.eye).length()
    val infinityDisc = SpatialLens.infinityDiscDp(s1, focalMm, SpatialLens.F_NUMBER)
    val together = BooleanArray(SHARE_SAMPLES * SHARE_SAMPLES)
    var hidden = 0
    var alone = 0
    for (thing in things) {
        if ((thing.center - gaze).length() <= thing.radius) continue
        val d = thing.center - view.eye
        val depth = dot(d, view.forward)
        if (depth + thing.radius <= .1f || depth >= gazeDepth) continue
        if (d.length() <= thing.radius) return 1f
        val z = maxOf(depth, .1f)
        // In half-screen-heights from the middle.
        val size = thing.radius / (z * tanHalf)
        val disc = infinityDisc * abs(z - s1) / z
        val r = size + min(min(disc / 2f, SpatialLens.MAX_RADIUS_DP) / (heightDp / 2f), size)
        val x = dot(d, view.right) / (z * tanHalf)
        val y = dot(d, view.up) / (z * tanHalf)
        // Only the samples the disc's box reaches.
        fun sample(at: Float) = (((at + 1f) * SHARE_SAMPLES - 1f) / 2f).toInt().coerceIn(0, SHARE_SAMPLES - 1)
        var covered = 0
        for (i in sample((x - r) / aspect)..sample((x + r) / aspect)) for (j in sample(y - r)..sample(y + r)) {
            val dx = (-1f + (2 * i + 1f) / SHARE_SAMPLES) * aspect - x
            val dy = -1f + (2 * j + 1f) / SHARE_SAMPLES - y
            if (dx * dx + dy * dy > r * r) continue
            covered++
            if (thing.scenery && !together[i * SHARE_SAMPLES + j]) {
                together[i * SHARE_SAMPLES + j] = true
                hidden++
            }
        }
        if (!thing.scenery) alone = maxOf(alone, covered)
    }
    return maxOf(alone, hidden).toFloat() / (SHARE_SAMPLES * SHARE_SAMPLES)
}

/** The orbit that steps around a blocker, kept between frames so it eases in and out. */
internal class SpatialSidestep {
    private var speed = 0f
    private var direction = 0f
    private var lean = 0f
    private var sinceHand = 0f

    /** The keeper turned the camera by [azimuth] degrees: go round their way, not against them. */
    fun turnedByHand(azimuth: Float) {
        if (abs(azimuth) < .01f) return
        lean = if (azimuth < 0f) -1f else 1f
        sinceHand = 0f
        if (direction != 0f && direction != lean) { direction = lean; speed = 0f }
    }

    fun step(
        camera: SpatialCameraState, things: List<SpatialObstacle>, seconds: Float,
        aspect: Float, heightDp: Float, focalMm: Float, tanHalf: Float,
    ): SpatialCameraState {
        if (seconds <= 0f || !seconds.isFinite()) return camera
        sinceHand += seconds
        if (sinceHand > SIDESTEP_LEAN_SECONDS) lean = 0f
        if (camera.mode != SpatialCameraMode.Swarm) return camera
        fun share(turn: Float) = camera.copy(pose = camera.pose.copy(azimuth = camera.pose.azimuth + turn))
            .renderCamera().copy(focalMm = focalMm, tanHalf = tanHalf).blockedShare(things, aspect, heightDp)
        val blocked = share(0f) > if (direction == 0f) SIDESTEP_SHARE else SIDESTEP_CLEAR
        // The keeper's way if they are turning, else the way that opens the view sooner.
        if (blocked && direction == 0f) direction = when {
            lean != 0f -> lean
            share(-SIDESTEP_LOOK_DEGREES) < share(SIDESTEP_LOOK_DEGREES) -> -1f
            else -> 1f
        }
        if (direction == 0f) return camera
        val goal = if (blocked) SIDESTEP_DEGREES_PER_SECOND else 0f
        speed += (goal - speed) * (1f - exp(-seconds * SIDESTEP_EASE))
        if (!blocked && speed < .2f) { speed = 0f; direction = 0f; return camera }
        val turn = direction * speed * seconds
        fun turned(p: SpatialCameraPose) = p.copy(azimuth = ((p.azimuth + turn) % 360f + 540f) % 360f - 180f)
        return camera.copy(pose = turned(camera.pose), target = turned(camera.target))
    }
}

/**
 * What can stand in the way of the view: every creature and note, and the decorative cells, lights and suspended motes the world is built
 * with. A mote is tiny, but one against the lens fills the screen.
 */
internal fun SpatialRenderFrame.occluders(): List<SpatialObstacle> {
    val seed = substrateSeed ?: return obstacles()
    val at = (bodies + spores).map { it.position }
    return obstacles() +
        (nearCells(at, seed, quality) + substrateDeepLayout(at, seed, quality)).map { SpatialObstacle(it.position, it.size, scenery = true) } +
        substrateBokeh(quality, seed).map { SpatialObstacle(it.position, it.radius, scenery = true) } +
        (0..2).flatMap { band -> substrateMotes(band, quality).map { SpatialObstacle(it.position, SUBSTRATE_MOTE_RADII[band], scenery = true) } }
}

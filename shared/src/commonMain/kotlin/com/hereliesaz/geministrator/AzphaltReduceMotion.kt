package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.russhwolf.settings.Settings

/**
 * Process-wide motion setting, a range from none to full ([motionScale], 0..1) rather than a switch. Each platform entry point sets [platformReduceMotion] from its
 * own signal (Android: `Settings.Global.ANIMATOR_DURATION_SCALE == 0`; web: `prefers-reduced-motion`;
 * desktop: the JVM has no portable call, so it asks the system in the background (macOS Reduce motion,
 * GNOME animations, Windows Animation effects: `DesktopOsReduceMotion`) and also follows the
 * `AIVE_REDUCE_MOTION` environment variable or `aive.reduceMotion` system property). The keeper can also turn
 * motion off in Keeper's room › Appearance ([keeperReduceMotion], stored on this device). The two
 * are OR-ed ([effectiveReduceMotion]): the keeper's switch can only turn motion off, never back on
 * against the platform. Looping decorative animations (the mascot terrarium clocks, the creature
 * gallery) freeze on a still frame while [reduceMotion] is on.
 */
object AzphaltMotion {
    private val settings by lazy { Settings() }

    /** The platform's own reduced-motion signal; written only by the platform entry points. It asks for none, not for less. */
    var platformReduceMotion: Boolean by mutableStateOf(false)

    /**
     * How much motion the keeper wants, 0 (none) to 1 (all), remembered on this device. A keeper who had turned Reduce motion on before this
     * was a range gets 0; one who had not gets 1.
     */
    var keeperMotion: Float by mutableStateOf(loadKeeperMotion())
        private set

    /** What the platform and the keeper allow together, 0..1: the platform's request wins, otherwise the keeper's range. */
    val motionScale: Float
        get() = effectiveMotionScale(platformReduceMotion, keeperMotion) * DeviceResources.motionCeiling * MotionFit.scale
        get() = effectiveMotionScale(platformReduceMotion, keeperMotion)

    /** Whether everything holds still: [motionScale] is too small to see. Looping decorative clocks freeze while this is on. */
    val reduceMotion: Boolean
        get() = motionScale < STILL_BELOW

    /** Whether the keeper has the motion all the way down (the old switch's "on"). */
    val keeperReduceMotion: Boolean
        get() = keeperMotion < STILL_BELOW

    fun updateKeeperMotion(scale: Float) {
        val next = scale.coerceIn(0f, 1f)
        keeperMotion = next
        settings.putFloat(KEEPER_MOTION_KEY, next)
    }

    /** The old two-state switch, kept for callers that still have one: on is none, off is all. */
    fun updateKeeperReduceMotion(on: Boolean) = updateKeeperMotion(if (on) 0f else 1f)

    private fun loadKeeperMotion(): Float {
        val stored = settings.getFloat(KEEPER_MOTION_KEY, Float.NaN)
        if (!stored.isNaN()) return stored.coerceIn(0f, 1f)
        return if (settings.getBoolean(KEEPER_REDUCE_MOTION_KEY, false)) 0f else 1f
    }

    /** Below this much motion a thing holds still rather than moving a little. */
    const val STILL_BELOW: Float = 0.05f

    /** From this much motion up, the memory clerks walk the network; below it they stay where they are. */
    const val CLERKS_WALK_FROM: Float = 0.5f

    private const val KEEPER_REDUCE_MOTION_KEY = "aive.appearance.reduce-motion.v1"
    private const val KEEPER_MOTION_KEY = "aive.appearance.motion.v2"
}

/** The motion both allow: none when the platform asks for less, otherwise the keeper's range. */
fun effectiveMotionScale(platformReduceMotion: Boolean, keeperMotion: Float): Float =
    if (platformReduceMotion) 0f else keeperMotion.coerceIn(0f, 1f)

/** The keeper's switch can add reduced motion but never remove the platform's. */
fun effectiveReduceMotion(platformReduceMotion: Boolean, keeperReduceMotion: Boolean): Boolean =
    platformReduceMotion || keeperReduceMotion

/**
 * Pure decision for [AzphaltMotion.reduceMotion]. [animatorDurationScale] is Android's global
 * animator scale (null when unknown); a scale of exactly 0 means the user turned animations off.
 * [systemPrefersReduced] is the platform's explicit reduced-motion preference (for example the
 * CSS `prefers-reduced-motion: reduce` media query).
 */
fun shouldReduceMotion(animatorDurationScale: Float?, systemPrefersReduced: Boolean): Boolean =
    systemPrefersReduced || (animatorDurationScale != null && animatorDurationScale <= 0f)

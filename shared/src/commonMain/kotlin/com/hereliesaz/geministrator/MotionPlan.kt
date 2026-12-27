package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/*
 * How much motion the device can afford, decided the way the memory work is (docs/architecture/SCHEDULING.md): estimate what motion costs,
 * what the device can spare, work out the frame time at each amount and take the most motion that fits. The keeper's range and the strain
 * ceiling ([DeviceResources]) are limits on top of this; the smallest of the three is what is shown.
 */

internal object MotionPlan {
    /** The frame time the world aims for: about 45 frames a second. */
    const val FRAME_BUDGET_MILLIS: Float = 22f

    /** The frame time accepted while battery saver is on: about 30 frames a second. */
    const val SAVER_FRAME_BUDGET_MILLIS: Float = 33f

    /** What full motion adds to a frame until the device has shown otherwise. */
    const val DEFAULT_COST_MILLIS: Float = 8f

    /**
     * The largest motion, 0..1, whose predicted frame time fits [budgetMillis]. A frame costs a base plus motion times [costMillis]: the base is
     * what was measured ([frameMillis] at motion [atScale]) less the motion in it. When the base alone is over budget there is no motion that fits.
     */
    fun fit(frameMillis: Float, atScale: Float, costMillis: Float, budgetMillis: Float): Float {
        if (!frameMillis.isFinite() || frameMillis <= 0f || costMillis <= 0f) return 1f
        val base = (frameMillis - atScale.coerceIn(0f, 1f) * costMillis).coerceAtLeast(0f)
        return ((budgetMillis - base) / costMillis).coerceIn(0f, 1f)
    }

    /** What full motion adds to a frame, from frames measured at full and at half motion; null when either is missing or they say it costs nothing. */
    fun costFrom(fullMillis: Float?, halfMillis: Float?): Float? {
        if (fullMillis == null || halfMillis == null) return null
        return ((fullMillis - halfMillis) / 0.5f).takeIf { it > 0.5f }
    }
}

/**
 * The motion the frames can afford now, learned from the frames the world draws. Windows of [WINDOW_MILLIS] are averaged and filed under the
 * motion they were drawn at; the cost of motion is read from two of them and the most motion that fits the budget is planned. A step down is
 * made at once, a step up only after [RAISE_WINDOWS] steady windows, and only by a change of at least [MIN_STEP], so motion does not flicker.
 */
internal object MotionFit {
    /** The share of full motion the frames can afford: 1 until frames say otherwise. */
    var scale: Float by mutableStateOf(1f)
        private set

    private val averages = HashMap<Int, Float>()
    private var windowMillis = 0f
    private var windowFrames = 0
    private var steady = 0

    /** Back to having seen no frame: the state is shared by the process, so a test must not inherit another's. */
    fun reset() {
        scale = 1f
        averages.clear()
        windowMillis = 0f
        windowFrames = 0
        steady = 0
    }

    /** One frame took [frameMillis] at motion [appliedScale] (what is actually drawn, after every limit). Returns the new plan when it changes. */
    fun observe(frameMillis: Float, appliedScale: Float, powerSaver: Boolean = false): Float? {
        if (!frameMillis.isFinite() || frameMillis <= 0f || appliedScale < AzphaltMotion.STILL_BELOW) return null
        windowMillis += frameMillis
        windowFrames++
        if (windowMillis < WINDOW_MILLIS) return null
        val average = windowMillis / windowFrames
        windowMillis = 0f; windowFrames = 0
        val bucket = (appliedScale * 4f + 0.5f).toInt().coerceIn(0, 4)
        val previous = averages[bucket]
        averages[bucket] = if (previous == null) average else previous + 0.5f * (average - previous)
        val cost = MotionPlan.costFrom(averages[4], averages[2]) ?: MotionPlan.DEFAULT_COST_MILLIS
        val budget = if (powerSaver) MotionPlan.SAVER_FRAME_BUDGET_MILLIS else MotionPlan.FRAME_BUDGET_MILLIS
        val wanted = MotionPlan.fit(average, appliedScale, cost, budget)
        return when {
            wanted < scale - MIN_STEP -> { steady = 0; scale = wanted; scale }
            wanted > scale + MIN_STEP -> if (++steady >= RAISE_WINDOWS) { steady = 0; scale = wanted; scale } else null
            else -> { steady = 0; null }
        }
    }

    const val WINDOW_MILLIS = 2_000f
    const val RAISE_WINDOWS = 4
    const val MIN_STEP = 0.15f
}

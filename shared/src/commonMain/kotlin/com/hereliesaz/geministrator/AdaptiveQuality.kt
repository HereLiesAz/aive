package com.hereliesaz.geministrator

/**
 * Sets how much the world is built with from what the device is doing, instead of "a phone is Lean, a computer is Balanced" for good.
 *
 * It watches the frames the world draws, in windows of [WINDOW_MILLIS]. A device that stays slow ([SLOW_MILLIS] a frame or worse) for
 * [SLOW_WINDOWS] windows steps down to Lean, and stays there: rebuilding the world is itself costly, so it never flips back and forth. A
 * phone that starts Lean and then stays smooth ([FAST_MILLIS] or better) for [FAST_WINDOWS] windows, with at least
 * [RAISE_HEADROOM_BYTES] of memory still free (the Balanced world is about 40 MB and is held twice while it rebuilds), steps up to Balanced,
 * once. Cinematic is the keeper's own choice and is never set or taken away here. Pure: the caller gives it frame times and, when asked, the free memory.
 */
internal class AdaptiveQuality(initial: SpatialQuality) {
    /** The level the world should be built at now: [SpatialQuality.Lean] or [SpatialQuality.Balanced]. */
    var level: SpatialQuality = if (initial == SpatialQuality.Lean) SpatialQuality.Lean else SpatialQuality.Balanced
        private set

    private var lowered = false
    private var windowMillis = 0f
    private var windowFrames = 0
    private var slowWindows = 0
    private var fastWindows = 0

    /**
     * One frame took [frameMillis]. Returns the new level when this frame closed a window that changes it, else null.
     * [headroomBytes] is read only when a step up is otherwise due, so asking for memory costs nothing per frame.
     */
    fun observe(frameMillis: Float, headroomBytes: () -> Long?): SpatialQuality? {
        if (!frameMillis.isFinite() || frameMillis <= 0f) return null
        windowMillis += frameMillis
        windowFrames++
        if (windowMillis < WINDOW_MILLIS) return null
        val average = windowMillis / windowFrames
        windowMillis = 0f; windowFrames = 0
        return when {
            average > SLOW_MILLIS -> {
                fastWindows = 0
                slowWindows++
                if (slowWindows >= SLOW_WINDOWS && level != SpatialQuality.Lean) {
                    slowWindows = 0; lowered = true; level = SpatialQuality.Lean; level
                } else null
            }
            average < FAST_MILLIS -> {
                slowWindows = 0
                fastWindows++
                if (fastWindows >= FAST_WINDOWS && level == SpatialQuality.Lean && !lowered && (headroomBytes() ?: 0L) >= RAISE_HEADROOM_BYTES) {
                    fastWindows = 0; level = SpatialQuality.Balanced; level
                } else null
            }
            else -> { slowWindows = 0; fastWindows = 0; null }
        }
    }

    companion object {
        const val WINDOW_MILLIS = 2_000f
        const val SLOW_MILLIS = 45f
        const val FAST_MILLIS = 22f
        const val SLOW_WINDOWS = 3
        const val FAST_WINDOWS = 4
        const val RAISE_HEADROOM_BYTES = 300L * 1024 * 1024
    }
}

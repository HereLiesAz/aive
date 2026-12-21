package com.hereliesaz.geministrator

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

/** Which way a finger swept: toward the left edge, toward the right edge, or not enough (or not sideways enough) to count. */
internal enum class SwipeSide { None, Left, Right }

/** What a sideways swipe on a window does. */
internal enum class WindowSwipe { None, Dismiss, Back }

/**
 * Windows are moved sideways, never up and down: a vertical drag belongs to whatever scrolls inside the window. This is the pure rule the
 * gesture code asks; it holds no state and knows nothing of the screen.
 */
internal object SideSwipe {
    /** How far a finger must travel sideways, in dp, before it counts as a swipe. */
    const val THRESHOLD_DP = 72f

    /** A swipe must be this much more sideways than up and down, so a diagonal scroll never closes a window. */
    const val SIDEWAYS_RATIO = 1.5f

    /** A flick faster than this, in dp per second, counts as a swipe even when it travelled less than [THRESHOLD_DP]. */
    const val FLING_DP_PER_SECOND = 500f

    /** A flick still has to travel this fraction of the threshold, so a tremor or a tap's jitter is never a swipe. */
    const val FLING_MIN_TRAVEL = .25f

    /**
     * The side [dx] and [dy] (pixels, summed over a gesture) sweep toward, or [SwipeSide.None] when too steep or short of [threshold]. A flick
     * also counts: [velocityX] (pixels per second at lift, signed like [dx]) of at least [flingVelocity] in the direction of [dx], over at
     * least [FLING_MIN_TRAVEL] of the threshold. Left and right are judged alike, by magnitude; only the sign of [dx] picks the side.
     */
    fun side(dx: Float, dy: Float, threshold: Float, velocityX: Float = 0f, flingVelocity: Float = Float.POSITIVE_INFINITY): SwipeSide {
        if (dx == 0f || abs(dx) < abs(dy) * SIDEWAYS_RATIO) return SwipeSide.None
        val far = abs(dx) >= threshold
        val flicked = abs(dx) >= threshold * FLING_MIN_TRAVEL && abs(velocityX) >= flingVelocity && (velocityX < 0f) == (dx < 0f)
        return if (!far && !flicked) SwipeSide.None else if (dx < 0f) SwipeSide.Left else SwipeSide.Right
    }

    /** The finger's running speed after a move of [dx] pixels over [dtMillis]: the new sample weighs half, so one jittery frame cannot decide. */
    fun blendVelocity(previous: Float, dx: Float, dtMillis: Long): Float =
        if (dtMillis <= 0L) previous else (previous + dx * 1000f / dtMillis) / 2f

    /**
     * What a swipe [side] does to a window: a swipe to the left dismisses it; a swipe to the right goes back to the window it was opened
     * from, or, with none ([hasParent] false), dismisses it as well, so either sweep puts a top-level window away.
     */
    fun action(side: SwipeSide, hasParent: Boolean): WindowSwipe = when (side) {
        SwipeSide.None -> WindowSwipe.None
        SwipeSide.Left -> WindowSwipe.Dismiss
        SwipeSide.Right -> if (hasParent) WindowSwipe.Back else WindowSwipe.Dismiss
    }

    /** How far a window follows the finger: it trails at 60 percent, and fades a little, never to nothing. Pixels in, pixels out. */
    fun follow(dx: Float): Float = dx * .6f

    /** The window's opacity at [dx] of travel against [threshold]: down to 40 percent. */
    fun fade(dx: Float, threshold: Float): Float = 1f - min(.6f, abs(dx) / (threshold * 6f))
}

/**
 * Lets a sideways sweep act on the content under it. [onSwipe] is told which [SwipeSide] was swept once the finger lifts; with [follow] the
 * content trails the finger meanwhile. Only horizontal movement is taken: vertical movement is left to scrolling children.
 */
internal fun Modifier.sideSwipe(follow: Boolean = true, onSwipe: (SwipeSide) -> Unit): Modifier = composed {
    val threshold = with(LocalDensity.current) { SideSwipe.THRESHOLD_DP.dp.toPx() }
    val fling = with(LocalDensity.current) { SideSwipe.FLING_DP_PER_SECOND.dp.toPx() }
    var travelled by remember { mutableFloatStateOf(0f) }
    var velocity by remember { mutableFloatStateOf(0f) }
    val latest by rememberUpdatedState(onSwipe)
    this
        .graphicsLayer {
            if (follow) { translationX = SideSwipe.follow(travelled); alpha = SideSwipe.fade(travelled, threshold) }
        }
        .pointerInput(threshold, fling) {
            detectHorizontalDragGestures(
                onDragStart = { velocity = 0f },
                onDragEnd = { val side = SideSwipe.side(travelled, 0f, threshold, velocity, fling); travelled = 0f; velocity = 0f; if (side != SwipeSide.None) latest(side) },
                onDragCancel = { travelled = 0f; velocity = 0f },
                onHorizontalDrag = { change, dx ->
                    change.consume(); travelled += dx
                    velocity = SideSwipe.blendVelocity(velocity, dx, change.uptimeMillis - change.previousUptimeMillis)
                },
            )
        }
}

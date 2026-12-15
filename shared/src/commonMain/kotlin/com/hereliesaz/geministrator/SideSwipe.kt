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

    /** The side [dx] and [dy] (pixels, summed over a gesture) sweep toward, or [SwipeSide.None] when short of [threshold] or too steep. */
    fun side(dx: Float, dy: Float, threshold: Float): SwipeSide = when {
        abs(dx) < threshold || abs(dx) < abs(dy) * SIDEWAYS_RATIO -> SwipeSide.None
        dx < 0f -> SwipeSide.Left
        else -> SwipeSide.Right
    }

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
    var travelled by remember { mutableFloatStateOf(0f) }
    val latest by rememberUpdatedState(onSwipe)
    this
        .graphicsLayer {
            if (follow) { translationX = SideSwipe.follow(travelled); alpha = SideSwipe.fade(travelled, threshold) }
        }
        .pointerInput(threshold) {
            detectHorizontalDragGestures(
                onDragEnd = { val side = SideSwipe.side(travelled, 0f, threshold); travelled = 0f; if (side != SwipeSide.None) latest(side) },
                onDragCancel = { travelled = 0f },
                onHorizontalDrag = { change, dx -> change.consume(); travelled += dx },
            )
        }
}

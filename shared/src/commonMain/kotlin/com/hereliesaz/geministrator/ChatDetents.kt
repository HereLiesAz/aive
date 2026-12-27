package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.RectangleShape
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.chat_resize
import com.hereliesaz.geministrator.resources.chat_shorter
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import com.hereliesaz.geministrator.resources.chat_show
import com.hereliesaz.geministrator.resources.chat_taller
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * The heights the chat can stand at, as fractions of the room the prompts have. The keeper sweeps the handle above the chat sideways (or taps it,
 * which steps up and, past the tallest, back to the lowest) to settle it at one. Whatever the detent, the controls under the chat keep
 * [RESERVE] of room, so what the keeper must decide is never pushed off the screen by what was said.
 */
internal object ChatDetents {
    val fractions = listOf(0.3f, 0.6f, 0.9f)

    /** The detent the chat opens at: the height it always had. */
    const val DEFAULT = 1

    /** Room kept for what stands under the chat: the feed, or Rest and Stop. */
    val RESERVE = 96.dp

    /** What the prompts' column takes besides the chat and the controls: its padding, the handle and the gaps between. The room the chat is given leaves it out. */
    val CHROME = 96.dp

    /** Blank room kept under the last line of the log when it is scrolled to the end, so the text does not sit on the edge and look as if there were more below. */
    val BOTTOM_SPACE = 16.dp

    /** The least a window opening over the chat squeezes it to: its handle and a line or two. */
    val YIELD_FLOOR = 120.dp

    /** The gap between the windows over the chat and the chat. */
    val WINDOW_GAP = 16.dp

    /** The tallest the chat ever stands within [available]: what the controls under it leave. The detents and a dragging finger share this one limit. */
    fun ceiling(available: Dp): Dp = (available - RESERVE).coerceAtLeast(0.dp)

    /**
     * The height cap at [index] within [available] (the room under the HUD's top, less [CHROME]). When windows stand over the chat and want
     * [windowsWant] (never pressed below [windowsFloor]) more than [index] leaves them, the chat steps down to the tallest detent that
     * leaves them all of it, else to the lowest (less again, never below [YIELD_FLOOR], where their floor needs it). The chosen detent
     * itself is not changed, so closing the windows gives the height back.
     */
    fun height(index: Int, available: Dp, windowsWant: Dp = 0.dp, windowsFloor: Dp = 0.dp): Dp {
        val chosen = index.coerceIn(fractions.indices)
        fun at(i: Int) = minOf(available * fractions[i], ceiling(available))
        if (windowsWant <= 0.dp) return at(chosen)
        val shared = (available - RESERVE - WINDOW_GAP).coerceAtLeast(0.dp)
        (chosen downTo 0).firstOrNull { at(it) + windowsWant <= shared }?.let { return at(it) }
        return minOf(at(0), shareRoom(shared, listOf(at(chosen), windowsWant), listOf(YIELD_FLOOR, windowsFloor)).first())
    }

    /**
     * The least height the chat holds at [index] within [available]: the whole cap. Once the keeper has chosen a height the chat stands
     * there, with empty room above the newest line if need be, and is never clamped to what there is to show.
     */
    fun minHeight(index: Int, available: Dp, windowsWant: Dp = 0.dp, windowsFloor: Dp = 0.dp): Dp =
        if (index == COLLAPSED || index == HIDDEN) 0.dp else height(index, available, windowsWant, windowsFloor)

    /** The chat folded away: the log is not drawn, only the handle stays. What waits on the keeper (the asks and the feed) is never folded. */
    const val COLLAPSED = -1

    /** The chat closed: no log, handle, prompt box or footer is drawn, and the world and the HUD use the room. The mailbox link, or something that needs the keeper, opens it. */
    const val HIDDEN = -2

    /** What an ask (or a creature that needs the keeper) arriving does to the chat: a closed or folded chat opens at the default; an open one stays. */
    fun afterAsk(index: Int): Int = if (index == HIDDEN || index == COLLAPSED) DEFAULT else index

    /** A tap: one detent up; from the tallest, the chat folds away; from folded, back to the lowest. */
    fun next(index: Int): Int = when {
        index == COLLAPSED || index == HIDDEN -> 0
        index >= fractions.lastIndex -> COLLAPSED
        else -> index + 1
    }

    /** A sweep to the left: one detent taller; from folded, open at the lowest; from the tallest, it stays (a tap is what folds). */
    fun taller(index: Int): Int = when {
        index == COLLAPSED || index == HIDDEN -> 0
        else -> (index + 1).coerceAtMost(fractions.lastIndex)
    }

    /** A sweep to the right: one detent shorter; from the lowest, the chat folds away; folded, it stays. */
    fun shorter(index: Int): Int = when {
        index == COLLAPSED || index == HIDDEN -> index
        index <= 0 -> COLLAPSED
        else -> index - 1
    }

    /** How far ahead a fling carries the chat's edge, in seconds: the release height is projected this far along the release velocity before it settles. */
    const val FLING_PROJECTION_SECONDS = 0.15f

    /**
     * Where a vertical drag released at [height] with [velocityDpPerSecond] (screen y, so a negative velocity is a flick upward and grows the chat) settles:
     * the detent whose height is nearest the release height projected along the fling. [heights] holds each detent's height by index; a release nearer zero than the lowest
     * detent closes the chat ([HIDDEN]): dragging the handle down past the lowest detent hides it. A fold is a tap or a sweep.
     */
    fun settle(height: Dp, velocityDpPerSecond: Float, heights: List<Dp>): Int {
        val projected = height.value - velocityDpPerSecond * FLING_PROJECTION_SECONDS
        var best = HIDDEN
        var bestGap = abs(projected)
        for (i in heights.indices) {
            val gap = abs(projected - heights[i].value)
            if (gap < bestGap) { best = i; bestGap = gap }
        }
        return best
    }

    /**
     * How far a finger moved vertically between two events, measured in the screen's frame: a pointer's own position is local to the handle,
     * and the handle rides the chat's top edge, which moves as the chat is resized. Read locally, the edge's own motion is subtracted
     * from the finger's and a drag up keeps cancelling itself; adding the handle's origin ([originY]) to each reading takes that out.
     */
    fun fingerDy(previousLocalY: Float, previousOriginY: Float, localY: Float, originY: Float): Float =
        (localY + originY) - (previousLocalY + previousOriginY)

    /** Where a sideways sweep leaves the chat: left is taller, right is shorter, anything else changes nothing. Vertical drags on the handle are read by [settle]; on the log they scroll it. */
    fun swiped(index: Int, side: SwipeSide): Int = when (side) {
        SwipeSide.Left -> taller(index)
        SwipeSide.Right -> shorter(index)
        SwipeSide.None -> index
    }
}

/** The handle's touch target: tall enough for a thumb, with the drawn bar centred in it. */
internal val HANDLE_HEIGHT = 48.dp

/** The handle on the chat's top edge: sweep it sideways (left for a taller chat, right for a shorter) or tap it to step through the detents. A vertical drag moves the chat's top edge with the finger and settles at the nearest detent on release (a fling is respected). */
@Composable
internal fun ChatDetentHandle(
    detent: Int,
    onDetent: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragStop: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var origin by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val onDragStartRef by rememberUpdatedState(onDragStart)
    val onDragRef by rememberUpdatedState(onDrag)
    val onDragStopRef by rememberUpdatedState(onDragStop)
    val resizeLabel = stringResource(Res.string.chat_resize)
    val tallerLabel = stringResource(Res.string.chat_taller)
    val shorterLabel = stringResource(Res.string.chat_shorter)
    Box(
        modifier.fillMaxWidth().height(HANDLE_HEIGHT)
            .semantics {
                contentDescription = resizeLabel
                customActions = listOf(
                    CustomAccessibilityAction(tallerLabel) { onDetent(ChatDetents.taller(detent)); true },
                    CustomAccessibilityAction(shorterLabel) { onDetent(ChatDetents.shorter(detent)); true },
                )
            }
            .onGloballyPositioned { origin = it }
            .pointerInput(Unit) {
                // The drag is read in the screen's frame (ChatDetents.fingerDy): the handle moves with the chat's top edge as the chat grows.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun originY() = origin?.takeIf { it.isAttached }?.boundsInRoot()?.top ?: 0f
                    var lastLocal = down.position.y
                    var lastOrigin = originY()
                    var total = 0f
                    var dragging = false
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, androidx.compose.ui.geometry.Offset(0f, lastLocal + lastOrigin))
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        val o = originY()
                        val dy = ChatDetents.fingerDy(lastLocal, lastOrigin, change.position.y, o)
                        lastLocal = change.position.y; lastOrigin = o
                        tracker.addPosition(change.uptimeMillis, androidx.compose.ui.geometry.Offset(0f, lastLocal + o))
                        if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                            if (dragging) { onDragStopRef(tracker.calculateVelocity().y); change.consume() }
                            break
                        }
                        total += dy
                        if (!dragging && abs(total) > viewConfiguration.touchSlop) { dragging = true; onDragStartRef(); onDragRef(total) }
                        else if (dragging) onDragRef(dy)
                        if (dragging) change.consume()
                    }
                }
            }
            .sideSwipe(follow = false) { side -> onDetent(ChatDetents.swiped(detent, side)) }
            .tappable({ onDetent(ChatDetents.next(detent)) }, label = stringResource(if (detent == ChatDetents.COLLAPSED) Res.string.chat_show else Res.string.chat_taller)),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(40.dp).height(4.dp).background(HudDim, RectangleShape))
    }
}

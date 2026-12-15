package com.hereliesaz.geministrator

import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.chat_resize
import com.hereliesaz.geministrator.resources.chat_show
import com.hereliesaz.geministrator.resources.chat_taller
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * The heights the chat can stand at, as fractions of the room the prompts have. The keeper drags the handle above the chat (or taps it,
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

    /**
     * The height cap at [index] within [available] (the room under the HUD's top, less [CHROME]). When windows stand over the chat they want
     * [windowsWant] and are never pressed below [windowsFloor]: the chat and they share what is left above the controls, the larger trimmed
     * to one level, so opening a window resizes the chat (never below [YIELD_FLOOR]) and closing it gives the height back.
     */
    fun height(index: Int, available: Dp, windowsWant: Dp = 0.dp, windowsFloor: Dp = 0.dp): Dp {
        val want = minOf(available * fractions[index.coerceIn(fractions.indices)], available - RESERVE).coerceAtLeast(0.dp)
        if (windowsWant <= 0.dp) return want
        val shared = (available - RESERVE - WINDOW_GAP).coerceAtLeast(0.dp)
        return shareRoom(shared, listOf(want, windowsWant), listOf(YIELD_FLOOR, windowsFloor)).first()
    }

    /**
     * The least height the chat holds at [index] within [available]: the whole cap. Once the keeper has chosen a height the chat stands
     * there, with empty room above the newest line if need be, and is never clamped to what there is to show.
     */
    fun minHeight(index: Int, available: Dp, windowsWant: Dp = 0.dp, windowsFloor: Dp = 0.dp): Dp =
        if (index == COLLAPSED) 0.dp else height(index, available, windowsWant, windowsFloor)

    /** The chat folded away: the log is not drawn, only the handle stays. What waits on the keeper (the asks and the feed) is never folded. */
    const val COLLAPSED = -1

    /** A tap: one detent up; from the tallest, the chat folds away; from folded, back to the lowest. */
    fun next(index: Int): Int = when {
        index == COLLAPSED -> 0
        index >= fractions.lastIndex -> COLLAPSED
        else -> index + 1
    }

    /** Where a drag of [dragPx] (negative is up) from [index] settles, in a room of [availablePx]: the detent nearest the dragged height. */
    fun settle(index: Int, dragPx: Float, availablePx: Float): Int {
        if (availablePx <= 0f) return index
        val from = if (index == COLLAPSED) 0f else fractions[index.coerceIn(fractions.indices)]
        val target = from - dragPx / availablePx
        // Dragged below the lowest detent by more than half of it, the chat folds away.
        if (target < fractions.first() / 2) return COLLAPSED
        return fractions.indices.minByOrNull { abs(fractions[it] - target) } ?: index
    }
}

/** The handle's touch target: tall enough for a thumb, with the drawn bar centred in it. */
internal val HANDLE_HEIGHT = 48.dp

/** The handle on the chat's top edge: drag it up for a taller chat, down for a shorter; tap to step through the detents. */
@Composable
internal fun ChatDetentHandle(detent: Int, availablePx: Float, onDetent: (Int) -> Unit, modifier: Modifier = Modifier) {
    var dragged by remember { mutableFloatStateOf(0f) }
    val resizeLabel = stringResource(Res.string.chat_resize)
    Box(
        modifier.fillMaxWidth().height(HANDLE_HEIGHT)
            .semantics { contentDescription = resizeLabel }
            .draggable(
                rememberDraggableState { dragged += it }, Orientation.Vertical, startDragImmediately = true,
                onDragStopped = { onDetent(ChatDetents.settle(detent, dragged, availablePx)); dragged = 0f },
            )
            .clickable(onClickLabel = stringResource(if (detent == ChatDetents.COLLAPSED) Res.string.chat_show else Res.string.chat_taller), role = Role.Button) { onDetent(ChatDetents.next(detent)) },
            .clickable(onClickLabel = if (detent == ChatDetents.COLLAPSED) "Show the chat" else "Make the chat taller", role = Role.Button) { onDetent(ChatDetents.next(detent)) },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(40.dp).height(4.dp).background(HudDim, RoundedCornerShape(2.dp)))
    }
}

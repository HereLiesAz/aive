package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

/** The dialogs the [DialogManager] stacks over the bottom of a phone's world. */
internal enum class DialogId { Place, Queen, Note }

/** The space kept between stacked dialogs. */
internal val DIALOG_GAP = 8.dp

/** How many dialogs fit in [room] at the least height each is given; at least one, however little room there is. */
internal fun dialogCapacity(room: Dp, floor: Dp = HUD_SHEET_FLOOR, gap: Dp = DIALOG_GAP): Int =
    if (room < floor) 1 else ((room + gap) / (floor + gap)).toInt().coerceAtLeast(1)

/**
 * The height each dialog stands, top to bottom, given the height each would like ([natural]) and the [room] they share. What fits stays
 * as it is; when it does not, the tallest are trimmed to one common level (never below [floor]) so the short ones keep all of theirs.
 */
internal fun dialogHeights(room: Dp, natural: List<Dp>, floor: Dp = HUD_SHEET_FLOOR, gap: Dp = DIALOG_GAP): List<Dp> {
    if (natural.isEmpty()) return emptyList()
    val avail = room.value - gap.value * (natural.size - 1)
    if (natural.sumOf { it.value.toDouble() } <= avail) return natural
    var remaining = avail; var left = natural.size; var level = remaining / left
    for (h in natural.map { it.value }.sorted()) {
        if (left == 0) break
        level = remaining / left
        if (h <= level) { remaining -= h; left-- } else break
    }
    val cap = maxOf(level, floor.value)
    return natural.map { min(it.value, cap).dp }
}

/** The dialogs to close so that no more than [capacity] stay: the least recently interacted with first, never [keep] (the one just opened). */
internal fun dialogsToClose(touched: Map<DialogId, Long>, capacity: Int, keep: DialogId? = null): List<DialogId> =
    touched.entries.filter { it.key != keep }.sortedBy { it.value }.take((touched.size - capacity).coerceAtLeast(0)).map { it.key }

/**
 * Whether a vertical gesture on a dialog dismisses it. [pull] is how far the gesture pushed past what the content could scroll (all of it,
 * when the content fits), [velocity] its speed at release; both in pixels. A long pull dismisses; so does a flick that pushed at all, so
 * a fling that merely carries scrolling content to its end (no pull) never does.
 */
internal fun dismissedByGesture(pull: Float, velocity: Float, pullLimit: Float, flick: Float = 1_000f): Boolean =
    abs(pull) > pullLimit || (pull != 0f && abs(velocity) > flick)

/**
 * Which dialogs are open over the bottom of a phone's world, in the order they opened, and who has been touched last. The [DialogDock]
 * gives them non-overlapping room; when the room cannot hold another, the one least recently interacted with is closed (its owner is told).
 */
internal class DialogManager {
    private class Slot(val opened: Long, var touched: Long, var onClose: () -> Unit, content: @Composable () -> Unit) {
        var content by mutableStateOf(content)
    }

    private val slots = mutableStateMapOf<DialogId, Slot>()
    private var clock = 0L

    /** The height the dock has, less the HUD's top: what the open dialogs share. */
    var room by mutableStateOf(10_000.dp)

    /** The open dialogs, in the order they opened (top to bottom in the dock). */
    val open: List<DialogId> get() = slots.entries.sortedBy { it.value.opened }.map { it.key }

    fun contentOf(id: DialogId): (@Composable () -> Unit)? = slots[id]?.content

    /** Opens [id], or refreshes what it shows if it is open; opening may close the least recently touched to make room. */
    fun present(id: DialogId, onClose: () -> Unit, content: @Composable () -> Unit) {
        val slot = slots[id]
        if (slot == null) { clock++; slots[id] = Slot(clock, clock, onClose, content); settle(id) }
        else { slot.onClose = onClose; slot.content = content }
    }

    /** [id] was interacted with. */
    fun touch(id: DialogId) { slots[id]?.touched = ++clock }

    /** [id] is gone; its owner closed it. */
    fun dismiss(id: DialogId) { slots.remove(id) }

    /** [id] is closed by the keeper's gesture: told to its owner. */
    fun close(id: DialogId) { slots.remove(id)?.onClose?.invoke() }

    /** Everything is put away (something modal opened over it). */
    fun closeAll() { val all = slots.values.toList(); slots.clear(); all.forEach { it.onClose() } }

    /** Closes the least recently touched until what is open fits the [room]. */
    fun settle(keep: DialogId? = null) {
        for (id in dialogsToClose(slots.mapValues { it.value.touched }, dialogCapacity(room), keep)) close(id)
    }
}

internal val LocalDialogs = compositionLocalOf<DialogManager?> { null }

/** Shows [content] as dialog [id] in the dock where there is a manager; in place where there is none. [onClose] is how the owner shuts it. */
@Composable
internal fun PresentDialog(id: DialogId, onClose: () -> Unit, content: @Composable () -> Unit) {
    val manager = LocalDialogs.current
    if (manager == null) { content(); return }
    SideEffect { manager.present(id, onClose, content) }
    DisposableEffect(manager, id) { onDispose { manager.dismiss(id) } }
}

/**
 * Where the open dialogs stand: stacked from the bottom in the order they opened, each as tall as its content up to its share of the room
 * (see [dialogHeights]), so none is drawn through another. A touch marks a dialog as used; a flick up or down, or a long pull, past what its
 * content can scroll closes it. Fill the room above the prompts with it.
 */
@Composable
internal fun DialogDock(manager: DialogManager, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val room = manager.room
    LaunchedEffect(room) { manager.settle() }
    Layout(
        content = {
            CompositionLocalProvider(LocalSheetReserve provides 0.dp) {
                for (id in manager.open) key(id) { DockedDialog(manager, id) { manager.contentOf(id)?.invoke() } }
            }
        },
        modifier = modifier.onSizeChanged { manager.room = with(density) { it.height.toDp() } },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = DIALOG_GAP.roundToPx()
        val natural = measurables.map { it.maxIntrinsicHeight(width).toDp() }
        val heights = dialogHeights(constraints.maxHeight.toDp(), natural)
        val placed = measurables.mapIndexed { i, m -> m.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = heights[i].roundToPx())) }
        layout(width, constraints.maxHeight) {
            var y = constraints.maxHeight
            for (p in placed.asReversed()) { y -= p.height; p.place(0, y); y -= gap }
        }
    }
}

@Composable
private fun DockedDialog(manager: DialogManager, id: DialogId, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    var pull by remember { mutableFloatStateOf(0f) }
    val limit = with(density) { 64.dp.toPx() }
    val connection = remember(manager, id, limit) {
        object : NestedScrollConnection {
            // What the content could not scroll is the dialog's: it follows the finger.
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
                pull += available.y
                return Offset(0f, available.y)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val gone = dismissedByGesture(pull, available.y, limit)
                pull = 0f
                if (gone) manager.close(id)
                return Velocity.Zero
            }
        }
    }
    Box(
        Modifier.nestedScroll(connection)
            .graphicsLayer { translationY = pull * .6f; alpha = 1f - min(.6f, abs(pull) / (limit * 6f)) }
            .pointerInput(manager, id) {
                awaitPointerEventScope { while (true) { if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.changedToDown() }) manager.touch(id) } }
            },
    ) { content() }
}

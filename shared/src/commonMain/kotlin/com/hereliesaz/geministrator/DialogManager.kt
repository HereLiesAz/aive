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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.dialog_close
import com.hereliesaz.geministrator.resources.settings_back
import androidx.compose.runtime.rememberUpdatedState
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

/** The dialogs the [DialogManager] stacks over the bottom of a phone's world; on a desktop window, the popup windows it holds in the left column ([DesktopWindowStack]). */
internal enum class DialogId { Place, Queen, Note, Creature, View, Search, Fork }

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

/** The least room [count] dialogs hold between them: a floor each and the gaps between. None for none. */
internal fun dialogsFloor(count: Int, floor: Dp = HUD_SHEET_FLOOR, gap: Dp = DIALOG_GAP): Dp =
    if (count <= 0) 0.dp else floor * count + gap * (count - 1)

/**
 * How [room] is shared by parties that each want [wants] and are never pressed below [floors] (a floor is never more than its own want). What
 * fits stays as it is; when it does not, the largest are trimmed to one common level so the smaller keep all of theirs. This is what lets the chat
 * and the windows over it give way to each other: neither is closed or covered, both are resized. If the floors alone exceed the room, they are
 * what each gets.
 */
internal fun shareRoom(room: Dp, wants: List<Dp>, floors: List<Dp>): List<Dp> {
    if (wants.isEmpty()) return emptyList()
    val want = wants.map { it.value.coerceAtLeast(0f) }
    val floor = want.mapIndexed { i, w -> floors.getOrElse(i) { 0.dp }.value.coerceIn(0f, w) }
    if (want.sum() <= room.value) return wants
    var lo = 0f; var hi = want.max()
    repeat(32) {
        val mid = (lo + hi) / 2
        val used = want.indices.sumOf { mid.coerceIn(floor[it], want[it]).toDouble() }
        if (used > room.value) hi = mid else lo = mid
    }
    return want.indices.map { lo.coerceIn(floor[it], want[it]).dp }
}

/** The dialogs to close so that no more than [capacity] stay: the least recently interacted with first, never [keep] (the one just opened). */
internal fun dialogsToClose(touched: Map<DialogId, Long>, capacity: Int, keep: DialogId? = null): List<DialogId> =
    touched.entries.filter { it.key != keep }.sortedBy { it.value }.take((touched.size - capacity).coerceAtLeast(0)).map { it.key }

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

    /** The height the open dialogs would like together, the gaps between them included: reported by the dock, and what the chat under it gives way to. */
    var wanted by mutableStateOf(0.dp)

    /** How tall the chat stands now. What it stands above its floor is room the dialogs may take, so opening one resizes the chat before it closes another. */
    var chatHeight by mutableStateOf(0.dp)

    /** What the open dialogs want (nothing when none is open). */
    val wantedHeight: Dp get() = if (slots.isEmpty()) 0.dp else wanted

    /** The least the open dialogs can be given. */
    val floorHeight: Dp get() = dialogsFloor(slots.size)

    /** The room the dialogs could have: the dock's, and what the chat can give up. Dock plus chat is constant as the one grows and the other shrinks. */
    val capacityRoom: Dp get() = room + (chatHeight - ChatDetents.YIELD_FLOOR).coerceAtLeast(0.dp)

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

    /**
     * The ways back a window has opened inside itself (a section, a page), innermost last. A window with one has a parent standing. Keyed by
     * its [DialogId] where it is docked, else by the [BackSurface] it is (Settings, or a place or the queen's card in a desktop column).
     */
    private val backs = mutableStateMapOf<Any, List<() -> Unit>>()

    /** Whether [id] has a parent window to go back to. */
    fun hasParent(id: Any): Boolean = backs[id].orEmpty().isNotEmpty()

    /** [id] opened a child page inside itself; [back] returns to the page it came from. Returns what undoes it. */
    fun pushBack(id: Any, back: () -> Unit): () -> Unit {
        backs[id] = backs[id].orEmpty() + back
        return { backs[id] = backs[id].orEmpty() - back }
    }

    /** Goes back one page in [id]; false when there is none. */
    fun back(id: Any): Boolean {
        val back = backs[id].orEmpty().lastOrNull() ?: return false
        back(); return true
    }

    /** A sideways sweep on [id]: to the right goes back where there is a parent, anything else that counts closes it (see [SideSwipe.action]). */
    fun swiped(id: DialogId, side: SwipeSide) {
        when (SideSwipe.action(side, hasParent(id))) {
            WindowSwipe.None -> Unit
            WindowSwipe.Back -> if (!back(id)) close(id)
            WindowSwipe.Dismiss -> close(id)
        }
    }

    /** [id] is closed by the keeper's gesture: told to its owner. */
    fun close(id: DialogId) { slots.remove(id)?.onClose?.invoke() }

    /** Everything is put away (something modal opened over it). */
    fun closeAll() { val all = slots.values.toList(); slots.clear(); all.forEach { it.onClose() } }

    /** Closes the least recently touched until what is open fits the [room]. */
    fun settle(keep: DialogId? = null) {
        for (id in dialogsToClose(slots.mapValues { it.value.touched }, dialogCapacity(capacityRoom), keep)) close(id)
    }
}

internal val LocalDialogs = compositionLocalOf<DialogManager?> { null }

/** The dock window the content being composed stands in, when it stands in one. */
internal val LocalDockedDialog = compositionLocalOf<DialogId?> { null }

/** The surface the content being composed is, for Back and Escape, where it stands in no dock window. */
internal val LocalBackSurface = compositionLocalOf<BackSurface?> { null }

/**
 * Says that this part of a window is a child page of it, and [onBack] returns to the page before: while it is composed, system Back and Escape
 * step back instead of closing the window, a sweep to the right on a docked window does the same, and TalkBack gets a Back action.
 */
@Composable
internal fun BackFromHere(onBack: () -> Unit) {
    val manager = LocalDialogs.current ?: return
    val id: Any = LocalDockedDialog.current ?: LocalBackSurface.current ?: return
    val latest = rememberUpdatedState(onBack)
    DisposableEffect(manager, id) { val undo = manager.pushBack(id) { latest.value() }; onDispose { undo() } }
}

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
 * (see [dialogHeights]), so none is drawn through another. A touch marks a dialog as used; a sweep sideways closes it (vertical
 * drags are left to what scrolls inside). Fill the room above the prompts with it.
 */
@Composable
internal fun DialogDock(manager: DialogManager, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val room = manager.capacityRoom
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
        // What they would like, whatever the room: the chat gives way to it. (Their own height does not depend on the room, so this settles.)
        val wanted = if (natural.isEmpty()) 0.dp else natural.fold(0.dp) { sum, h -> sum + h } + DIALOG_GAP * (natural.size - 1)
        if (abs((wanted - manager.wanted).value) > .5f) manager.wanted = wanted
        val heights = dialogHeights(constraints.maxHeight.toDp(), natural)
        // Each window's id rides on its own measurable: one closed between composing and measuring (a BoxWithConstraints above drops its
        // PresentDialog during layout) leaves the manager's list shorter than what is composed, so the list is never indexed here.
        val placed = measurables.mapIndexed { i, m -> val w = minOf(width, DialogWidths.of(m.layoutId as DialogId).roundToPx()); m.measure(Constraints(minWidth = w, maxWidth = w, maxHeight = heights[i].roundToPx())) }
        layout(width, constraints.maxHeight) {
            var y = constraints.maxHeight
            for (p in placed.asReversed()) { y -= p.height; p.place(0, y); y -= gap }
        }
    }
}

@Composable
private fun DockedDialog(manager: DialogManager, id: DialogId, content: @Composable () -> Unit) {
    val close = stringResource(Res.string.dialog_close)
    val back = stringResource(Res.string.settings_back)
    Box(
        Modifier
            .layoutId(id)
            // A sweep sideways puts the window away; vertical drags are never taken, so what scrolls inside keeps them (see [SideSwipe]).
            .sideSwipe { side -> manager.swiped(id, side) }
            .semantics {
                customActions = buildList {
                    if (manager.hasParent(id)) add(CustomAccessibilityAction(back) { manager.back(id) })
                    add(CustomAccessibilityAction(close) { manager.close(id); true })
                }
            }
            .pointerInput(manager, id) {
                awaitPointerEventScope { while (true) { if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.changedToDown() }) manager.touch(id) } }
            },
    ) { CompositionLocalProvider(LocalDockedDialog provides id) { content() } }
}

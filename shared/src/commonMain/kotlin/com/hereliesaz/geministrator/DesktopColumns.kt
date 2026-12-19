package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * A desktop window has three columns: the popup windows at the left (places, a creature's card, a note, the camera's controls, the memory
 * search), the chat in the middle and nothing else, and the dialogs that hold lists of options at the right (Settings, what waits on the
 * keeper, the queen's card). The side columns share their own height among what stands in them and never make room for the chat.
 * A phone keeps its one dock (DialogManager) and none of this.
 */

/** How wide each of the three columns stands in a window. */
internal data class DesktopColumnWidths(val side: Dp, val chat: Dp)

internal val DESKTOP_SIDE_WIDTH = 440.dp
internal val DESKTOP_SIDE_MIN = 320.dp
internal val DESKTOP_CHAT_MAX = 640.dp
internal val DESKTOP_CHAT_MIN = 480.dp

/** The margin between a side column and the window's edge. */
internal val DESKTOP_EDGE = 24.dp

/** The gap kept between a side column and the chat. */
internal val DESKTOP_GAP = 16.dp

/** The top of the side columns: under the HUD's bar. */
internal val DESKTOP_COLUMN_TOP = 80.dp

/**
 * The widths in a window [window] wide. The chat is centred, so a side column is as wide as [DESKTOP_SIDE_WIDTH] allows while the chat keeps
 * [DESKTOP_CHAT_MIN] or more (up to [DESKTOP_CHAT_MAX]); a window narrower than that narrows the side columns, not below [DESKTOP_SIDE_MIN].
 * Narrower still, the chat keeps [DESKTOP_CHAT_MIN] and the side columns are over its edges rather than the other way round.
 */
internal fun desktopColumnWidths(window: Dp): DesktopColumnWidths {
    val beside = (DESKTOP_EDGE + DESKTOP_GAP) * 2
    val roomForChat = window - beside - DESKTOP_SIDE_WIDTH * 2
    if (roomForChat >= DESKTOP_CHAT_MIN) return DesktopColumnWidths(DESKTOP_SIDE_WIDTH, minOf(roomForChat, DESKTOP_CHAT_MAX))
    val side = ((window - beside - DESKTOP_CHAT_MIN) / 2).coerceIn(DESKTOP_SIDE_MIN, DESKTOP_SIDE_WIDTH)
    return DesktopColumnWidths(side, DESKTOP_CHAT_MIN)
}

/** What a side column keeps clear of at its bottom: the rail of places when it is shown, and a margin. The chat is not in it: it has a column of its own. */
internal fun desktopColumnBottom(railShown: Boolean): Dp = (if (railShown) HUD_RAIL_HEIGHT else 0.dp) + 16.dp

/** Which side column a window stands in. */
internal enum class ColumnSide { Left, Right }

/** One window or dialog for [placeDesktopItems]: what it likes, and what it needs. */
internal data class DesktopItem(val id: String, val preferred: ColumnSide, val wanted: Dp, val floor: Dp)

/** The room that must be spare in a column before something that left it comes back (so a move is never undone by the next pixel). */
internal val DESKTOP_RETURN_MARGIN = 24.dp

private fun demand(items: List<DesktopItem>, gap: Dp, of: (DesktopItem) -> Dp): Float {
    val shown = items.filter { of(it) > 0.dp }
    return shown.sumOf { of(it).value.toDouble() }.toFloat() + gap.value * (shown.size - 1).coerceAtLeast(0)
}

/**
 * Which side column each of [items] (oldest first) stands in, in a column [room] tall. An item stands on its preferred side while that fits; when a
 * column would press its items below their floors, or leaves them all cramped (together wanting more than [room]), its newest item that fits whole
 * in the other column moves there, and it comes back once its own side has [DESKTOP_RETURN_MARGIN] to spare. An item stays where [previous] had
 * it unless a move is needed, so the result does not flap as a height changes by a little. When both columns are full nothing moves and each
 * shrinks its items towards their floors. Deterministic: the same items, room and previous give the same answer.
 */
internal fun placeDesktopItems(items: List<DesktopItem>, room: Dp, previous: Map<String, ColumnSide>, gap: Dp = 12.dp, margin: Dp = DESKTOP_RETURN_MARGIN): Map<String, ColumnSide> {
    val side = items.associate { it.id to (previous[it.id] ?: it.preferred) }.toMutableMap()
    fun inside(s: ColumnSide, except: DesktopItem? = null) = items.filter { side[it.id] == s && it !== except }
    fun other(s: ColumnSide) = if (s == ColumnSide.Left) ColumnSide.Right else ColumnSide.Left
    // Back where it likes to be, when that side has room to spare for it.
    for (item in items) {
        if (side[item.id] == item.preferred) continue
        val home = inside(item.preferred)
        if (demand(home + item, gap) { it.wanted } + margin.value <= room.value) side[item.id] = item.preferred
    }
    // Away from a column that is pressed or cramped, one newest item at a time, only to where it fits.
    var moved = true
    var guard = items.size * 2
    while (moved && guard-- > 0) {
        moved = false
        for (from in ColumnSide.entries) {
            val here = inside(from)
            val pressed = demand(here, gap) { it.floor } > room.value
            val cramped = demand(here, gap) { it.wanted } > room.value
            if (!pressed && !cramped) continue
            val there = inside(other(from))
            val mover = here.asReversed().firstOrNull { item ->
                item.wanted > 0.dp && (
                    (cramped && demand(there + item, gap) { it.wanted } <= room.value) ||
                        (pressed && demand(there + item, gap) { it.floor } <= room.value)
                    )
            } ?: continue
            side[mover.id] = other(from)
            moved = true
        }
    }
    return side
}

/** What stands in a desktop's side columns: [content] is drawn once, in whichever column [placeDesktopItems] gives it, and keeps its state when it moves. */
internal class DesktopSlot(val id: String, val preferred: ColumnSide, val content: @Composable () -> Unit)

/**
 * The two side columns, in one layout so a window's content is composed once (keyed by its id) and only placed in the other column when it moves.
 * Each column gives its items their wanted height, shared by [shareRoom] when they do not all fit (never below their floors), so nothing scrolls
 * inside a scroll. [items] are in the order they opened. Fill the space between the HUD's bar and the rail with it.
 */
@Composable
internal fun DesktopSideColumns(items: List<DesktopSlot>, sideWidth: Dp, modifier: Modifier = Modifier) {
    val placed = remember { HashMap<String, ColumnSide>() }
    Layout(
        content = { CompositionLocalProvider(LocalSheetReserve provides 0.dp) { for (item in items) key(item.id) { Box { item.content() } } } },
        modifier = modifier,
    ) { measurables, constraints ->
        val width = sideWidth.roundToPx().coerceAtMost(constraints.maxWidth)
        val room = constraints.maxHeight.toDp()
        val gap = 12.dp
        val natural = measurables.map { m ->
            try { m.maxIntrinsicHeight(width).toDp() } catch (_: RuntimeException) { room }
        }
        val specs = items.mapIndexed { i, s -> DesktopItem(s.id, s.preferred, natural[i], minOf(natural[i], HUD_SHEET_FLOOR)) }
        val sides = placeDesktopItems(specs, room, placed)
        placed.keys.retainAll(sides.keys); placed.putAll(sides)
        val gapPx = gap.roundToPx()
        val laid = mutableListOf<Triple<androidx.compose.ui.layout.Placeable, ColumnSide, Int>>()
        for (column in ColumnSide.entries) {
            val here = specs.indices.filter { sides[specs[it].id] == column && natural[it] > 0.dp }
            val shown = here.size
            val heights = shareRoom(room - gap * (shown - 1).coerceAtLeast(0), here.map { specs[it].wanted }, here.map { specs[it].floor })
            var y = 0
            here.forEachIndexed { n, i ->
                val h = heights[n].roundToPx()
                val p = measurables[i].measure(Constraints(minWidth = width, maxWidth = width, maxHeight = h))
                laid += Triple(p, column, y); y += p.height + gapPx
            }
        }
        // Items with no height at all are measured too, so their state lives on.
        val idle = measurables.filterIndexed { i, _ -> natural[i] <= 0.dp }.map { it.measure(Constraints(maxWidth = width, maxHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            for ((p, column, y) in laid) p.place(if (column == ColumnSide.Left) 0 else constraints.maxWidth - width, y)
            idle.forEach { it.place(0, 0) }
        }
    }
}

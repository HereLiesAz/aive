package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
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
    val beside = 2 * (DESKTOP_EDGE + DESKTOP_GAP)
    val roomForChat = window - beside - 2 * DESKTOP_SIDE_WIDTH
    if (roomForChat >= DESKTOP_CHAT_MIN) return DesktopColumnWidths(DESKTOP_SIDE_WIDTH, minOf(roomForChat, DESKTOP_CHAT_MAX))
    val side = ((window - beside - DESKTOP_CHAT_MIN) / 2).coerceIn(DESKTOP_SIDE_MIN, DESKTOP_SIDE_WIDTH)
    return DesktopColumnWidths(side, DESKTOP_CHAT_MIN)
}

/** What a side column keeps clear of at its bottom: the rail of places when it is shown, and a margin. The chat is not in it: it has a column of its own. */
internal fun desktopColumnBottom(railShown: Boolean): Dp = (if (railShown) HUD_RAIL_HEIGHT else 0.dp) + 16.dp

/**
 * The windows the [DialogManager] holds, stacked in a desktop's left column in the order they opened. Each takes the height it needs up to its
 * share of what the column has, so a window opened beside the others resizes them; they stand in a bounded height, as the phone's dock gives them.
 */
@Composable
internal fun ColumnScope.DesktopWindowStack(manager: DialogManager) {
    CompositionLocalProvider(LocalSheetReserve provides 0.dp) {
        for (id in manager.open) key(id) {
            Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                CompositionLocalProvider(LocalDockedDialog provides id) { manager.contentOf(id)?.invoke() }
            }
        }
    }
}

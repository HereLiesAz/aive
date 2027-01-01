package com.hereliesaz.geministrator

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.settings_back
import com.hereliesaz.geministrator.resources.settings_close_named
import org.jetbrains.compose.resources.stringResource

/*
 * The one dialog style. Every dialog, every section page, the chat log, the prompt box and the footer stand in this: the same translucent frosted glass (the world shows
 * through; no scrim, no opaque or dark fill behind it; GlassContrastTest holds the cream text on it), the same hairline edge, square corners, a fixed header (back where a parent page is standing, the
 * title, the window's own actions, close), the same padding, and one scrolling body under the header, so the header never scrolls away. Widths stay
 * with DialogWidths, sizing with the DialogManager; there is no handle (only the chat sheet has one).
 */

/** The one outline: every dialog and panel is edged by this and nothing else draws it. The timeline rail wears none. */
internal val DialogOutlineWidth = 1.dp
internal val DialogOutline = HudLine

/** True inside a surface that already has the outline (a dialog's body, the chat panel): a card there is parted by a line, not edged again. */
internal val LocalInsideSurface = compositionLocalOf { false }

/** True inside a scroll that itself keeps the wheel from the world: a surface in it leaves the wheel to that scroll. */
internal val LocalWheelKept = compositionLocalOf { false }

/**
 * The dialog's surface: glass, the one outline, square. Everything that is a dialog or a card over the world wears this and no other
 * background or edge. Inside another surface ([LocalInsideSurface]) it keeps neither glass nor edge, only a separation line along its top.
 * [wash] is a mood ring's faint colour over the glass ([Mood]); transparent for every other surface.
 */
@Composable
internal fun Modifier.dialogSurface(wash: Color = Color.Transparent): Modifier =
    (if (LocalInsideSurface.current) this.drawBehind {
        drawLine(DialogOutline, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = DialogOutlineWidth.toPx())
    } else (if (LocalWheelKept.current) this else this.keepWheelFromWorld()).frosted(RectangleShape).border(DialogOutlineWidth, DialogOutline, RectangleShape))
        .drawBehind { if (wash.alpha > 0f) drawRect(wash) }

/**
 * A dialog: the surface, a fixed header ([onBack] when a parent page stands behind this one, [title], [actions], then [onClose]) and a body that scrolls as one
 * under it. It is as tall as its body, never taller than the room it is given (`sheetHeight`). What the body holds must not scroll again inside it, so
 * [LocalSheetScrolls] is set for it.
 */
@Composable
internal fun DialogFrame(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    wash: Color = Color.Transparent,
    content: @Composable ColumnScope.() -> Unit,
) {
    val closeLabel = stringResource(Res.string.settings_close_named, title)
    // A screen opened inside this frame takes over its header: its name, its way back, and none of the window's own actions.
    val pages = remember { PageStack() }
    val page = pages.top
    // Each screen starts at its own top.
    val scroll = remember(page, title) { ScrollState(0) }
    Column(modifier.fillMaxWidth().sheetHeight().dialogSurface(wash)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = DIALOG_PAD, vertical = DIALOG_HEADER_PAD), verticalAlignment = Alignment.CenterVertically) {
            if (page != null) HudBackButton(page.back, tag = page.tag) else if (onBack != null) HudBackButton(onBack, tag = "dialog-back")
            Text(page?.title ?: title, style = TextStyle(fontFamily = hudSerif(), fontSize = 24.sp, color = HudInk), modifier = Modifier.weight(1f))
            if (page == null) actions()
            if (onClose != null) HudIconButton(HudGlyph.Close, closeLabel, onClose, tag = "dialog-close")
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(HudLine))
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().scrollWithArrows(scroll).padding(horizontal = DIALOG_PAD, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompositionLocalProvider(LocalSheetScrolls provides true, LocalInsideSurface provides true, LocalPageStack provides pages) { content() }
        }
    }
}

/** The padding a dialog's header and body keep from its edge. */
internal val DIALOG_PAD = 16.dp

/** The vertical padding of a dialog's header, above and below its 48dp controls. */
internal val DIALOG_HEADER_PAD = 8.dp

/** The back control's slot: a square 48dp tap target, the first thing in a header, and what a title starts after. */
internal val BACK_SLOT = 48.dp

/** Where a dialog's title starts from the frame's left edge: after the back slot when there is a back, else at the padding. */
internal fun dialogTitleStart(hasBack: Boolean): Dp = DIALOG_PAD + if (hasBack) BACK_SLOT else 0.dp

/** Where the back slot starts and ends from the frame's left edge: the padding, then 48dp. Nothing but the control is drawn in it. */
internal fun backSlotStart(): Dp = DIALOG_PAD
internal fun backSlotEnd(): Dp = DIALOG_PAD + BACK_SLOT

/** Where the back control's top is, given the frame's own top (frames take theirs from [hudBandBottom], so this is never above the HUD's top band). */
internal fun backControlTop(frameTop: Dp): Dp = frameTop + DIALOG_HEADER_PAD

/**
 * The one back control, for every window and page opened from another: a left-pointing chevron (the expander's family, turned), at the top-left of its
 * frame in a 48dp slot of its own ([BACK_SLOT]). The header lays its title out after the slot, so nothing is drawn under it. This is the only place a back
 * glyph is drawn (`OneBackControlTest`); a page that is not a frame's own (a pane inside a window) puts it first in a Row with its title.
 */
@Composable
internal fun HudBackButton(onBack: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    val label = stringResource(Res.string.settings_back)
    Box(
        modifier.size(BACK_SLOT).then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .tappable(onBack, label = label)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Glyph(HudGlyph.ChevronLeft, 24.dp, HudInk) }
}

package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.settings_close_named
import org.jetbrains.compose.resources.stringResource

/*
 * The one dialog style. Every dialog and every section page stands in this: the same frosted glass under the same dark scrim (the one the chat text
 * is tested against, so its text is as legible), the same hairline edge, square corners, a fixed header (back where a parent page is standing, the
 * title, the window's own actions, close), the same padding, and one scrolling body under the header, so the header never scrolls away. Widths stay
 * with DialogWidths, sizing with the DialogManager; there is no handle (only the chat sheet has one).
 */

/** The scrim over the glass behind a dialog's text: the chat's own, so contrast is the one `HudLayoutRulesTest` checks. */
internal val DialogScrim = Color((CHAT_SCRIM_TOP_ALPHA shl 24) or 0x041416)

/** The one outline: every dialog and panel is edged by this and nothing else draws it. The timeline rail wears none. */
internal val DialogOutlineWidth = 1.dp
internal val DialogOutline = HudLine

/** True inside a surface that already has the outline (a dialog's body, the chat panel): a card there is parted by a line, not edged again. */
internal val LocalInsideSurface = compositionLocalOf { false }

/**
 * The dialog's surface: glass, the scrim, the one outline, square. Everything that is a dialog or a card over the world wears this and no other
 * background or edge. Inside another surface ([LocalInsideSurface]) it keeps neither glass nor edge, only a separation line along its top.
 */
@Composable
internal fun Modifier.dialogSurface(): Modifier =
    if (LocalInsideSurface.current) this.drawBehind {
        drawLine(DialogOutline, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = DialogOutlineWidth.toPx())
    } else this.keepWheelFromWorld().frosted(RectangleShape).background(DialogScrim).border(DialogOutlineWidth, DialogOutline, RectangleShape)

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
    content: @Composable ColumnScope.() -> Unit,
) {
    val closeLabel = stringResource(Res.string.settings_close_named, title)
    Column(modifier.fillMaxWidth().sheetHeight().dialogSurface()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = DIALOG_PAD, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) { HudBackButton(onBack, tag = "dialog-back"); Spacer(Modifier.width(8.dp)) }
            Text(title, style = TextStyle(fontFamily = hudSerif(), fontSize = 24.sp, color = HudInk), modifier = Modifier.weight(1f))
            actions()
            if (onClose != null) HudIconButton(HudGlyph.Close, closeLabel, onClose, tag = "dialog-close")
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(HudLine))
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().scrollWithArrows().padding(horizontal = DIALOG_PAD, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompositionLocalProvider(LocalSheetScrolls provides true, LocalInsideSurface provides true) { content() }
        }
    }
}

/** The padding a dialog's header and body keep from its edge. */
internal val DIALOG_PAD = 16.dp

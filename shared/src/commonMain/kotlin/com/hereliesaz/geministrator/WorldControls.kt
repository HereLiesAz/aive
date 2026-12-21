package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.RectangleShape
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.settings_back
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The world's other controls, in the HUD's own language (the keeper's concept art): thin cream line glyphs, serif words with no fill
 * behind them, a hairline where a field or a panel ends. No colour of their own; no pills. A control is drawn only when it does
 * something now.
 */

/** Opens the Sources from the HUD's gear; null where the platform gives no way to keep them (the gear is then dimmed). */
internal val LocalSourcesOpener = compositionLocalOf<(() -> Unit)?> { null }

/** A frosted panel with a hairline edge, over the world. */
@Composable
internal fun HudCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RectangleShape
    Column(
        modifier.fillMaxWidth().keepWheelFromWorld().frosted(shape).border(1.dp, HudLine, shape).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

/** A line glyph that does something, with a name for a screen reader. */
@Composable
internal fun HudIconButton(glyph: HudGlyph, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    Box(
        modifier.size(48.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .tappable(onClick, label = description)
            .semantics { contentDescription = description }
            .padding(4.dp).border(1.dp, HudInk.copy(alpha = .55f), RectangleShape),
        contentAlignment = Alignment.Center,
    ) { Glyph(glyph, 20.dp, HudInk) }
}

/** The back button of a window opened from another: at the window's top-left, returning to the one it came from. Top-level windows have none. */
@Composable
internal fun HudBackButton(onBack: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    HudIconButton(HudGlyph.Back, stringResource(Res.string.settings_back), onBack, modifier, tag)
}

/** What can be done, said in a word: a bordered button (so it reads as one), a line glyph if there is one, then serif text. */
@Composable
internal fun HudAction(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    glyph: HudGlyph? = null, enabled: Boolean = true, tag: String? = null,
) {
    Box(
        modifier.padding(end = 8.dp).alpha(if (enabled) 1f else .42f)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .tappable(onClick, label = label, enabled = enabled),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.controlEdge().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (glyph != null) {
                Glyph(glyph, 16.dp, HudInk)
                Spacer(Modifier.width(10.dp))
            }
            Text(label, style = TextStyle(fontFamily = hudSerif(FontWeight.Bold), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = HudInk))
        }
    }
}

/** A small caption over a panel, in the HUD's spaced capitals. */
@Composable
internal fun HudCaption(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = hudCaps(10), modifier = modifier)
}

/** On or off, shown by the control itself: a bordered track, a dot that is filled when on, a tinted track when on, and the word On or Off. */
@Composable
internal fun HudSwitch(on: Boolean, onChange: (Boolean) -> Unit, description: String, modifier: Modifier = Modifier, tag: String? = null) {
    Row(
        modifier.heightIn(min = 48.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 48.dp, height = 48.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(width = 34.dp, height = 20.dp).background(if (on) HudInk.copy(alpha = .28f) else androidx.compose.ui.graphics.Color.Transparent, RectangleShape)
                    .border(2.dp, HudInk.copy(alpha = if (on) .95f else .6f), RectangleShape),
            )
            Box(
                Modifier.offset(x = if (on) 8.dp else (-8).dp).size(10.dp)
                    .then(if (on) Modifier.background(HudInk, RectangleShape) else Modifier.border(1.5.dp, HudInk.copy(alpha = .8f), RectangleShape)),
            )
        }
        SwitchWord(on)
    }
}

/** A line of text to type, ended by a hairline; [trailing] sits at its right (the send glyph, say). */
@Composable
internal fun HudField(
    value: String, onChange: (String) -> Unit, placeholder: String, description: String, modifier: Modifier = Modifier,
    hidden: Boolean = false, onSend: (() -> Unit)? = null, underline: Boolean = true, trailing: @Composable () -> Unit = {},
) {
    Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = value, onValueChange = onChange,
            textStyle = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(HudInk),
            visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = if (onSend != null) ImeAction.Send else ImeAction.Default),
            keyboardActions = KeyboardActions(onSend = { onSend?.invoke() }),
            modifier = Modifier.weight(1f).semantics { contentDescription = description },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = TextStyle(fontFamily = hudSerif(italic = true), fontSize = 19.sp, color = HudDim))
                    inner()
                }
            },
        )
        trailing()
    }
    if (underline) Box(Modifier.fillMaxWidth().height(1.dp).background(HudLine))
    }
}

/**
 * The wheel over a HUD panel belongs to the panel. A scrollable inside it takes the wheel first (the event reaches the innermost node first) and
 * consumes what it scrolled; this, outside it, consumes the rest, so a panel already at its end, or one that does not scroll, does not hand the wheel on
 * to the world behind, which would zoom it. The world ignores a wheel that was consumed (SpatialControls).
 */
internal fun Modifier.keepWheelFromWorld(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll) event.changes.forEach { it.consume() }
        }
    }
}

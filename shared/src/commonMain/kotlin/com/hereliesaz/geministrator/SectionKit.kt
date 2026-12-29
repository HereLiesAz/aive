package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.defaultMinSize
import kotlin.math.pow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.affordance_more
import com.hereliesaz.geministrator.resources.affordance_off
import com.hereliesaz.geministrator.resources.affordance_on
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.platform.testTag

/** The numbers behind the section and affordance conventions (docs/UI-Conventions.md). Pure, so they are tested. */
internal object SectionRules {
    /** Smallest touch target, in dp. */
    const val MIN_TOUCH_DP: Int = 48

    /** Vertical padding above and below one item, in dp (at least 12). */
    const val ITEM_PADDING_DP: Int = 12

    /** Extra space above a section header, in dp. */
    const val HEADER_SPACE_DP: Int = 20

    /** The least contrast a control's edge or text needs against what is behind it (WCAG non-text contrast). */
    const val MIN_CONTRAST: Double = 3.0

    /** WCAG relative luminance of an sRGB colour. */
    fun luminance(r: Float, g: Float, b: Float): Double {
        fun lin(c: Float): Double = c.toDouble().let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    /** WCAG contrast ratio of two luminances, 1..21. */
    fun contrast(a: Double, b: Double): Double = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)

    /** The contrast of [fg] over [bg], where [fg] is first mixed over [bg] by its own alpha. */
    fun contrastOver(fg: Color, bg: Color): Double {
        val a = fg.alpha
        val r = fg.red * a + bg.red * (1 - a)
        val g = fg.green * a + bg.green * (1 - a)
        val b = fg.blue * a + bg.blue * (1 - a)
        return contrast(luminance(r, g, b), luminance(bg.red, bg.green, bg.blue))
    }
}

/** A thin line across the full width, between two items. */
@Composable
internal fun SectionDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(HudInk.copy(alpha = 0.32f)))
}

/** One item of a section: even padding above and below, then a divider. The one place item spacing is decided. */
@Composable
internal fun SectionItem(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = SectionRules.ITEM_PADDING_DP.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
        SectionDivider()
    }
}

/** A caption that starts a group of related items, with room above it. */
@Composable
internal fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    HudCaption(text, modifier.fillMaxWidth().padding(top = SectionRules.HEADER_SPACE_DP.dp, bottom = 4.dp))
}

/**
 * Makes a region tappable and look it: a 48dp minimum height, a tint while pressed and a heavy edge while focused (the app draws no ripple),
 * and the click's own label for a screen reader.
 */
@Composable
internal fun Modifier.tappable(
    onClick: () -> Unit, label: String? = null, role: Role = Role.Button, enabled: Boolean = true,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    return this.heightIn(min = SectionRules.MIN_TOUCH_DP.dp)
        .background(if (pressed) HudInk.copy(alpha = 0.16f) else Color.Transparent, RectangleShape)
        .then(if (focused) Modifier.border(2.dp, HudInk, RectangleShape) else Modifier)
        .then(
            if (enabled) Modifier.clickable(interactionSource = source, indication = null, onClickLabel = label, role = role, onClick = onClick)
            else Modifier.semantics { this.role = role; disabled() },
        )
}

/** The edge of a control that can be pressed: strong enough to see against the glass. */
internal fun Modifier.controlEdge(strong: Boolean = false): Modifier = border((if (strong) 2f else 1.5f).dp, HudInk.copy(alpha = 0.9f), RectangleShape)

/** A row that opens something: title, an optional line under it, and a chevron that is always drawn. */
@Composable
internal fun NavRow(title: String, summary: String?, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .tappable(onClick, label = title).padding(vertical = SectionRules.ITEM_PADDING_DP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                summary?.let { Text(it, style = deviceDim) }
            }
            Text("›", style = TextStyle(fontFamily = hudSerif(FontWeight.Bold), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = HudInk), modifier = Modifier.padding(start = 8.dp))
        }
        SectionDivider()
    }
}

/** One of several exclusive choices: a boxed mark that is filled with a check when chosen, and the label. */
@Composable
internal fun ChoiceRow(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    Row(
        modifier.then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .heightIn(min = SectionRules.MIN_TOUCH_DP.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChoiceMark(selected)
        Text(label, style = TextStyle(fontFamily = hudSerif(if (selected) FontWeight.Bold else FontWeight.Medium), fontSize = 19.sp, color = HudInk), modifier = Modifier.padding(start = 12.dp))
    }
}

/** The mark of a choice: an outlined square, filled with a check when chosen. */
@Composable
internal fun ChoiceMark(selected: Boolean, size: Dp = 24.dp) {
    Box(
        Modifier.defaultMinSize(minWidth = size, minHeight = size).border(2.dp, HudInk.copy(alpha = 0.9f), RectangleShape)
            .background(if (selected) HudInk.copy(alpha = 0.28f) else Color.Transparent, RectangleShape).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) { Text(if (selected) "✓" else " ", style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = HudInk)) }
}

/** The word beside a switch: On or Off, said in text as well as by the track. */
@Composable
internal fun SwitchWord(on: Boolean) {
    Text(
        stringResource(if (on) Res.string.affordance_on else Res.string.affordance_off),
        style = TextStyle(fontFamily = hudSerif(FontWeight.Bold), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = HudInk.copy(alpha = if (on) 1f else 0.75f)),
        modifier = Modifier.padding(start = 6.dp),
    )
}

/** The bold chevron that ends a row that opens something. */
@Composable
internal fun Chevron(modifier: Modifier = Modifier) {
    Text("›", style = TextStyle(fontFamily = hudSerif(FontWeight.Bold), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = HudInk), modifier = modifier.padding(start = 8.dp))
}

/**
 * One tappable item of a section: its content, a chevron (or [trailing]) at the right, 12dp above and below, then a divider.
 * Use it where a tap opens, follows or acts on the thing the row names.
 */
@Composable
internal fun TapItem(
    onClick: () -> Unit, label: String?, modifier: Modifier = Modifier, tag: String? = null, enabled: Boolean = true,
    trailing: @Composable () -> Unit = { Chevron() }, content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .tappable(onClick, label = label, enabled = enabled).padding(vertical = SectionRules.ITEM_PADDING_DP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
            trailing()
        }
        SectionDivider()
    }
}

/** [items], [step] at a time so that a long list opens at once, with More for the next [step] until the last is shown. */
@Composable
internal fun <T> StepThrough(items: List<T>, step: Int, tag: String, item: @Composable (T) -> Unit) {
    var shown by remember(step) { mutableStateOf(step) }
    items.take(shown).forEach { item(it) }
    if (items.size > shown) HudAction(stringResource(Res.string.affordance_more), { shown += step }, tag = tag)
}

/** One selectable item of a section: the boxed mark at the left (filled and checked when chosen), its content, then a divider. */
@Composable
internal fun ChoiceItem(
    selected: Boolean, onSelect: () -> Unit, label: String?, modifier: Modifier = Modifier, tag: String? = null, enabled: Boolean = true,
    role: Role = Role.RadioButton, content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .tappable(onSelect, label = label, role = role, enabled = enabled)
                .semantics { this.selected = selected }.padding(vertical = SectionRules.ITEM_PADDING_DP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChoiceMark(selected)
            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
        }
        SectionDivider()
    }
}

package com.hereliesaz.geministrator

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hud_crumb_hive
import com.hereliesaz.geministrator.resources.hud_drag_to_orbit
import com.hereliesaz.geministrator.resources.hud_hint_orbit
import com.hereliesaz.geministrator.resources.hud_hint_pan
import com.hereliesaz.geministrator.resources.hud_hint_zoom
import com.hereliesaz.geministrator.resources.hud_links_n
import com.hereliesaz.geministrator.resources.hud_memory_label
import com.hereliesaz.geministrator.resources.hud_memory_notes
import com.hereliesaz.geministrator.resources.hud_menu_collaborate
import com.hereliesaz.geministrator.resources.hud_menu_evolve
import com.hereliesaz.geministrator.resources.hud_menu_memory
import com.hereliesaz.geministrator.resources.hud_menu_train
import com.hereliesaz.geministrator.resources.hud_needs_you
import com.hereliesaz.geministrator.resources.hud_place_breed
import com.hereliesaz.geministrator.resources.hud_place_colony
import com.hereliesaz.geministrator.resources.hud_place_evolve
import com.hereliesaz.geministrator.resources.hud_place_memory
import com.hereliesaz.geministrator.resources.hud_place_tasks
import com.hereliesaz.geministrator.resources.hud_place_train
import com.hereliesaz.geministrator.resources.hud_place_work
import com.hereliesaz.geministrator.resources.hud_rail_explore
import com.hereliesaz.geministrator.resources.hud_rail_orchestrate
import com.hereliesaz.geministrator.resources.hud_row_focus
import com.hereliesaz.geministrator.resources.hud_row_links
import com.hereliesaz.geministrator.resources.hud_row_state
import com.hereliesaz.geministrator.resources.hud_tab_memory
import com.hereliesaz.geministrator.resources.hud_tab_overview
import com.hereliesaz.geministrator.resources.hud_tab_tasks
import com.hereliesaz.geministrator.resources.hud_wordmark
import com.hereliesaz.geministrator.resources.spatial_action_approve
import com.hereliesaz.geministrator.resources.spatial_action_reject_plan
import com.hereliesaz.geministrator.resources.spatial_action_retry
import com.hereliesaz.geministrator.resources.spatial_action_stop
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The world's HUD, from the keeper's concept art: a thin layer over the 3D world, in two layouts. A desktop window gets the workspace
 * (wordmark and places along the top, a rail of verbs, an inspector for the selected creature, a toolbar); a phone, a tablet and the
 * web get the immersive one (breadcrumb, an arc of round buttons, the creature's own card beside it, a bar of places). Only what has
 * something behind it works; the rest is drawn dimmed and does nothing. It draws no data of its own: everything shown is passed in.
 */
internal enum class HudPlace { Colony, Memory, Work, Evolve }

/** What a drag on the world does. */
internal enum class HudDrag { Orbit, Pan }

/** A name on a creature (or the memory): where it is in the world as fractions of the world's box, and what to say. */
internal data class HudLabel(val id: String, val x: Float, val y: Float, val title: String, val subtitle: String, val selected: Boolean = false)

/** The selected creature, as the inspector and the card beside it show it. */
internal data class HudCard(
    val title: String, val subtitle: String, val description: String, val state: String, val stateColor: Color,
    val focus: String, val linked: Int, val actions: List<CreatureAction>,
)

/** A creature waiting on the keeper, as the bell lists it. */
internal data class HudWaiting(val id: String, val title: String, val subtitle: String)

internal class HudModel(
    val place: HudPlace,
    val crumb: String,
    val labels: List<HudLabel>,
    val card: HudCard?,
    val drag: HudDrag,
    /** Where the zoom slider sits, 0 (far) to 1 (near). */
    val zoom: Float,
    val azimuth: Float,
    val elevation: Float,
    val qualityLabel: String,
    /** Where the selected creature is in the world's box, for the card beside it. */
    val anchor: Pair<Float, Float>?,
    /** Everyone waiting on the keeper; the bell lists them, and carries a dot while there are any. */
    val waiting: List<HudWaiting> = emptyList(),
)

internal class HudCommands(
    val place: (HudPlace) -> Unit,
    val fit: () -> Unit,
    val zoomBy: (Float) -> Unit,
    val zoomTo: (Float) -> Unit,
    val drag: (HudDrag) -> Unit,
    val quality: () -> Unit,
    val act: (CreatureAction) -> Unit,
    /** Select a creature by id (the bell's list takes the keeper to the one waiting). */
    val pick: (String) -> Unit = {},
)

private val Ink = Color(0xFFE9F1EF)
private val Dim = Color(0xFF9DB3AF)
private val Glass = Color(0xD9061A1C)
private val GlassLine = Color(0x33FFFFFF)
private val Ember = Color(0xFFF08A5D)

/** The HUD's words: Azrienoch, serifs all the way up. It has no italic, so [italic] changes nothing. */
@Composable
@Suppress("UNUSED_PARAMETER")
private fun serif(weight: FontWeight = FontWeight.Medium, italic: Boolean = false): FontFamily = FontFamily(azrienoch(weight))

@Composable
private fun capsStyle(size: Int = 10, color: Color = Dim) =
    TextStyle(fontFamily = AzphaltFonts.text, fontSize = size.sp, letterSpacing = (size * .16f).sp, color = color, fontWeight = FontWeight.Medium)

/** The glyphs the HUD uses, drawn by hand as thin strokes in a 24 x 24 box scaled to the canvas. */
internal enum class HudGlyph { Logo, Search, Graph, Bell, Gear, Hourglass, Layers, Waves, Check, Arrow, Target, Move, Orbit, ZoomIn, ZoomOut, Play, Chevron, Link, Dumbbell, Tree, Database, Dots, Send, Close }

internal fun DrawScope.glyph(g: HudGlyph, color: Color) {
    val u = size.minDimension / 24f
    val st = Stroke(width = 1.5f * u, cap = StrokeCap.Round)
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, p(x1, y1), p(x2, y2), strokeWidth = 1.5f * u, cap = StrokeCap.Round)
    fun ring(x: Float, y: Float, r: Float) = drawCircle(color, r * u, p(x, y), style = st)
    fun dot(x: Float, y: Float, r: Float) = drawCircle(color, r * u, p(x, y))
    when (g) {
        HudGlyph.Logo, HudGlyph.Dots -> { dot(12f, 5f, 2.2f); dot(5f, 12f, 2.2f); dot(19f, 12f, 2.2f); dot(12f, 19f, 2.2f); dot(12f, 12f, 1.4f) }
        HudGlyph.Search -> { ring(10.5f, 10.5f, 6f); line(15f, 15f, 20f, 20f) }
        HudGlyph.Graph -> { ring(6f, 12f, 2.2f); ring(18f, 6f, 2.2f); ring(18f, 18f, 2.2f); line(8f, 11f, 16f, 7f); line(8f, 13f, 16f, 17f) }
        HudGlyph.Bell -> {
            val path = Path().apply { moveTo(6f * u, 17f * u); lineTo(6f * u, 11f * u); cubicTo(6f * u, 5f * u, 18f * u, 5f * u, 18f * u, 11f * u); lineTo(18f * u, 17f * u); close() }
            drawPath(path, color, style = st); line(4.5f, 17f, 19.5f, 17f); line(10.5f, 20.5f, 13.5f, 20.5f)
        }
        HudGlyph.Gear -> { ring(12f, 12f, 3.2f); ring(12f, 12f, 7f); for (i in 0 until 8) { val a = i * PI.toFloat() / 4f; line(12f + cos(a) * 7f, 12f + sin(a) * 7f, 12f + cos(a) * 9.5f, 12f + sin(a) * 9.5f) } }
        HudGlyph.Hourglass -> { line(6f, 4f, 18f, 4f); line(6f, 20f, 18f, 20f); line(7f, 4f, 17f, 20f); line(17f, 4f, 7f, 20f) }
        HudGlyph.Layers -> { for (y in listOf(7f, 12f, 17f)) { line(3.5f, y, 12f, y - 4f); line(12f, y - 4f, 20.5f, y); line(20.5f, y, 12f, y + 4f); line(12f, y + 4f, 3.5f, y) } }
        HudGlyph.Waves -> { for (y in listOf(8f, 12f, 16f)) { val path = Path().apply { moveTo(3f * u, y * u); cubicTo(7f * u, (y - 3f) * u, 9f * u, (y + 3f) * u, 12f * u, y * u); cubicTo(15f * u, (y - 3f) * u, 17f * u, (y + 3f) * u, 21f * u, y * u) }; drawPath(path, color, style = st) } }
        HudGlyph.Check -> { drawRoundRect(color, p(4f, 4f), Size(16f * u, 16f * u), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f * u), style = st); line(8f, 12f, 11f, 15f); line(11f, 15f, 16f, 9f) }
        HudGlyph.Arrow -> { line(6f, 18f, 18f, 6f); line(9f, 6f, 18f, 6f); line(18f, 6f, 18f, 15f) }
        HudGlyph.Target -> { ring(12f, 12f, 6f); dot(12f, 12f, 1.6f); line(12f, 2f, 12f, 6f); line(12f, 18f, 12f, 22f); line(2f, 12f, 6f, 12f); line(18f, 12f, 22f, 12f) }
        HudGlyph.Move -> { line(12f, 3f, 12f, 21f); line(3f, 12f, 21f, 12f); line(9f, 6f, 12f, 3f); line(15f, 6f, 12f, 3f); line(9f, 18f, 12f, 21f); line(15f, 18f, 12f, 21f); line(6f, 9f, 3f, 12f); line(6f, 15f, 3f, 12f); line(18f, 9f, 21f, 12f); line(18f, 15f, 21f, 12f) }
        HudGlyph.Orbit -> { drawArc(color, 40f, 290f, false, p(5f, 5f), Size(14f * u, 14f * u), style = st); line(16f, 4f, 17.5f, 7f); line(17.5f, 7f, 14f, 8f) }
        HudGlyph.ZoomIn -> { ring(10.5f, 10.5f, 6f); line(15f, 15f, 20f, 20f); line(8f, 10.5f, 13f, 10.5f); line(10.5f, 8f, 10.5f, 13f) }
        HudGlyph.ZoomOut -> { ring(10.5f, 10.5f, 6f); line(15f, 15f, 20f, 20f); line(8f, 10.5f, 13f, 10.5f) }
        HudGlyph.Play -> { val path = Path().apply { moveTo(8f * u, 5f * u); lineTo(18f * u, 12f * u); lineTo(8f * u, 19f * u); close() }; drawPath(path, color, style = st) }
        HudGlyph.Chevron -> { line(8f, 9f, 12f, 14f); line(12f, 14f, 16f, 9f) }
        HudGlyph.Link -> { ring(7f, 17f, 2.5f); ring(17f, 7f, 2.5f); line(8.8f, 15.2f, 15.2f, 8.8f) }
        HudGlyph.Dumbbell -> { line(7f, 12f, 17f, 12f); line(5f, 8f, 5f, 16f); line(8f, 6f, 8f, 18f); line(16f, 6f, 16f, 18f); line(19f, 8f, 19f, 16f) }
        HudGlyph.Tree -> { ring(12f, 5f, 2f); ring(6f, 19f, 2f); ring(18f, 19f, 2f); line(11f, 7f, 7f, 17f); line(13f, 7f, 17f, 17f) }
        HudGlyph.Send -> { line(3f, 11f, 21f, 3f); line(21f, 3f, 14f, 21f); line(14f, 21f, 11f, 13f); line(11f, 13f, 3f, 11f); line(11f, 13f, 21f, 3f) }
        HudGlyph.Close -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
        HudGlyph.Database -> { for (y in listOf(6f, 12f, 18f)) { drawOval(color, p(5f, y - 2.5f), Size(14f * u, 5f * u), style = st) } ; line(5f, 6f, 5f, 18f); line(19f, 6f, 19f, 18f) }
    }
}

@Composable
internal fun Glyph(g: HudGlyph, size: Dp = 20.dp, color: Color = Ink, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { glyph(g, color) }
}

/** An icon that does something; dimmed and inert when [live] is false. */
@Composable
private fun IconButton(g: HudGlyph, live: Boolean, size: Dp = 20.dp, selected: Boolean = false, onClick: () -> Unit = {}) {
    Box(
        Modifier.size(size + 18.dp).alpha(if (live) 1f else .38f)
            .then(if (selected) Modifier.border(1.dp, Ink.copy(alpha = .7f), CircleShape) else Modifier)
            .then(if (live) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Glyph(g, size, if (selected) Ink else Ink.copy(alpha = .85f)) }
}

/** The bell: live while someone waits on the keeper, with a dot, and a list of who; tapping a name goes to that creature. */
@Composable
private fun HudBell(waiting: List<HudWaiting>, c: HudCommands) {
    var open by remember { mutableStateOf(false) }
    val live = waiting.isNotEmpty()
    Box {
        IconButton(HudGlyph.Bell, live, selected = open && live) { open = !open }
        if (live) Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(7.dp).background(Ember, CircleShape))
        if (open && live) Popup(alignment = Alignment.TopEnd, offset = IntOffset(0, 130), onDismissRequest = { open = false }) {
            Column(Modifier.width(240.dp).background(Glass, RoundedCornerShape(10.dp)).border(1.dp, GlassLine, RoundedCornerShape(10.dp)).padding(vertical = 6.dp)) {
                Text(stringResource(Res.string.hud_needs_you).uppercase(), style = capsStyle(9), modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                for (w in waiting) Column(Modifier.fillMaxWidth().clickable { open = false; c.pick(w.id) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(w.title, style = TextStyle(fontFamily = serif(), fontSize = 18.sp, color = Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(w.subtitle.uppercase(), style = capsStyle(9))
                }
            }
        }
    }
}

/** The gear: the Sources, when the platform gives a way to keep them; dimmed and inert otherwise. */
@Composable
private fun HudGearButton() {
    val open = LocalSourcesOpener.current
    IconButton(HudGlyph.Gear, open != null) { open?.invoke() }
}

// What the world's other controls (WorldControls.kt) share with the HUD: the same cream, the same faces, the same hand-drawn line glyphs.
internal val HudInk = Ink
internal val HudDim = Dim
internal val HudLine = GlassLine

@Composable
internal fun hudSerif(weight: FontWeight = FontWeight.Medium, italic: Boolean = false): FontFamily = serif(weight, italic)

@Composable
internal fun hudCaps(size: Int = 10, color: Color = Dim): TextStyle = capsStyle(size, color)

/** The whole HUD over the world. [model] and [commands] are all it knows. */
@Composable
internal fun WorldHud(model: HudModel, commands: HudCommands, workspace: Boolean, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        HudLabels(model.labels, maxWidth, maxHeight, hideSelectedLine = !workspace)
        // The names float over the world, where the creatures are; the controls keep clear of the system bars, the camera cutout and the keyboard.
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = LocalHudBottomInset.current)) {
            if (workspace) Workspace(model, commands) else Immersive(model, commands, wide)
        }
    }
}

// ---- Labels ------------------------------------------------------------------------------------------------------------------

@Composable
private fun HudLabels(labels: List<HudLabel>, width: Dp, height: Dp, hideSelectedLine: Boolean) {
    // Names on the creatures nearest the middle first, skipping any that would sit on one already placed, so the view is never a wall of text.
    val placed = ArrayList<HudLabel>()
    for (l in labels.filterNot { hideSelectedLine && it.selected }.sortedBy { (it.x - .5f) * (it.x - .5f) + (it.y - .5f) * (it.y - .5f) }.sortedByDescending { it.selected }) {
        if (placed.size >= 7) break
        if (placed.none { kotlin.math.abs(it.x - l.x) * width.value < 175f && kotlin.math.abs(it.y - l.y) * height.value < 54f }) placed += l
    }
    Canvas(Modifier.fillMaxSize()) {
        for (l in placed) {
            val at = Offset(l.x * size.width, l.y * size.height)
            val corner = Offset(at.x + 34.dp.toPx(), at.y - 37.dp.toPx())
            val tone = Ink.copy(alpha = if (l.selected) .95f else .7f)
            drawLine(tone, at, corner, strokeWidth = 1f)
            drawLine(tone, corner, Offset(corner.x + 120.dp.toPx(), corner.y), strokeWidth = 1f)
            drawCircle(tone, 2.5.dp.toPx(), at)
        }
    }
    for (l in placed) {
        Column(
            Modifier.offset { IntOffset((l.x * width.toPx()).toInt() + 36.dp.roundToPx(), (l.y * height.toPx()).toInt() - 62.dp.roundToPx()) }.width(150.dp),
        ) {
            Text(l.title, style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = if (l.selected) 22.sp else 18.sp, color = Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(l.subtitle.uppercase(), style = capsStyle(9), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---- Workspace (desktop window) ------------------------------------------------------------------------------------------------

@Composable
private fun Workspace(model: HudModel, c: HudCommands) {
    Box(Modifier.fillMaxSize()) {
        // Top: the wordmark, a divider and the places; the dimmed tools at the right.
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.hud_wordmark), style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 32.sp, color = Ink))
            Spacer(Modifier.width(22.dp)); Box(Modifier.width(1.dp).height(26.dp).background(GlassLine)); Spacer(Modifier.width(24.dp))
            for ((place, label) in listOf(HudPlace.Colony to Res.string.hud_place_colony, HudPlace.Memory to Res.string.hud_place_memory, HudPlace.Work to Res.string.hud_place_work, HudPlace.Evolve to Res.string.hud_place_evolve)) {
                val live = place == HudPlace.Colony || place == HudPlace.Memory
                Column(Modifier.padding(end = 30.dp).alpha(if (live) 1f else .38f).then(if (live) Modifier.clickable { c.place(place) } else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(label).uppercase(), style = capsStyle(13, if (model.place == place) Ink else Dim))
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.width(64.dp).height(1.dp).background(if (model.place == place) Ink else Color.Transparent))
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(HudGlyph.Search, false); HudBell(model.waiting, c); HudGearButton()
        }
        // Left: the verbs.
        Column(Modifier.align(Alignment.CenterStart).padding(start = 14.dp, bottom = 60.dp)) {
            for ((glyph, label, live) in listOf(
                Triple(HudGlyph.Target, Res.string.hud_rail_explore, true), Triple(HudGlyph.Link, Res.string.hud_place_breed, false),
                Triple(HudGlyph.Dumbbell, Res.string.hud_place_train, false), Triple(HudGlyph.Tree, Res.string.hud_rail_orchestrate, false),
                Triple(HudGlyph.Layers, Res.string.hud_place_evolve, false),
            )) {
                val picked = live
                Row(
                    Modifier.padding(vertical = 3.dp).width(170.dp).alpha(if (live) 1f else .4f)
                        .background(if (picked) Color(0x22FFFFFF) else Color.Transparent, RoundedCornerShape(6.dp))
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(glyph, 18.dp); Spacer(Modifier.width(14.dp))
                    Text(stringResource(label), style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 19.sp, color = Ink))
                }
            }
        }
        // Right: the selected creature.
        model.card?.let { card ->
            Column(
                Modifier.align(Alignment.TopEnd).padding(top = 92.dp, end = 24.dp).width(320.dp)
                    .frosted(RoundedCornerShape(10.dp)).padding(22.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(card.title, style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 30.sp, color = Ink), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("···", style = capsStyle(16, Dim))
                }
                Text(card.subtitle.uppercase(), style = capsStyle(10), modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(16.dp))
                Row {
                    for ((i, label) in listOf(Res.string.hud_tab_overview, Res.string.hud_place_train, Res.string.hud_tab_memory, Res.string.hud_tab_tasks).withIndex()) {
                        Text(stringResource(label).uppercase(), style = capsStyle(10, if (i == 0) Ink else Dim), modifier = Modifier.padding(end = 18.dp).alpha(if (i == 0) 1f else .45f))
                    }
                }
                Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(1.dp).background(GlassLine))
                if (card.description.isNotBlank()) Text(card.description, style = TextStyle(fontFamily = serif(FontWeight.Normal, italic = true), fontSize = 17.sp, color = Ink.copy(alpha = .9f)), modifier = Modifier.padding(vertical = 14.dp))
                CardRow(stringResource(Res.string.hud_row_state)) {
                    Box(Modifier.size(7.dp).background(card.stateColor, CircleShape)); Spacer(Modifier.width(8.dp))
                    Text(card.state, style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Ink))
                }
                if (card.focus.isNotBlank()) CardRow(stringResource(Res.string.hud_row_focus)) { Text(card.focus, style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Ink), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                CardRow(stringResource(Res.string.hud_row_links)) { Text(stringResource(Res.string.hud_links_n, card.linked), style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Ink)) }
                if (card.actions.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(Res.string.hud_needs_you), style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 20.sp, color = Ink))
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { card.actions.forEach { ActionButton(it, c) } }
                }
            }
        }
        // Bottom: the toolbar.
        Toolbar(model, c, Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp))
        // Bottom left: where the view is looking from.
        Gizmo(model.azimuth, model.elevation, rings = false, Modifier.align(Alignment.BottomStart).padding(start = 26.dp, bottom = 22.dp).size(118.dp))
    }
}

@Composable
private fun CardRow(label: String, content: @Composable () -> Unit) {
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(GlassLine))
        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Dim), modifier = Modifier.weight(1f))
            content()
        }
    }
}

@Composable
private fun ActionButton(action: CreatureAction, c: HudCommands) {
    Row(
        Modifier.fillMaxWidth().background(Color(0x22FFFFFF), RoundedCornerShape(6.dp)).border(BorderStroke(1.dp, GlassLine), RoundedCornerShape(6.dp))
            .clickable { c.act(action) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(HudGlyph.Play, 16.dp); Spacer(Modifier.width(12.dp))
        Text(
            stringResource(when (action) {
                CreatureAction.Approve -> Res.string.spatial_action_approve
                CreatureAction.RejectPlan -> Res.string.spatial_action_reject_plan
                CreatureAction.Retry -> Res.string.spatial_action_retry
                CreatureAction.Stop -> Res.string.spatial_action_stop
            }),
            style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 18.sp, color = Ink),
        )
    }
}

/** Fit, pan, orbit, zoom out, zoom in and a slider: the camera, by hand. */
@Composable
private fun Toolbar(model: HudModel, c: HudCommands, modifier: Modifier) {
    Row(
        modifier.frosted(RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(HudGlyph.Target, true) { c.fit() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { IconButton(HudGlyph.Move, true, selected = false) { c.drag(HudDrag.Pan) }; Box(Modifier.width(24.dp).height(1.dp).background(if (model.drag == HudDrag.Pan) Ink else Color.Transparent)) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { IconButton(HudGlyph.Orbit, true) { c.drag(HudDrag.Orbit) }; Box(Modifier.width(24.dp).height(1.dp).background(if (model.drag == HudDrag.Orbit) Ink else Color.Transparent)) }
        IconButton(HudGlyph.ZoomOut, true) { c.zoomBy(1.18f) }
        IconButton(HudGlyph.ZoomIn, true) { c.zoomBy(.85f) }
        Spacer(Modifier.width(6.dp))
        ZoomSlider(model.zoom, c.zoomTo, Modifier.width(190.dp))
        Spacer(Modifier.width(10.dp))
        Text(model.qualityLabel.uppercase(), style = capsStyle(9), modifier = Modifier.clickable { c.quality() }.padding(8.dp))
    }
}

@Composable
private fun ZoomSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier.height(30.dp), contentAlignment = Alignment.CenterStart) {
        val w = maxWidth
        Box(
            Modifier.fillMaxWidth().height(24.dp)
                .pointerInput(Unit) { detectTapGestures { onChange((it.x / size.width).coerceIn(0f, 1f)) } }
                .pointerInput(Unit) { detectDragGestures { change, _ -> onChange((change.position.x / size.width).coerceIn(0f, 1f)) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(GlassLine))
            Box(Modifier.offset(x = (w.value * value.coerceIn(0f, 1f) - 6f).dp).size(12.dp).background(Ink, CircleShape))
        }
    }
}

// ---- Immersive (phone, tablet, web) ------------------------------------------------------------------------------------------

@Composable
private fun Immersive(model: HudModel, c: HudCommands, wide: Boolean) {
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(HudGlyph.Logo, 24.dp); Spacer(Modifier.width(14.dp))
            Text(stringResource(Res.string.hud_wordmark).uppercase().toList().joinToString(" "), style = capsStyle(15, Ink))
            if (wide) { Spacer(Modifier.width(28.dp)); Crumb(model.crumb) }
            Spacer(Modifier.weight(1f))
            IconButton(HudGlyph.Search, false); IconButton(HudGlyph.Graph, false); HudBell(model.waiting, c); HudGearButton()
        }
        if (!wide) Box(Modifier.padding(start = 22.dp, top = 64.dp)) { Crumb(model.crumb) }
        if (wide) {
            // A short run of round buttons down the left, on a gentle curve, joined by a thin line.
            Box(Modifier.align(Alignment.CenterStart).padding(start = 22.dp, bottom = 40.dp).size(width = 80.dp, height = 250.dp)) {
                Canvas(Modifier.fillMaxSize()) {
                    val path = Path().apply { moveTo(size.width * .35f, -60.dp.toPx()); cubicTo(size.width * .1f, 40.dp.toPx(), size.width * .1f, size.height * .6f, size.width * .5f, size.height) }
                    drawPath(path, Ink.copy(alpha = .3f), style = Stroke(1f))
                }
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.offset(x = 0.dp)) { IconButton(HudGlyph.Logo, true, 26.dp, selected = model.place == HudPlace.Colony) { c.place(HudPlace.Colony) } }
                    Box(Modifier.offset(x = (-6).dp)) { IconButton(HudGlyph.Hourglass, false, 22.dp) }
                    Box(Modifier.offset(x = (-4).dp)) { IconButton(HudGlyph.Layers, true, 22.dp, selected = model.place == HudPlace.Memory) { c.place(HudPlace.Memory) } }
                    Box(Modifier.offset(x = 6.dp)) { IconButton(HudGlyph.Waves, false, 22.dp) }
                }
            }
        }
        // The selected creature's own card, beside it.
        val card = model.card; val at = model.anchor
        if (card != null && at != null) BoxWithConstraints(Modifier.fillMaxSize()) {
            val x = (at.first * maxWidth.value).coerceIn(8f, (maxWidth.value - 200f).coerceAtLeast(8f))
            val y = (at.second * maxHeight.value - 130f).coerceIn(80f, (maxHeight.value - 230f).coerceAtLeast(80f))
            Column(Modifier.offset(x = (x + 110f).dp.coerceAtMost(maxWidth - 200.dp), y = y.dp).width(176.dp).background(Color(0x66061A1C), RoundedCornerShape(10.dp)).padding(12.dp)) {
                Text(card.title, style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 26.sp, color = Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.subtitle.uppercase(), style = capsStyle(9), modifier = Modifier.padding(bottom = 10.dp))
                card.actions.forEach { action -> Box(Modifier.padding(bottom = 6.dp)) { ActionButton(action, c) } }
                for ((glyph, label, live) in listOf(
                    Triple(HudGlyph.Play, Res.string.hud_menu_train, false), Triple(HudGlyph.Graph, Res.string.hud_menu_collaborate, false),
                    Triple(HudGlyph.Dots, Res.string.hud_menu_evolve, false), Triple(HudGlyph.Layers, Res.string.hud_menu_memory, true),
                )) Row(
                    Modifier.padding(vertical = 7.dp).alpha(if (live) 1f else .42f).then(if (live) Modifier.clickable { c.place(HudPlace.Memory) } else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) { Glyph(glyph, 16.dp); Spacer(Modifier.width(14.dp)); Text(stringResource(label), style = TextStyle(fontFamily = serif(), fontSize = 17.sp, color = Ink)) }
            }
        }
        if (wide) {
            Row(Modifier.align(Alignment.BottomStart).padding(start = 26.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Gizmo(model.azimuth, model.elevation, rings = true, Modifier.size(width = 120.dp, height = 70.dp).offset(y = (-34).dp))
                Spacer(Modifier.width(18.dp))
                for ((label, glyph) in listOf(Res.string.hud_hint_orbit to HudGlyph.Orbit, Res.string.hud_hint_pan to HudGlyph.Move, Res.string.hud_hint_zoom to HudGlyph.ZoomIn)) {
                    Row(Modifier.padding(end = 18.dp), verticalAlignment = Alignment.CenterVertically) { Glyph(glyph, 16.dp, Dim); Spacer(Modifier.width(8.dp)); Text(stringResource(label), style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Dim)) }
                }
            }
            // Breed, Train, Evolve: dimmed until there is something behind them.
            Row(Modifier.align(Alignment.BottomEnd).padding(end = 30.dp, bottom = 24.dp).alpha(.42f), verticalAlignment = Alignment.Bottom) {
                for (label in listOf(Res.string.hud_place_breed, Res.string.hud_place_train, Res.string.hud_place_evolve)) Column(Modifier.padding(start = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(8.dp).background(Ink, CircleShape)); Spacer(Modifier.height(8.dp)); Text(stringResource(label), style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Ink))
                }
            }
        } else {
            Gizmo(model.azimuth, model.elevation, rings = true, Modifier.align(Alignment.BottomStart).padding(start = 18.dp, bottom = 96.dp).size(width = 100.dp, height = 56.dp))
            Text(stringResource(Res.string.hud_drag_to_orbit).uppercase(), style = capsStyle(9), modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 104.dp))
            // A bar of places.
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                for ((glyph, label, place) in listOf(
                    Triple(HudGlyph.Dots, Res.string.hud_place_breed, null), Triple(HudGlyph.Graph, Res.string.hud_place_train, null),
                    Triple(HudGlyph.Arrow, Res.string.hud_place_evolve, null), Triple(HudGlyph.Layers, Res.string.hud_place_memory, HudPlace.Memory),
                    Triple(HudGlyph.Check, Res.string.hud_place_tasks, null),
                )) {
                    val live = place != null
                    Column(
                        Modifier.alpha(if (live) 1f else .4f).then(if (live) Modifier.clickable { c.place(place!!) } else Modifier).padding(horizontal = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { Glyph(glyph, 22.dp); Spacer(Modifier.height(6.dp)); Text(stringResource(label), style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Ink)) }
                }
            }
        }
    }
}

@Composable
private fun Crumb(selected: String) =
    CrumbTrail(listOf(stringResource(Res.string.hud_crumb_hive), stringResource(Res.string.hud_place_colony), selected))

/** The trail of where the keeper is; the last part is the one underlined. */
@Composable
private fun CrumbTrail(parts: List<String>) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        for ((i, part) in parts.withIndex()) {
            val last = i == parts.lastIndex
            if (i > 0) Text("›", style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Dim), modifier = Modifier.padding(horizontal = 10.dp))
            Column {
                Text(part, style = TextStyle(fontFamily = serif(), fontSize = 17.sp, color = if (last) Ink else Dim), maxLines = 1)
                if (last) Box(Modifier.width(24.dp).height(1.dp).background(Ink))
            }
        }
    }
}

/**
 * The HUD before the first feeding: the chrome that needs no run (the name, where the keeper is, the gear) and the view's own globe
 * with the hint that the world can be turned by hand. Everything else waits for something to act on.
 */
@Composable
internal fun IdleHud(azimuth: Float, elevation: Float, workspace: Boolean, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = LocalHudBottomInset.current)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(HudGlyph.Logo, 24.dp); Spacer(Modifier.width(14.dp))
                Text(stringResource(Res.string.hud_wordmark).uppercase().toList().joinToString(" "), style = capsStyle(15, Ink))
                if (wide) { Spacer(Modifier.width(28.dp)); CrumbTrail(listOf(stringResource(Res.string.hud_crumb_hive), stringResource(Res.string.hud_place_colony))) }
                Spacer(Modifier.weight(1f))
                HudGearButton()
            }
            if (!wide) Box(Modifier.padding(start = 22.dp, top = 64.dp)) { CrumbTrail(listOf(stringResource(Res.string.hud_crumb_hive), stringResource(Res.string.hud_place_colony))) }
            Gizmo(
                azimuth, elevation, rings = !workspace,
                Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 24.dp).size(width = 110.dp, height = 70.dp),
            )
            Text(
                stringResource(Res.string.hud_drag_to_orbit).uppercase(), style = capsStyle(9),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp),
            )
        }
    }
}

/** A wireframe of the view's orientation: a sphere (workspace) or a few rings (immersive), with a dot where the camera looks from. */
@Composable
private fun Gizmo(azimuth: Float, elevation: Float, rings: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val line = Ink.copy(alpha = .55f)
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = minOf(size.width, size.height) / 2f - 4.dp.toPx()
        val e = elevation.coerceIn(-80f, 80f) * PI.toFloat() / 180f
        val a = azimuth * PI.toFloat() / 180f
        if (rings) {
            for (k in 1..3) drawOval(line.copy(alpha = .3f + .1f * k), Offset(c.x - r * (k / 3f) * 1.5f, c.y - r * (k / 3f) * .5f), Size(r * (k / 3f) * 3f, r * (k / 3f)), style = Stroke(1f))
        } else {
            drawCircle(line, r, c, style = Stroke(1f))
            drawOval(line, Offset(c.x - r, c.y - r * sin(e).coerceAtLeast(.08f)), Size(2f * r, 2f * r * sin(e).coerceAtLeast(.08f)), style = Stroke(1f))
            drawOval(line, Offset(c.x - r * kotlin.math.abs(cos(a)).coerceAtLeast(.08f), c.y - r), Size(2f * r * kotlin.math.abs(cos(a)).coerceAtLeast(.08f), 2f * r), style = Stroke(1f))
        }
        val dot = Offset(c.x + sin(a) * cos(e) * r, c.y - sin(e) * r * (if (rings) .5f else 1f))
        drawCircle(Ink, 3.5.dp.toPx(), dot)
    }
}

/** The label the memory network wears in the world. */
@Composable
internal fun hudMemoryLabel(notes: Int): Pair<String, String> = stringResource(Res.string.hud_memory_label) to stringResource(Res.string.hud_memory_notes, notes)

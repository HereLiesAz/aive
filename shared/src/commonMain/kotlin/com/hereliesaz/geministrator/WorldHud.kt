package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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
import com.hereliesaz.geministrator.resources.hud_cd_fit
import com.hereliesaz.geministrator.resources.hud_cd_orbit
import com.hereliesaz.geministrator.resources.hud_cd_pan
import com.hereliesaz.geministrator.resources.hud_cd_view
import com.hereliesaz.geministrator.resources.hud_cd_zoom_in
import com.hereliesaz.geministrator.resources.hud_cd_zoom_out
import com.hereliesaz.geministrator.resources.hud_cd_zoom_percent
import com.hereliesaz.geministrator.resources.hud_cd_zoom_slider
import com.hereliesaz.geministrator.resources.hud_crumb_hive
import com.hereliesaz.geministrator.resources.timeline_viewing
import com.hereliesaz.geministrator.resources.hud_hint_orbit
import com.hereliesaz.geministrator.resources.hud_hint_pan
import com.hereliesaz.geministrator.resources.hud_hint_zoom
import com.hereliesaz.geministrator.resources.hud_memory_label
import com.hereliesaz.geministrator.resources.hud_memory_notes
import com.hereliesaz.geministrator.resources.hud_memory_notes_drawn
import com.hereliesaz.geministrator.resources.hud_needs_you
import com.hereliesaz.geministrator.resources.hud_place_swarm
import com.hereliesaz.geministrator.resources.hud_place_evolve
import com.hereliesaz.geministrator.resources.hud_place_memory
import com.hereliesaz.geministrator.resources.hud_place_train
import com.hereliesaz.geministrator.resources.hud_settings
import com.hereliesaz.geministrator.resources.places_waiting
import com.hereliesaz.geministrator.resources.hud_wordmark
import com.hereliesaz.geministrator.resources.aive_mark
import org.jetbrains.compose.resources.painterResource
import com.hereliesaz.geministrator.resources.spatial_action_approve
import com.hereliesaz.geministrator.resources.spatial_action_reject_plan
import com.hereliesaz.geministrator.resources.spatial_action_retry
import com.hereliesaz.geministrator.resources.spatial_action_stop
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourTarget
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The world's HUD, from the keeper's concept art: a thin layer over the 3D world, in two layouts. A desktop window gets the workspace
 * (wordmark and places along the top, a rail of verbs, an inspector for the selected creature, a toolbar); a phone and a
 * tablet get the immersive one (breadcrumb, an arc of round buttons, the creature's own card beside it, a bar of places). Only what has
 * something behind it works; the rest is drawn dimmed and does nothing. It draws no data of its own: everything shown is passed in.
 */
internal enum class HudPlace { Swarm, Train, Memory, Evolve }

/** The line glyph a place wears in the navigation. */
internal fun HudPlace.glyph(): HudGlyph = when (this) {
    HudPlace.Swarm -> HudGlyph.Graph
    HudPlace.Train -> HudGlyph.Layers
    HudPlace.Memory -> HudGlyph.Database
    HudPlace.Evolve -> HudGlyph.Hourglass
}

@Composable
internal fun HudPlace.label(): String = stringResource(when (this) {
    HudPlace.Swarm -> Res.string.hud_place_swarm
    HudPlace.Train -> Res.string.hud_place_train
    HudPlace.Memory -> Res.string.hud_place_memory
    HudPlace.Evolve -> Res.string.hud_place_evolve
})

/** What a drag on the world does. */
internal enum class HudDrag { Orbit, Pan }

/** A name on a creature (or the memory): where it is in the world as fractions of the world's box, and what to say. */
internal data class HudLabel(
    val id: String, val x: Float, val y: Float, val title: String, val subtitle: String, val selected: Boolean = false,
    /** The radius, in dp, of the lens's blur disc at the creature ([SpatialOptics.radiusDpAt]; signed, in front of or behind the focus): the name blurs by the same disc. 0 is sharp. */
    val blur: Float = 0f,
)

/** A Source's name beside its vein: where, as fractions of the world's box, turned by [degrees] to run along it. */
internal data class HudVeinName(
    val id: String, val x: Float, val y: Float, val degrees: Float, val text: String,
    /** The name and the creatures the Source feeds, as read aloud. */
    val description: String,
    val finished: Boolean,
    /** As [HudLabel.blur], at the point of the vein the name is beside. */
    val blur: Float = 0f,
)

/** The widest a name is blurred, in dp: past this its words are gone and the blur only costs; a limit of the renderer, as the lens's own widest disc is. */
internal const val HUD_LABEL_MAX_BLUR_DP = 20f

/**
 * How far, in dp, to blur a name whose creature's blur disc has radius [radiusDp]: a Gaussian whose standard deviation is half the disc's radius,
 * which spreads light about as widely as the disc does, held to [HUD_LABEL_MAX_BLUR_DP]. The disc is the lens's own ([SpatialLens]), so a name is as
 * soft as its creature, whatever the window; below the cap there is no cut-off or step.
 */
internal fun hudLabelBlurDp(radiusDp: Float): Float =
    if (radiusDp.isFinite()) minOf(kotlin.math.abs(radiusDp) * .5f, HUD_LABEL_MAX_BLUR_DP) else 0f

/** The selected creature, as the inspector and the card beside it show it. */
internal data class HudCard(
    val id: String = "", val facts: CreatureCardFacts = CreatureCardFacts(),
    val title: String, val subtitle: String, val description: String, val state: String, val stateColor: Color,
    val focus: String, val linked: Int, val actions: List<CreatureAction>,
    /** The step is done in a finished run, so the card offers to run again from it. */
    val canRerun: Boolean = false,
    /** The step's session is live, so the card offers Assign work: the keeper's words go to it. */
    val canMessage: Boolean = false,
    /** The step has started, so the run can be forked from the moment before it did. */
    val canFork: Boolean = false,
    /** What the creature's place in the hive allows: empty for a creature that is not one of the hive's steps. */
    val verbs: List<HiveVerb> = emptyList(),
    /** The memory notes the creature is linked to; the card's Memory tab is there only when there are some. */
    val notes: List<MemoryNoteRef> = emptyList(),
    /** Whether the keeper holds the step's output from the steps after it; null where the card has nothing to hold ([keeperHoldOf]). */
    val held: Boolean? = null,
)

/** A creature waiting on the keeper, as the mailbox lists it. */
internal data class HudWaiting(val id: String, val title: String, val subtitle: String)

internal class HudModel(
    val place: HudPlace,
    val crumb: String,
    val labels: List<HudLabel>,
    val card: HudCard?,
    val drag: HudDrag,
    /** Where the zoom slider sits, 0 (far) to 1 (near). */
    val zoom: Float,
    val qualityLabel: String,
    /** Where the selected creature is in the world's box, for the card beside it. */
    val anchor: Pair<Float, Float>?,
    /** Everyone waiting on the keeper; the mailbox lists them, and carries a dot while there are any. */
    val waiting: List<HudWaiting> = emptyList(),
    /** The places there is something to do in right now, in navigation order; only these are drawn. */
    val places: List<HudPlace> = listOf(HudPlace.Swarm, HudPlace.Memory),
    /** The Sources' names, along their veins. */
    val veins: List<HudVeinName> = emptyList(),
)

internal class HudCommands(
    val place: (HudPlace) -> Unit,
    val fit: () -> Unit,
    val zoomBy: (Float) -> Unit,
    val zoomTo: (Float) -> Unit,
    val drag: (HudDrag) -> Unit,
    val quality: () -> Unit,
    val act: (CreatureAction) -> Unit,
    /** Select a creature by id (the mailbox list takes the keeper to the one waiting). */
    val pick: (String) -> Unit = {},
    /** Runs the finished run again from the selected creature's step; null where the world has no way to. */
    val rerun: (() -> Unit)? = null,
    /** Sends words to the selected creature's live session; null where the world has no way to. */
    val message: ((String) -> Unit)? = null,
    /** Holds the selected creature's output from the steps after it, or releases it; null where the world has no way to. */
    val hold: ((Boolean) -> Unit)? = null,
    /** Opens the fork form at the moment before the selected creature's step started; null where the world has no way to. */
    val fork: (() -> Unit)? = null,
    /** Opens a copy of the hive with the verb done to the selected creature's step; null where the world has no way to. */
    val reshape: ((HiveVerb) -> Unit)? = null,
    /** Selects a memory note by its id in the world (the note panel opens and the camera goes to it). */
    val openNote: (String) -> Unit = {},
    /** Puts the selected creature's card away (the world forgets the selection); null where there is nothing to go back to. */
    val closeCard: (() -> Unit)? = null,
)

/** A creature card's title with its back button at the top-left: back puts the card away and returns to the world. */
@Composable
private fun CardTitleRow(c: HudCommands, title: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        c.closeCard?.let { HudBackButton(it, tag = "card-back") }
        Box(Modifier.weight(1f)) { title() }
    }
}

private val Ink = Color(0xFFE9F1EF)
private val Dim = Color(0xFF9DB3AF)
private val Glass = Color(0xA6061A1C)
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
internal enum class HudGlyph { Logo, Search, Graph, Bell, Mail, Gear, Hourglass, Layers, Waves, Check, Arrow, Target, Move, Orbit, ZoomIn, ZoomOut, Play, Chevron, Link, Dumbbell, Tree, Database, Dots, Send, Close, ChevronLeft, Plus, Minus }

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
        HudGlyph.Mail -> { drawRoundRect(color, p(3f, 5.5f), Size(18f * u, 13f * u), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f * u, 2f * u), style = st); line(3.5f, 6.5f, 12f, 13f); line(12f, 13f, 20.5f, 6.5f) }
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
        HudGlyph.Send -> { line(3f, 4f, 21f, 12f); line(21f, 12f, 3f, 20f); line(3f, 20f, 6f, 12f); line(6f, 12f, 3f, 4f); line(6f, 12f, 21f, 12f) }
        HudGlyph.Plus -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
        HudGlyph.Minus -> { line(5f, 12f, 19f, 12f) }
        HudGlyph.Close -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
        HudGlyph.ChevronLeft -> { line(14f, 8f, 9f, 12f); line(9f, 12f, 14f, 16f) }
        HudGlyph.Database -> { for (y in listOf(6f, 12f, 18f)) { drawOval(color, p(5f, y - 2.5f), Size(14f * u, 5f * u), style = st) } ; line(5f, 6f, 5f, 18f); line(19f, 6f, 19f, 18f) }
    }
}

@Composable
internal fun Glyph(g: HudGlyph, size: Dp = 20.dp, color: Color = Ink, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { glyph(g, color) }
}

/** An icon that does something; dimmed and inert when [live] is false. */
@Composable
private fun IconButton(g: HudGlyph, live: Boolean, description: String, size: Dp = 20.dp, selected: Boolean = false, onClick: () -> Unit = {}) {
    // No edge round the glyph (docs/UI-Conventions.md). The drawn box stays size + 18dp; the touch area is never under 48dp (the outer Box), as the platform guidelines ask.
    Box(
        // Stated outright: the Material helper only enforces its minimum where the platform asks for touch targets, and a desktop window does not.
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .then(if (live) Modifier.tappable(onClick, label = description) else Modifier)
            .semantics { contentDescription = description; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(size + 18.dp).alpha(if (live) 1f else .38f),
            contentAlignment = Alignment.Center,
        ) { Glyph(g, size, if (selected) Ink else Ink.copy(alpha = .85f)) }
    }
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
        HudVeinNames(model.veins, maxWidth, maxHeight)
        HudLabels(model.labels, maxWidth, maxHeight, hideSelectedLine = !workspace)
        // The names float over the world, where the creatures are; the controls keep clear of the system bars, the camera cutout and the keyboard.
        // The prompts stand in the middle of the bottom; on a window wide enough that the desktop's card at the right cannot meet them, the card
        // keeps its whole height instead of being squeezed to what the log leaves.
        val mailbox = LocalWorldMailbox.current
        val refs = LocalRefNavigator.current
        androidx.compose.runtime.SideEffect { mailbox?.let { it.creatures = model.waiting; it.pick = commands.pick }; refs?.let { it.creature = commands.pick; it.note = commands.openNote } }
        val roomBesideThePrompts = workspace && maxWidth >= 1340.dp
        Box(Modifier.fillMaxSize().then(if (roomBesideThePrompts) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier.abovePrompts())) {
            if (workspace) Workspace(model, commands) else Immersive(model, commands, wide)
        }
        if (model.places.size > 1 || LocalSourcesOpener.current != null) HudRail(model.places, model.place, commands.place, Modifier.align(Alignment.BottomCenter))
    }
}

// ---- Labels ------------------------------------------------------------------------------------------------------------------

/** Each Source's name, written along its vein and just above it. A box centred on the vein is turned, and the words stand in its upper half. */
@Composable
private fun HudVeinNames(names: List<HudVeinName>, width: Dp, height: Dp) {
    val placed = ArrayList<HudVeinName>()
    for (n in names) {
        if (placed.none { kotlin.math.abs(it.x - n.x) * width.value < 120f && kotlin.math.abs(it.y - n.y) * height.value < 28f }) placed += n
    }
    for (n in placed) {
        val blurDp = hudLabelBlurDp(n.blur)
        val soft = if (blurDp > 0f) Modifier.blur(blurDp.dp, BlurredEdgeTreatment.Unbounded) else Modifier
        Box(
            Modifier.offset {
                IntOffset((n.x * width.toPx()).toInt() - VEIN_NAME_WIDTH.roundToPx() / 2, (n.y * height.toPx()).toInt() - VEIN_NAME_HEIGHT.roundToPx() / 2)
            }.size(VEIN_NAME_WIDTH, VEIN_NAME_HEIGHT).graphicsLayer { rotationZ = n.degrees }.then(soft),
            contentAlignment = Alignment.TopCenter,
        ) {
            Text(
                n.text, modifier = Modifier.semantics { contentDescription = n.description },
                style = TextStyle(
                    fontFamily = serif(), fontSize = 16.sp, color = if (n.finished) VeinNameFinished else VeinName,
                    shadow = Shadow(Color.Black, blurRadius = 8f),
                ),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val VeinName = Color(0xF2FFD6DE)
private val VeinNameFinished = Color(0x99BEAAB4)
private val VEIN_NAME_WIDTH = 220.dp
private val VEIN_NAME_HEIGHT = 44.dp

@Composable
private fun HudLabels(labels: List<HudLabel>, width: Dp, height: Dp, hideSelectedLine: Boolean) {
    // Names on the creatures nearest the middle first, skipping any that would sit on one already placed, so the view is never a wall of text.
    val placed = ArrayList<HudLabel>()
    for (l in labels.filterNot { hideSelectedLine && it.selected }.sortedBy { (it.x - .5f) * (it.x - .5f) + (it.y - .5f) * (it.y - .5f) }.sortedByDescending { it.selected }) {
        if (placed.size >= 7) break
        if (placed.none { kotlin.math.abs(it.x - l.x) * width.value < 175f && kotlin.math.abs(it.y - l.y) * height.value < 54f }) placed += l
    }
    // Each name is drawn through the same lens as the creature it names: its line and its words blur with its distance from the focus. Each name is
    // one small layer (its own box, not the screen) so the blur costs a few hundred pixels, not a screen's worth, every frame the names move.
    for (l in placed) {
        val blurDp = hudLabelBlurDp(l.blur)
        val soft = if (blurDp > 0f) Modifier.blur(blurDp.dp, BlurredEdgeTreatment.Unbounded) else Modifier
        Box(
            Modifier.offset { IntOffset((l.x * width.toPx()).toInt() - LABEL_ANCHOR_X.roundToPx(), (l.y * height.toPx()).toInt() - LABEL_ANCHOR_Y.roundToPx()) }
                .size(LABEL_BOX_WIDTH, LABEL_BOX_HEIGHT).then(soft),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val at = Offset(LABEL_ANCHOR_X.toPx(), LABEL_ANCHOR_Y.toPx())
                val corner = Offset(at.x + 34.dp.toPx(), at.y - 37.dp.toPx())
                val tone = Ink.copy(alpha = if (l.selected) .95f else .7f)
                drawLine(tone, at, corner, strokeWidth = 1f)
                drawLine(tone, corner, Offset(corner.x + 120.dp.toPx(), corner.y), strokeWidth = 1f)
                drawCircle(tone, 2.5.dp.toPx(), at)
            }
            Column(Modifier.offset(LABEL_ANCHOR_X + 36.dp, LABEL_ANCHOR_Y - 62.dp).width(150.dp)) {
                Text(l.title, style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = if (l.selected) 22.sp else 18.sp, color = Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(l.subtitle.uppercase(), style = capsStyle(9), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Where a name's anchor (the creature) sits inside the name's own box, and the box's size: the line, the dot and the words, with room for the blur's edge. */
private val LABEL_ANCHOR_X = 24.dp
private val LABEL_ANCHOR_Y = 72.dp
private val LABEL_BOX_WIDTH = 230.dp
private val LABEL_BOX_HEIGHT = 96.dp

// ---- Workspace (desktop window) ------------------------------------------------------------------------------------------------

@Composable
private fun Workspace(model: HudModel, c: HudCommands) {
    // The camera's hand controls are out of the way until the keeper asks for them.
    var viewOpen by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        // Top: the wordmark, and the view button and the mailbox at the right; Settings is the last item of the rail. The places are the rail along the bottom.
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            AppMark(32.dp); Spacer(Modifier.width(14.dp))
            Wordmark(TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 32.sp, color = Ink))
            Spacer(Modifier.weight(1f))
            IconButton(HudGlyph.Target, true, stringResource(Res.string.hud_cd_view), selected = viewOpen) { viewOpen = !viewOpen }
            MailboxButton()
        }
        // Right: the camera's controls when asked for, and the selected creature under them.
        // The rail runs along the bottom edge, so the card stops above it.
        // Where the world holds the windows in its left column (a desktop window), the camera's controls and the card stand there, with the other
        // windows, and this column is empty; with no such column they stand here, as they always did.
        val docked = LocalDialogs.current != null
        Column(Modifier.align(Alignment.TopEnd).padding(top = hudBandBottom(true), end = 24.dp, bottom = 96.dp).width(DialogWidths.SideColumn).then(if (docked) Modifier else Modifier.scrollWithArrows()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (viewOpen) PresentDialog(DialogId.View, { viewOpen = false }) { ViewPanel(model, c) }
        model.card?.let { card ->
          PresentDialog(DialogId.Creature, { c.closeCard?.invoke() }) {
            // In the column the card is given a height and scrolls inside it; here the column scrolls, and a scroll inside it would be measured unbounded.
            Column(
                Modifier.fillMaxWidth().dialogSurface(moodWash(card.facts.mood)).then(if (docked) Modifier.scrollWithArrows() else Modifier).padding(DIALOG_PAD),
            ) {
                CardTitleRow(c) { Text(card.title, style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 30.sp, color = Ink), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Text(card.subtitle.uppercase(), style = capsStyle(10), modifier = Modifier.padding(top = 2.dp))
                CreatureCardBody(card, c)
            }
          }
        }
        }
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
internal fun ActionButton(action: CreatureAction, c: HudCommands) {
    Row(
        Modifier.fillMaxWidth().background(Color(0x22FFFFFF), RectangleShape).controlEdge()
            .tappable({ c.act(action) }).padding(horizontal = 16.dp, vertical = 12.dp),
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

/** The camera, by hand: fit, what a drag does, zoom and its slider, the picture quality, and which hand the keeper has (a mouse or a trackpad). Shown only when asked for. */
@Composable
private fun ViewPanel(model: HudModel, c: HudCommands) {
    Column(Modifier.fillMaxWidth().dialogSurface().padding(horizontal = DIALOG_PAD, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(HudGlyph.Target, true, stringResource(Res.string.hud_cd_fit)) { c.fit() }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { IconButton(HudGlyph.Move, true, stringResource(Res.string.hud_cd_pan), selected = false) { c.drag(HudDrag.Pan) }; Box(Modifier.width(24.dp).height(1.dp).background(if (model.drag == HudDrag.Pan) Ink else Color.Transparent)) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { IconButton(HudGlyph.Orbit, true, stringResource(Res.string.hud_cd_orbit)) { c.drag(HudDrag.Orbit) }; Box(Modifier.width(24.dp).height(1.dp).background(if (model.drag == HudDrag.Orbit) Ink else Color.Transparent)) }
            IconButton(HudGlyph.ZoomOut, true, stringResource(Res.string.hud_cd_zoom_out)) { c.zoomBy(1.18f) }
            IconButton(HudGlyph.ZoomIn, true, stringResource(Res.string.hud_cd_zoom_in)) { c.zoomBy(.85f) }
        }
        ZoomSlider(model.zoom, c.zoomTo, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            for (scheme in PointerScheme.values()) ChoiceRow(scheme.name.uppercase(), PointerSchemes.current == scheme, { PointerSchemes.set(scheme) }, Modifier.padding(end = 18.dp), tag = "hud-pointer-${scheme.name}")
            Spacer(Modifier.weight(1f))
            HudAction(model.qualityLabel.uppercase(), { c.quality() }, tag = "hud-quality")
        }
    }
}

@Composable
private fun ZoomSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    val name = stringResource(Res.string.hud_cd_zoom_slider)
    val percent = stringResource(Res.string.hud_cd_zoom_percent, (value.coerceIn(0f, 1f) * 100).toInt())
    HudSlider(value, onChange, name, percent, modifier)
}

/** A thin 0..1 slider: a tap or drag sets the value, and a screen reader can read and set it. */
@Composable
internal fun HudSlider(value: Float, onChange: (Float) -> Unit, name: String, percent: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier.heightIn(min = 48.dp).semantics {
            contentDescription = name
            stateDescription = percent
            progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(0f, 1f), 0f..1f)
            setProgress { target -> onChange(target.coerceIn(0f, 1f)); true }
        },
        contentAlignment = Alignment.CenterStart,
    ) {
        val w = maxWidth
        Box(
            Modifier.fillMaxWidth().height(24.dp)
                .pointerInput(Unit) { detectTapGestures { onChange((it.x / size.width).coerceIn(0f, 1f)) } }
                .pointerInput(Unit) { detectDragGestures { change, _ -> onChange((change.position.x / size.width).coerceIn(0f, 1f)) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(GlassLine))
            Box(Modifier.offset(x = (w.value * value.coerceIn(0f, 1f) - 6f).dp).size(12.dp).background(Ink, RectangleShape))
        }
    }
}

// ---- Immersive (phone, tablet) ------------------------------------------------------------------------------------------

@Composable
private fun Immersive(model: HudModel, c: HudCommands, wide: Boolean) {
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            AppMark(24.dp); Spacer(Modifier.width(14.dp))
            Wordmark(capsStyle(15, Ink))
            if (wide) { Spacer(Modifier.width(28.dp)); Crumb(model.place, model.crumb) }
            Spacer(Modifier.weight(1f))
            MailboxButton()
        }
        if (!wide) Box(Modifier.padding(start = 22.dp, top = 64.dp)) { Crumb(model.place, model.crumb) }
        // The places are the rail along the bottom, on every layout: a second run of round buttons down the left made two navigations on a tablet and a wide page.
        // The selected creature's own card: where the desktop has it (right) on a wide window, a sheet over the bar on a phone.
        val card = model.card
        if (card != null) {
            val body: @Composable () -> Unit = {
                CardTitleRow(c) { Text(card.title, style = TextStyle(fontFamily = serif(FontWeight.Medium), fontSize = 26.sp, color = Ink), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Text(card.subtitle.uppercase(), style = capsStyle(9), modifier = Modifier.padding(bottom = 6.dp))
                CreatureCardBody(card, c)
            }
            if (wide) Column(
                Modifier.align(Alignment.TopEnd).padding(top = hudBandBottom(true) + 12.dp, end = 24.dp, bottom = 96.dp).width(DialogWidths.SideCard)
                    .dialogSurface(moodWash(card.facts.mood)).scrollWithArrows().padding(DIALOG_PAD),
            ) { body() } else CreatureCardSheet(card, c, Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 12.dp), body)
        }
        if (wide) {
            Row(Modifier.align(Alignment.BottomStart).padding(start = 26.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((label, glyph) in listOf(Res.string.hud_hint_orbit to HudGlyph.Orbit, Res.string.hud_hint_pan to HudGlyph.Move, Res.string.hud_hint_zoom to HudGlyph.ZoomIn)) {
                    Row(Modifier.padding(end = 18.dp), verticalAlignment = Alignment.CenterVertically) { Glyph(glyph, 16.dp, Dim); Spacer(Modifier.width(8.dp)); Text(stringResource(label), style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Dim)) }
                }
            }
        }
    }
}

/** The tutorial can point at the Memory place; the other places carry no target. */
private fun placeTour(place: HudPlace): Modifier =
    if (place == HudPlace.Memory) Modifier.tourTarget(TourTargetId.MEMORY_BUTTON) else Modifier

/** How tall the rail of places is above the system's bottom bar; what the world's prompts stand on. */
internal val HUD_RAIL_HEIGHT = 72.dp

/** The size of the words under the rail's icons: a length, not a text size, so it never scales. */
private val RAIL_LABEL = 8.dp

/** The rail never grows wider than this: on a desktop window it is a centred bar, not a band from one edge to the other. Phones are narrower, so it still fills them. */
internal val HUD_RAIL_MAX_WIDTH = DialogWidths.Rail

/**
 * The rail along the bottom edge, on every layout: a line glyph over a word for each place, the one you are in in full ink and underlined.
 * Only places with something to do are in it. It sits under everything else the world says; the prompts and panels stand on it.
 * It keeps clear of the system bars but not the keyboard: it stays at the screen's edge and the keyboard covers it, rather than the rail stretching to meet it.
 */
@Composable
internal fun HudRail(places: List<HudPlace>, active: HudPlace, onPlace: (HudPlace) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.widthIn(max = HUD_RAIL_MAX_WIDTH).fillMaxWidth().frosted(RectangleShape)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(GlassLine))
        PlaceBar(places, active, onPlace, Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).height(HUD_RAIL_HEIGHT - 1.dp))
    }
}

/** How many things wait in Evolve's Decisions: the rail badges Evolve with it, so it is seen from anywhere. */
internal val LocalDecisionsWaiting = androidx.compose.runtime.compositionLocalOf { 0 }

/** Whether Settings is open, so the rail can show its item as the one the keeper is in. */
internal val LocalSettingsOpen = androidx.compose.runtime.compositionLocalOf { false }

/** A place is lit (inked, underlined) only while Settings is shut: with Settings open, it alone is the item the keeper is in. */
internal fun railItemActive(active: HudPlace, place: HudPlace, settingsShown: Boolean): Boolean = !settingsShown && active == place

@Composable
private fun PlaceBar(places: List<HudPlace>, active: HudPlace, onPlace: (HudPlace) -> Unit, modifier: Modifier = Modifier) {
    val openSettings = LocalSourcesOpener.current
    val settingsShown = LocalSettingsOpen.current
    val waiting = LocalDecisionsWaiting.current
    // One size for every label however many there are, fixed in dp so neither text-size setting grows it: the longest (SETTINGS) stays
    // under its icon on a 360dp phone with six items.
    val labelSize = with(LocalDensity.current) { RAIL_LABEL.toSp() }
    @Composable fun label(color: Color) = capsStyle(color = color).copy(fontSize = labelSize, letterSpacing = labelSize * .08f)
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (place in places) Column(Modifier.weight(1f).heightIn(min = 48.dp).selectable(selected = railItemActive(active, place, settingsShown), role = Role.Tab) { onPlace(place) }.padding(horizontal = 2.dp).then(placeTour(place)), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Glyph(place.glyph(), 22.dp, if (railItemActive(active, place, settingsShown)) Ink else Dim)
                if (place == HudPlace.Evolve && waiting > 0) {
                    val said = stringResource(Res.string.places_waiting, waiting)
                    Text(
                        waiting.toString(), style = capsStyle(10, Ember), maxLines = 1, softWrap = false,
                        modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-6).dp).testTag("rail-evolve-waiting").semantics { contentDescription = said },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(place.label().uppercase(), style = label(if (railItemActive(active, place, settingsShown)) Ink else Dim), maxLines = 1, softWrap = false)
            Box(Modifier.padding(top = 5.dp).width(36.dp).height(1.dp).background(if (railItemActive(active, place, settingsShown)) Ink else Color.Transparent))
        }
        // Settings is a place on the rail like the others: the gear, and the word, wherever the platform has settings to offer.
        if (openSettings != null) Column(Modifier.weight(1f).tappable({ openSettings() }, role = Role.Tab).padding(horizontal = 2.dp).testTag("rail-settings"), horizontalAlignment = Alignment.CenterHorizontally) {
            Glyph(HudGlyph.Gear, 22.dp, if (settingsShown) Ink else Dim); Spacer(Modifier.height(6.dp))
            Text(stringResource(Res.string.hud_settings).uppercase(), style = label(if (settingsShown) Ink else Dim), maxLines = 1, softWrap = false)
            Box(Modifier.padding(top = 5.dp).width(36.dp).height(1.dp).background(if (settingsShown) Ink else Color.Transparent))
        }
    }
}

/**
 * The trail to where the keeper is. In the Swarm it is Hive › Swarm, then the [selected] creature; in any other place, or in Settings, it is
 * Hive › that place's name (the Swarm's creature is not where they are).
 */
@Composable
private fun Crumb(place: HudPlace, selected: String? = null) {
    val hive = stringResource(Res.string.hud_crumb_hive) to Ref.Hive
    val parts: List<Pair<String, Ref?>> = when {
        LocalSettingsOpen.current -> listOf(hive, stringResource(Res.string.hud_settings) to null)
        place != HudPlace.Swarm -> listOf(hive, place.label() to null)
        else -> listOfNotNull(hive, stringResource(Res.string.hud_place_swarm) to Ref.Place(HudPlace.Swarm), selected?.let { it to null })
    }
    CrumbTrail(parts)
}

/** The app's monochrome icon, white, in the top-left corner. */
@Composable
private fun AppMark(size: androidx.compose.ui.unit.Dp) =
    androidx.compose.foundation.Image(
        painterResource(Res.drawable.aive_mark), contentDescription = null, modifier = Modifier.size(size),
        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White),
    )

/** "THE AIVE" in capitals, with the "HE" of "THE" smaller than the rest. */
@Composable
private fun Wordmark(style: TextStyle) {
    val words = stringResource(Res.string.hud_wordmark).uppercase().split(' ')
    val text = androidx.compose.ui.text.buildAnnotatedString {
        words.forEachIndexed { w, word ->
            if (w > 0) append("  ")
            word.forEachIndexed { i, ch ->
                if (w == 0 && i > 0 && words.size > 1) withStyle(SpanStyle(fontSize = style.fontSize * 0.7f)) { append(ch) } else append(ch)
            }
        }
    }
    Text(text, style = style, maxLines = 1)
}

/** The trail of where the keeper is; the last part is the one underlined. */
// The parts sit on one baseline, not centred: a part that is a link is a 48dp touch box with its text at the top, so
// centring left the links riding above the chevrons and the current part.
@Composable
internal fun CrumbTrail(parts: List<Pair<String, Ref?>>) {
    // While the keeper looks at an earlier tick of the run (the timeline), the trail says so: the way back to the live run is its Hive crumb.
    val scrub = LocalTimelineScrub.current
    val viewing = scrub?.tick
    Row {
        for ((i, pair) in parts.withIndex()) {
            val (part, ref) = pair
            val last = i == parts.lastIndex
            if (i > 0) Text("›", style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Dim), modifier = Modifier.alignByBaseline().padding(horizontal = 10.dp))
            Column(Modifier.alignByBaseline().width(IntrinsicSize.Max)) {
                val crumbStyle = TextStyle(fontFamily = serif(), fontSize = 17.sp, color = if (last) Ink else Dim)
                if (ref != null && !last) RefText(part, ref, crumbStyle, maxLines = 1) else Text(part, style = crumbStyle, maxLines = 1)
                if (last) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink))
            }
        }
        if (viewing != null) {
            Text("·", style = TextStyle(fontFamily = serif(), fontSize = 16.sp, color = Dim), modifier = Modifier.alignByBaseline().padding(horizontal = 10.dp))
            Text(
                stringResource(Res.string.timeline_viewing, viewing, LocalTimelineLast.current),
                style = TextStyle(fontFamily = serif(FontWeight.Bold), fontSize = 15.sp, color = Ink), maxLines = 1,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

/**
 * The HUD before the first feeding: the chrome that needs no run (the name, where the keeper is) and the hint that the world
 * can be turned by hand. Everything else waits for something to act on.
 */
@Composable
internal fun IdleHud(places: List<HudPlace>, active: HudPlace, onPlace: (HudPlace) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Box(Modifier.fillMaxSize().abovePrompts()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                AppMark(24.dp); Spacer(Modifier.width(14.dp))
                Wordmark(capsStyle(15, Ink))
                if (wide) { Spacer(Modifier.width(28.dp)); Crumb(active) }
                Spacer(Modifier.weight(1f))
                MailboxButton()
            }
            if (!wide) Box(Modifier.padding(start = 22.dp, top = 64.dp)) { Crumb(active) }
        }
        // Only when there is somewhere else to go.
        if (places.size > 1 || LocalSourcesOpener.current != null) HudRail(places, active, onPlace, Modifier.align(Alignment.BottomCenter))
    }
}

/** The label the memory network wears in the world. */
@Composable
internal fun hudMemoryLabel(notes: Int, drawn: Int): Pair<String, String> = stringResource(Res.string.hud_memory_label) to
    if (drawn < notes) stringResource(Res.string.hud_memory_notes_drawn, notes, drawn) else stringResource(Res.string.hud_memory_notes, notes)

package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * The world as a picture, where the surface draws it as one (the desktop's offscreen render): its latest frame, and where and how big it
 * is on screen. Glass panels blur it behind themselves. Null where the world is a native view that Compose cannot sample.
 */
internal class WorldBackdrop {
    var image by mutableStateOf<ImageBitmap?>(null)
    var origin by mutableStateOf(Offset.Zero)
    var size by mutableStateOf(IntSize.Zero)
}

internal val LocalWorldBackdrop = compositionLocalOf<WorldBackdrop?> { null }

/** Where the prompts end, measured up from the screen's bottom (the bars, the rail of places or the keyboard, and the box above them): the one bottom edge the HUD, dock, timeline and tour stand on. */
internal val LocalHudBottomInset = compositionLocalOf { 0.dp }

/** The top of the screen the HUD keeps for itself (wordmark, crumbs, mailbox): a sheet standing over the bottom never grows into it. */
internal val HUD_TOP_RESERVE = 104.dp

/** The least a sheet is given, however little room is left (a landscape phone with the keyboard up): enough for a title and a row or two. */
internal val HUD_SHEET_FLOOR = 160.dp

/**
 * The tallest a sheet may stand, given the room [available] to it (what is left above the prompts, the rail and the keyboard).
 * It is that room less the HUD's own top, never below the floor and never more than the room there is.
 */
internal fun sheetMaxHeight(available: Dp, topReserve: Dp = hudBandBottom(false), floor: Dp = HUD_SHEET_FLOOR): Dp =
    (available - topReserve).coerceAtLeast(floor).coerceAtMost(available)

/**
 * Sizes a sheet to its content, up to the room its parent leaves it (see [sheetMaxHeight]). Sheets standing over the same edge
 * (a place's dialog, the queen's card, a note) share this, so each grows and shrinks with the prompts and the keyboard beneath it
 * instead of keeping a height of its own that the others can be drawn through.
 */
@Composable
internal fun Modifier.sheetHeight(): Modifier {
    val reserve = LocalSheetReserve.current
    return layout { measurable, constraints ->
        val capped = if (constraints.hasBoundedHeight) constraints.copy(maxHeight = sheetMaxHeight(constraints.maxHeight.toDp(), reserve).roundToPx().coerceAtMost(constraints.maxHeight).coerceAtLeast(constraints.minHeight)) else constraints
        val placeable = measurable.measure(capped)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

/** The top a sheet keeps clear of: the HUD's, unless the [DialogDock] already budgeted its room, then none. */
internal val LocalSheetReserve = compositionLocalOf { hudBandBottom(false) }

/** True inside a sheet that scrolls as a whole: what it holds must not scroll again inside it, or the lists in it are cut short at a height of their own. */
internal val LocalSheetScrolls = compositionLocalOf { false }

/** A section's own scrolling list: capped at [max] where it stands alone, left to the sheet around it where the sheet scrolls as a whole. */
@Composable
internal fun Modifier.listScroll(max: Dp): Modifier =
    if (LocalSheetScrolls.current) this else this.heightIn(max = max).scrollWithArrows()

/** The one glass: light frost, 80% over the blurred world (86% where nothing is sampled). No dark scrim sits under it. */
internal val GlassTint = Color(0xCCF3F7F6)
internal val GlassTintFlat = Color(0xDBF3F7F6)

/** Text on the glass: dark ink, and a dimmer teal for secondary text, each 4.5:1 or better over any backdrop (GlassContrastTest). The hairline is the ink at 45%. */
internal val GlassInk = Color(0xFF0B1A1B)
internal val GlassDim = Color(0xFF2F4543)
internal val GlassHairline = Color(0x730B1A1B)

/**
 * Frosted glass: what is behind the panel, blurred, under a light frost. It draws no edge: the one outline is `dialogSurface`'s (DialogFrame.kt). Where the world cannot be sampled the panel
 * is a denser frost instead, so its text stays readable. Put it where `background` would go, before the padding.
 */
@Composable
internal fun Modifier.frosted(shape: Shape): Modifier {
    val backdrop = LocalWorldBackdrop.current
    val layer = rememberGraphicsLayer()
    var panel by remember { mutableStateOf(Offset.Zero) }
    return this.onGloballyPositioned { panel = it.positionInRoot() }
        .clip(shape)
        .drawWithContent {
            val picture = backdrop?.image
            val sampled = picture != null && backdrop.size.width > 0 && backdrop.size.height > 0
            if (sampled && picture != null && backdrop != null) {
                val dx = backdrop.origin.x - panel.x; val dy = backdrop.origin.y - panel.y
                layer.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
                    translate(dx, dy) { drawImage(picture, dstSize = backdrop.size) }
                }
                layer.renderEffect = BlurEffect(26f, 26f, TileMode.Clamp)
                drawLayer(layer)
            }
            // The one tint: light frost over the blur (or a denser one where nothing can be sampled). It is never dark; text is dark ink on it (GlassContrastTest).
            drawRect(if (sampled) GlassTint else GlassTintFlat)
            drawContent()
        }
}

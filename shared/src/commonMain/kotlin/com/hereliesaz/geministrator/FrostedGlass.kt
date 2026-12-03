package com.hereliesaz.geministrator

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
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

/** How tall the prompts floating over the bottom of the world are, so the HUD's controls sit above them. */
internal val LocalHudBottomInset = compositionLocalOf { 0.dp }

private val GlassEdge = Color(0x33FFFFFF)

/**
 * Frosted glass: what is behind the panel, blurred, under a faint tint and a hairline edge. Where the world cannot be sampled the panel
 * is a slightly denser tint instead, so its text stays readable. Put it where `background` and `border` would go, before the padding.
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
            // The tint: dark teal over the blur, with a little white at the top like light on the glass; denser (60%) when there is no blur, because the bright, busy water behind unblurred glass swallowed the text on the web (seen in Chromium); the world still shows through.
            drawRect(Color(if (sampled) 0x33061A1C else 0x99061A1C))
            drawRect(Brush.verticalGradient(listOf(Color(0x1AFFFFFF), Color(0x08FFFFFF))))
            drawContent()
        }
        .border(BorderStroke(1.dp, GlassEdge), shape)
}

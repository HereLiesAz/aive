package com.hereliesaz.geministrator

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.dp

/** Which arrows a scrolling window shows: one centred at the top while it can scroll up, one centred at the bottom while it can scroll down. */
internal data class ScrollArrows(val up: Boolean, val down: Boolean) {
    companion object {
        /** [canScrollBackward] is "more above"; [canScrollForward] is "more below". */
        fun of(canScrollBackward: Boolean, canScrollForward: Boolean) = ScrollArrows(up = canScrollBackward, down = canScrollForward)
    }
}

/** The chevron is drawn bare: no backing disc, nothing behind it. */
internal val ARROW_CHEVRON = Color(0xFFFFFFFF)

/** The chevron's centre from its edge. */
internal val ARROW_CENTRE = 8.dp

/** While an arrow shows, the content under it is cleared this far in from the edge, so the chevron never lies over words... */
internal val ARROW_CLEAR = 12.dp

/** ...and comes back to full strength by here. */
internal val ARROW_FADE_END = 24.dp

/**
 * Draws a small arrow centred on the top edge when the content can scroll up and centred on the bottom edge when it can scroll down, over
 * whatever it is applied to: put it before the scroll modifier, so the arrows stay in the window's corners while the content moves.
 * The content fades out under a showing arrow (the window's own layer is masked; nothing is painted behind the chevron).
 * They fade in and out, take no touches, and say nothing to a screen reader (the scroll actions are already announced by the scroll container).
 */
internal fun Modifier.scrollEdgeArrows(state: ScrollableState): Modifier = composed {
    val arrows by remember(state) { derivedStateOf { ScrollArrows.of(state.canScrollBackward, state.canScrollForward) } }
    val up by animateFloatAsState(if (arrows.up) 1f else 0f, tween(180))
    val down by animateFloatAsState(if (arrows.down) 1f else 0f, tween(180))
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val r = 11.dp.toPx(); val centre = ARROW_CENTRE.toPx()
        val clear = ARROW_CLEAR.toPx(); val end = ARROW_FADE_END.toPx()
        /** Masks the band at one edge: the content's alpha is cut by [alpha] up to [ARROW_CLEAR], easing back by [ARROW_FADE_END]. */
        fun fade(edge: Float, inner: Float, alpha: Float) {
            if (alpha <= 0f) return
            val kept = Color.Black.copy(alpha = 1f - alpha)
            drawRect(
                Brush.verticalGradient(0f to kept, clear / end to kept, 1f to Color.Black, startY = edge, endY = inner),
                topLeft = Offset(0f, minOf(edge, inner)), size = Size(size.width, end), blendMode = BlendMode.DstIn,
            )
        }
        fade(0f, end, up)
        fade(size.height, size.height - end, down)
        fun arrow(centre: Offset, towardTop: Boolean, alpha: Float) {
            if (alpha <= 0f) return
            val h = r * .32f; val w = r * .5f; val dir = if (towardTop) -1f else 1f
            val chevron = Path().apply {
                moveTo(centre.x - w, centre.y - dir * h * .5f)
                lineTo(centre.x, centre.y + dir * h * .5f)
                lineTo(centre.x + w, centre.y - dir * h * .5f)
            }
            drawPath(chevron, ARROW_CHEVRON.copy(alpha = alpha), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        arrow(Offset(size.width / 2f, centre), towardTop = true, alpha = up)
        arrow(Offset(size.width / 2f, size.height - centre), towardTop = false, alpha = down)
    }
}

/** A vertical scroll with its edge arrows: [state] when the caller needs it (to follow the end, say), else one of its own. */
internal fun Modifier.scrollWithArrows(state: ScrollState? = null): Modifier = composed {
    val s = state ?: rememberScrollState()
    this.scrollEdgeArrows(s).verticalScroll(s)
}

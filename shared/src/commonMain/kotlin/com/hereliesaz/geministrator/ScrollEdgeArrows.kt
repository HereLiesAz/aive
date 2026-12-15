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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.dp

/** Which arrows a scrolling window shows: one in the top right while it can scroll up, one in the bottom right while it can scroll down. */
internal data class ScrollArrows(val up: Boolean, val down: Boolean) {
    companion object {
        /** [canScrollBackward] is "more above"; [canScrollForward] is "more below". */
        fun of(canScrollBackward: Boolean, canScrollForward: Boolean) = ScrollArrows(up = canScrollBackward, down = canScrollForward)
    }
}

/** The backing disc is dark enough for the white chevron to hold at least 4.5:1 against it over any scene. */
internal val ARROW_DISC = Color(0xCC041416)
internal val ARROW_CHEVRON = Color(0xFFFFFFFF)

/**
 * Draws a small arrow in the top-right corner when the content can scroll up and in the bottom-right when it can scroll down, over
 * whatever it is applied to: put it before the scroll modifier, so the arrows stay in the window's corners while the content moves.
 * They fade in and out, take no touches, and say nothing to a screen reader (the scroll actions are already announced by the scroll container).
 */
internal fun Modifier.scrollEdgeArrows(state: ScrollableState): Modifier = composed {
    val arrows by remember(state) { derivedStateOf { ScrollArrows.of(state.canScrollBackward, state.canScrollForward) } }
    val up by animateFloatAsState(if (arrows.up) 1f else 0f, tween(180))
    val down by animateFloatAsState(if (arrows.down) 1f else 0f, tween(180))
    drawWithContent {
        drawContent()
        val r = 11.dp.toPx(); val inset = 6.dp.toPx()
        fun arrow(centre: Offset, towardTop: Boolean, alpha: Float) {
            if (alpha <= 0f) return
            drawCircle(ARROW_DISC.copy(alpha = ARROW_DISC.alpha * alpha), r, centre)
            val h = r * .32f; val w = r * .5f; val dir = if (towardTop) -1f else 1f
            val chevron = Path().apply {
                moveTo(centre.x - w, centre.y - dir * h * .5f)
                lineTo(centre.x, centre.y + dir * h * .5f)
                lineTo(centre.x + w, centre.y - dir * h * .5f)
            }
            drawPath(chevron, ARROW_CHEVRON.copy(alpha = alpha), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        arrow(Offset(size.width - inset - r, inset + r), towardTop = true, alpha = up)
        arrow(Offset(size.width - inset - r, size.height - inset - r), towardTop = false, alpha = down)
    }
}

/** A vertical scroll with its edge arrows: [state] when the caller needs it (to follow the end, say), else one of its own. */
internal fun Modifier.scrollWithArrows(state: ScrollState? = null): Modifier = composed {
    val s = state ?: rememberScrollState()
    this.scrollEdgeArrows(s).verticalScroll(s)
}

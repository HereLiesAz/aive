package com.hereliesaz.geministrator

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/*
 * Pure rules for four on-screen overlaps and legibility problems. Kept as functions so a test can state them.
 */

/** Where the Memory search starts below the top: on a desktop it stands at the side, on a phone it clears the whole header (title and trail). */
internal fun memorySearchTop(desktop: Boolean): Dp = if (desktop) 92.dp else HUD_TOP_RESERVE

/** The one line shown of a longer message, and whether there is more behind a Details toggle. Cut on a word where it can be. */
internal data class OneLine(val text: String, val hasMore: Boolean)

internal fun oneLineOf(message: String, max: Int = 90): OneLine {
    val clean = message.trim()
    val first = clean.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    val multiline = clean.lines().count { it.isNotBlank() } > 1
    if (first.length <= max) return OneLine(first, multiline)
    val cut = first.take(max).let { head -> head.lastIndexOf(' ').takeIf { it > max / 2 }?.let { head.take(it) } ?: head }
    return OneLine(cut.trimEnd(' ', ',', ';', ':', '.') + "…", true)
}

/** The scrim behind chat text: how opaque the dark panel is at the top and at the bottom (0..255). */
internal const val CHAT_SCRIM_TOP_ALPHA = 0xD9
internal const val CHAT_SCRIM_BOTTOM_ALPHA = 0xE6

private fun channel(v: Double): Double = if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

/** Relative luminance of an sRGB colour given as 0..1 channels. */
internal fun relativeLuminance(r: Double, g: Double, b: Double): Double = 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)

/**
 * WCAG contrast of text of [textLuminance] over a scene of [sceneLuminance] seen through a dark panel of [darkLuminance] at [alpha] (0..1).
 */
internal fun scrimContrast(textLuminance: Double, sceneLuminance: Double, darkLuminance: Double, alpha: Double): Double {
    val behind = alpha * darkLuminance + (1 - alpha) * sceneLuminance
    val hi = maxOf(textLuminance, behind)
    val lo = minOf(textLuminance, behind)
    return (hi + 0.05) / (lo + 0.05)
}

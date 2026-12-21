package com.hereliesaz.geministrator

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/*
 * Pure rules for four on-screen overlaps and legibility problems. Kept as functions so a test can state them.
 */

/**
 * Where the HUD's top band (the wordmark, the breadcrumbs and the mailbox) ends, measured down from under the status bar and the camera cutout: on a phone the
 * wordmark row and the trail row under it ([HUD_TOP_RESERVE]), on a wide window the one row ([DESKTOP_COLUMN_TOP]). The band is a reserved zone: no dock, card,
 * column, timeline or chat draws above this line, and every one of them takes its top from here.
 */
internal fun hudBandBottom(wide: Boolean): Dp = if (wide) DESKTOP_COLUMN_TOP else HUD_TOP_RESERVE

/** [top] lifted to the band's bottom when it would stand in the band. */
internal fun clampBelowHudBand(top: Dp, wide: Boolean): Dp = maxOf(top, hudBandBottom(wide))

/** Where the Memory search starts below the top: on a desktop it stands at the side, on a phone it clears the whole header (title and trail). */
internal fun memorySearchTop(desktop: Boolean): Dp = if (desktop) hudBandBottom(true) + 12.dp else hudBandBottom(false)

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

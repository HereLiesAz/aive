package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Pure rules for four on-screen overlaps and legibility problems. Kept as functions so a test can state them.
 */

/**
 * Where the HUD's top band (the wordmark, the breadcrumbs and the mailbox) ends, measured down from under the status bar and the camera cutout: on a phone the
 * wordmark row and the trail row under it ([HUD_TOP_RESERVE]), on a wide window the one row ([DESKTOP_COLUMN_TOP]). The band is a reserved zone: no dock, card,
 * column, timeline or chat draws above this line, and every one of them takes its top from here.
 */
internal fun hudBandBottom(wide: Boolean): Dp = if (wide) DESKTOP_COLUMN_TOP else HUD_TOP_RESERVE

/**
 * The one way anything stands below the band: the status bar and camera cutout, then the band itself. The dock, the mailbox card, the Memory search and the
 * tour card use it as a modifier; the chat, which is padded by the bottom inset only, takes the same sum as a number ([hudBandTop]).
 */
@Composable
internal fun Modifier.belowHudBand(wide: Boolean = false): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(top = hudBandBottom(wide))

/**
 * The HUD, the timeline and the tour stand above the prompts: the sides and the top keep clear of the system bars and the cutout, and the bottom is
 * [LocalHudBottomInset], the prompts' top edge from the screen's bottom, which already holds the bars, the rail and the keyboard. The bottom's safe inset is
 * not added again, so nothing is counted twice.
 */
@Composable
internal fun Modifier.abovePrompts(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).padding(bottom = LocalHudBottomInset.current)

/** The band's bottom measured from the screen's top on a phone: [belowHudBand] as a number. */
@Composable
internal fun hudBandTop(): Dp = with(LocalDensity.current) { WindowInsets.safeDrawing.getTop(this).toDp() } + hudBandBottom(false)

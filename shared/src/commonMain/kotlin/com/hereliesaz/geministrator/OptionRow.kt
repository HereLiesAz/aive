package com.hereliesaz.geministrator

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Where an option stands, drawn as its mark: an empty ring, a half disc, a full disc, a ring with a dot, or a cross. */
internal enum class OptionState { Off, Working, On, Paused, Failed }

/**
 * One option that is its own button (no buttons under it): a mark and a line saying where it stands, and the whole row tapped to do the next
 * thing. [onTap] null draws a row there is nothing to do with.
 */
@Composable
internal fun OptionRow(title: String, status: String, state: OptionState, tag: String, onTap: (() -> Unit)?, say: String? = null) {
    val bright = state == OptionState.On || state == OptionState.Failed || state == OptionState.Working
    Row(
        Modifier.fillMaxWidth().testTag(tag).then(if (onTap != null) Modifier.tappable(onTap, label = "$title, $status") else Modifier),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(Modifier.padding(top = 6.dp).size(14.dp)) {
            val line = Stroke(width = 1.5.dp.toPx())
            val ink = if (bright) HudInk else HudDim
            when (state) {
                OptionState.Off -> drawCircle(ink, style = line)
                OptionState.Working -> {
                    drawCircle(ink, style = line)
                    drawArc(ink, startAngle = 90f, sweepAngle = 180f, useCenter = true, topLeft = Offset.Zero, size = Size(size.width, size.height))
                }
                OptionState.On -> drawCircle(ink)
                OptionState.Paused -> {
                    drawCircle(ink, style = line)
                    drawCircle(ink, radius = size.minDimension / 6f)
                }
                OptionState.Failed -> {
                    drawLine(ink, Offset.Zero, Offset(size.width, size.height), strokeWidth = 2.dp.toPx())
                    drawLine(ink, Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = 2.dp.toPx())
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = if (bright) HudInk else HudDim))
            Text(status, style = hudCaps(10, if (bright) HudInk else HudDim))
            if (say != null) Text(say, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
        }
    }
}

/** What a local agent's row shows; [installing] is an install this screen started, which a host may not yet report as busy. */
internal enum class CliRowState(val mark: OptionState) {
    NotInstalled(OptionState.Off), CannotInstall(OptionState.Off), Installing(OptionState.Working), InstallFailed(OptionState.Failed),
    On(OptionState.On), Off(OptionState.Paused), TestFailed(OptionState.Failed), NotSignedIn(OptionState.Paused),
}

internal fun cliRowState(status: com.hereliesaz.geministrator.providers.cli.CliAgentStatus, installing: Boolean): CliRowState = when {
    status.path == null && (installing || status.busy) -> CliRowState.Installing
    status.path == null && !status.canInstall -> CliRowState.CannotInstall
    status.path == null && status.lastTest?.ok == false -> CliRowState.InstallFailed
    status.path == null -> CliRowState.NotInstalled
    !status.enabled -> CliRowState.Off
    status.signIn != null && !status.signedIn -> CliRowState.NotSignedIn
    status.lastTest?.ok == false -> CliRowState.TestFailed
    else -> CliRowState.On
}

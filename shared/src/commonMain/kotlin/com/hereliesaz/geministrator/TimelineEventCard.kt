package com.hereliesaz.geministrator

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.timeline_fork_from
import com.hereliesaz.geministrator.resources.timeline_fork_summary
import com.hereliesaz.geministrator.resources.timeline_viewing
import org.jetbrains.compose.resources.stringResource

/**
 * What is known about one event of the timeline (docs/Keepers-Room.md, "The timeline"): what happened, at which tick, and why where the
 * journal says. Forking is a row here ([onFork]), absent when the event is where the run stands now.
 */
@Composable
internal fun TimelineEventCard(event: TimelineEvent, last: Long, onFork: (() -> Unit)?, onClose: () -> Unit) {
    DialogFrame(momentText(event.moment, event.tick), onClose = onClose) {
        val style = TextStyle(fontFamily = hudSerif(), fontSize = 15.sp, color = HudDim)
        Text(stringResource(Res.string.timeline_viewing, event.tick.toInt(), last.toInt()), style = style)
        val mark = event.moment?.second
        if (mark != null && mark.label.isNotBlank()) Text(mark.label, style = style.copy(color = HudInk))
        if (onFork != null) {
            NavRow(stringResource(Res.string.timeline_fork_from), stringResource(Res.string.timeline_fork_summary), onFork, tag = "timeline-fork-here")
        }
    }
}

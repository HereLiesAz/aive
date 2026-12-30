package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.peerthreads_acknowledged
import com.hereliesaz.geministrator.resources.peerthreads_also
import com.hereliesaz.geministrator.resources.peerthreads_also_other_run
import com.hereliesaz.geministrator.resources.peerthreads_intent_hypothesis
import com.hereliesaz.geministrator.resources.peerthreads_intent_inquiry
import com.hereliesaz.geministrator.resources.peerthreads_intent_objection
import com.hereliesaz.geministrator.resources.peerthreads_intent_observation
import com.hereliesaz.geministrator.resources.peerthreads_intent_proposal
import com.hereliesaz.geministrator.resources.peerthreads_intent_request
import com.hereliesaz.geministrator.resources.peerthreads_intent_resolution
import com.hereliesaz.geministrator.resources.peerthreads_intent_verdict
import com.hereliesaz.geministrator.resources.peerthreads_lead
import com.hereliesaz.geministrator.resources.peerthreads_none
import com.hereliesaz.geministrator.resources.peerthreads_recruited
import com.hereliesaz.geministrator.resources.peerthreads_refresh
import com.hereliesaz.geministrator.resources.peerthreads_rejected
import com.hereliesaz.geministrator.resources.peerthreads_row
import com.hereliesaz.geministrator.resources.peerthreads_summary
import com.hereliesaz.geministrator.resources.peerthreads_waiting
import com.hereliesaz.geministrator.resources.peerthreads_title
import com.hereliesaz.geministrator.resources.peerthreads_uncertain
import com.hereliesaz.geministrator.workflow.CognitiveEvent
import com.hereliesaz.geministrator.workflow.CognitiveOutcome
import com.hereliesaz.geministrator.workflow.PeerIntent
import com.hereliesaz.geministrator.workflow.cognitiveQueueSummary
import com.hereliesaz.geministrator.workflow.cognitiveThreads
import com.hereliesaz.geministrator.workflow.furtherCauses
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory: what the agents said to one another, as threads (docs/roadmap.md, "Real cognitive activity visualization").
 * Only observed events are drawn: a note was sent, refused, left uncertain, or answered by its receiver. Nothing about thought is inferred.
 */

/** Where the panel reads from; null where no workflow runtime is at hand. */
internal class PeerThreadActions(val events: suspend () -> List<CognitiveEvent>)

private fun intentLabel(intent: PeerIntent): StringResource = when (intent) {
    PeerIntent.Inquiry -> Res.string.peerthreads_intent_inquiry
    PeerIntent.Observation -> Res.string.peerthreads_intent_observation
    PeerIntent.Hypothesis -> Res.string.peerthreads_intent_hypothesis
    PeerIntent.Objection -> Res.string.peerthreads_intent_objection
    PeerIntent.Proposal -> Res.string.peerthreads_intent_proposal
    PeerIntent.Request -> Res.string.peerthreads_intent_request
    PeerIntent.Verdict -> Res.string.peerthreads_intent_verdict
    PeerIntent.Resolution -> Res.string.peerthreads_intent_resolution
}

@Composable
internal fun PeerThreadsPanel(peers: PeerThreadActions) {
    var events by remember { mutableStateOf<List<CognitiveEvent>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) { events = runCatchingCancellable { peers.events() }.getOrDefault(emptyList()) }
    val threads = events?.let { cognitiveThreads(it) }.orEmpty()
    // A cited note may be in a thread too old to be listed.
    val every = remember(events) { events?.let { cognitiveThreads(it, limit = Int.MAX_VALUE) }.orEmpty() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.peerthreads_lead), style = deviceDim)
        if (events != null && threads.isEmpty()) Text(stringResource(Res.string.peerthreads_none), style = deviceDim)
        events?.takeIf { threads.isNotEmpty() }?.let { cognitiveQueueSummary(it) }?.let { q ->
            Text(stringResource(Res.string.peerthreads_summary, q.answered, q.refused, q.uncertain), style = deviceDim)
            q.waiting.forEach { (role, n) -> SectionItem { Text(stringResource(Res.string.peerthreads_waiting, role, n), style = deviceDim) } }
        }
        threads.forEach { thread ->
            SectionItem {
                thread.forEach { row ->
                    val intent = stringResource(intentLabel(row.intent))
                    val outcome = when (row.outcome) {
                        CognitiveOutcome.Sent -> if (row.acknowledgedAt != null) stringResource(Res.string.peerthreads_acknowledged) else ""
                        CognitiveOutcome.Rejected -> stringResource(Res.string.peerthreads_rejected)
                        CognitiveOutcome.Uncertain -> stringResource(Res.string.peerthreads_uncertain)
                    }
                    val chosen = if (row.recruited) stringResource(Res.string.peerthreads_recruited) else ""
                    Text(
                        "${stringResource(Res.string.peerthreads_row, row.fromRole, row.toRole, intent, outcome).trim()} $chosen".trim(),
                        style = deviceDim,
                        modifier = Modifier.padding(start = (row.depth.coerceAtMost(4) * 12).dp),
                    )
                    if (row.text.isNotBlank()) Text(
                        row.text, style = deviceDim, maxLines = 3,
                        modifier = Modifier.padding(start = (row.depth.coerceAtMost(4) * 12 + 12).dp),
                    )
                    furtherCauses(row, every).forEach { cause ->
                        Text(
                            stringResource(if (cause.otherRun) Res.string.peerthreads_also_other_run else Res.string.peerthreads_also, cause.note.fromRole, cause.note.text),
                            style = deviceDim, maxLines = 2,
                            modifier = Modifier.padding(start = (row.depth.coerceAtMost(4) * 12 + 12).dp),
                        )
                    }
                }
            }
        }
        HudAction(stringResource(Res.string.peerthreads_refresh), { reload++ }, tag = "peer-threads-refresh")
    }
}

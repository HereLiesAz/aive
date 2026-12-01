package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourTarget
import com.hereliesaz.geministrator.resources.hive_feed_launch
import com.hereliesaz.geministrator.resources.hive_feed_placeholder
import com.hereliesaz.geministrator.resources.hive_feed_title
import com.hereliesaz.geministrator.resources.hive_pause_run
import com.hereliesaz.geministrator.resources.hive_resume_run
import com.hereliesaz.geministrator.resources.hive_stop_run
import com.hereliesaz.geministrator.resources.queen_suggest_accept
import com.hereliesaz.geministrator.resources.queen_suggest_dismiss
import com.hereliesaz.geministrator.resources.queen_takeover_approve
import com.hereliesaz.geministrator.resources.queen_takeover_decline
import org.jetbrains.compose.resources.stringResource

private val OnPanel = Color(0xFFE9F1EF)
private val MutedOnPanel = Color(0xFF9DB3AF)

/**
 * What the keeper is asked, drawn over the world, near the bottom: a notice, the plan to approve, what the queen says that waits on
 * them (the Antagonist's takeover, her suggestions), the swarm's rest and stop, and the feed. Each is the run's own call; nothing
 * here decides for the keeper.
 */
@Composable
internal fun WorldPrompts(
    liveWorkflow: LiveWorkflowPresentation?,
    plan: WorldPlanPrompt?,
    notice: String?,
    onDismissNotice: () -> Unit,
    onLaunch: (objective: String, continues: List<WorkflowRunId>) -> Unit,
    onQueenSuggestion: (String, Boolean) -> Unit,
    onQueenTakeover: (String, Boolean) -> Unit,
    onLiftSpendStop: () -> Unit,
    onPauseRun: (Boolean) -> Unit,
    onStopRun: (WorkflowRunId) -> Unit,
    /** Connecting, re-keying and switching Sources from within the world; null where the platform gives no way to. */
    sources: SourcesActions? = null,
    sourcesOpen: Boolean = false,
    onSourcesOpen: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp).tourTarget(TourTargetId.PROMPTS), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        notice?.let { text ->
            Card {
                Text(text, color = OnPanel)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AzphaltPill("OK", "world-notice-dismiss", onClick = onDismissNotice)
                    // A failure of the Sources is the keeper's to mend, and this is where: never a notice with no way out.
                    if (sources != null && sources.problem && !sourcesOpen) {
                        AzphaltPill("Fix Sources", "world-notice-fix-sources", onClick = { onSourcesOpen(true) })
                    }
                }
            }
        }
        if (sources != null && sourcesOpen) {
            Card { SourcesPanel(sources, onClose = { onSourcesOpen(false) }) }
        }
        if (plan != null) {
            Card(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                PlanDecisionContent(plan.decision, onStart = { plan.answer(true) }, onDecline = { plan.answer(false) }, onResize = { plan.answer(false) })
            }
        }
        val run = liveWorkflow?.run
        // What the queen says that waits on the keeper: nothing changes until one of these is tapped.
        liveWorkflow?.queen?.filter { it.takeover != null || it.suggestion != null }?.forEach { note ->
            Card {
                Text(queenTitle(note), color = MutedOnPanel)
                Text(queenSentence(note), color = OnPanel)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    note.takeover?.let { takeover ->
                        AzphaltPill(stringResource(Res.string.queen_takeover_approve), "queen-takeover-approve-${note.id}", onClick = { onQueenTakeover(takeover.runId, true) })
                        AzphaltPill(stringResource(Res.string.queen_takeover_decline), "queen-takeover-decline-${note.id}", onClick = { onQueenTakeover(takeover.runId, false) })
                    }
                    note.suggestion?.let { suggestion ->
                        AzphaltPill(stringResource(Res.string.queen_suggest_accept), "queen-suggest-accept-${note.id}", onClick = { onQueenSuggestion(suggestion.proposalId, true) })
                        AzphaltPill(stringResource(Res.string.queen_suggest_dismiss), "queen-suggest-dismiss-${note.id}", onClick = { onQueenSuggestion(suggestion.proposalId, false) })
                    }
                }
            }
        }
        if (run != null && run.status !in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val rested = run.keeperPause != null
                AzphaltPill(
                    stringResource(if (rested) Res.string.hive_resume_run else Res.string.hive_pause_run), "world-rest",
                    onClick = { onPauseRun(!rested) }, modifier = Modifier.tourTarget(TourTargetId.HIVE_PAUSE),
                )
                AzphaltPill(stringResource(Res.string.hive_stop_run), "world-stop", onClick = { onStopRun(run.id) }, modifier = Modifier.tourTarget(TourTargetId.HIVE_STOP))
                if (run.status == WorkflowRunStatus.AwaitingHuman) AzphaltPill("Lift the spend stop", "world-lift-spend-stop", onClick = onLiftSpendStop)
            }
        } else if (plan == null) {
            // Nothing is running: feed the hive. A finished swarm's feed continues it.
            var objective by remember(run?.id) { mutableStateOf("") }
            val field = stringResource(Res.string.hive_feed_title)
            val placeholder = stringResource(Res.string.hive_feed_placeholder)
            val submit = {
                val clean = objective.trim()
                if (clean.isNotEmpty()) {
                    onLaunch(clean, listOfNotNull(run?.id))
                    objective = ""
                }
            }
            Card {
                BasicTextField(
                    value = objective, onValueChange = { objective = it },
                    textStyle = TextStyle(color = OnPanel), cursorBrush = SolidColor(OnPanel),
                    modifier = Modifier.fillMaxWidth().tourTarget(TourTargetId.GOAL_FIELD).semantics { contentDescription = field },
                    decorationBox = { inner -> if (objective.isEmpty()) Text(placeholder, color = MutedOnPanel); inner() },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AzphaltPill(stringResource(Res.string.hive_feed_launch), "world-feed-launch", onClick = submit, modifier = Modifier.tourTarget(TourTargetId.FEED_IT_BUTTON))
                    if (sources != null) AzphaltPill("Sources", "world-sources", selected = sourcesOpen, onClick = { onSourcesOpen(!sourcesOpen) })
                }
            }
        }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().frosted(RoundedCornerShape(18.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
    }
}

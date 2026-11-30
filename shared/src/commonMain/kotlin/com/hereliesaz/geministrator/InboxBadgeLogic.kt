package com.hereliesaz.geministrator

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.agentui.AgentUi
import com.hereliesaz.geministrator.agentui.awaitsKeeperAnswer
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.inbox_badge_none
import com.hereliesaz.geministrator.resources.inbox_badge_unread
import com.hereliesaz.geministrator.resources.inbox_badge_unread_many
import com.hereliesaz.geministrator.resources.keeper_room
import com.hereliesaz.geministrator.workflow.isHeldForRoleBudget
import com.russhwolf.settings.Settings
import org.jetbrains.compose.resources.stringResource

/** Counts above this show as "99+" in the badge. */
internal const val INBOX_BADGE_CAP = 99

private const val INBOX_READ_STORAGE_KEY = "aive.inbox.read.v1"
private const val INBOX_READ_CAPACITY = 200
private const val INBOX_READ_SEPARATOR = '\n'

/**
 * Stable identities of the things the Inbox lists for [run]: the run's Hall Monitor pause when it
 * has one (the Inbox shows only that report while the run is paused), else its spend cap stop,
 * otherwise each task waiting on a human: a plan approval, a failure escalation, or a role whose
 * token budget is spent.
 *
 * A key names the item, not just the task: the attempt and the kind are part of it, so a task that
 * escalates again after a retry is a new, unread item.
 */
internal fun inboxItemKeys(run: WorkflowRun): List<String> {
    val pause = run.globalPause
    if (pause != null) {
        return listOf(pauseInboxKey(run, pause))
    }
    val spendStop = run.spendPause
    if (spendStop != null) {
        return listOf(spendStopInboxKey(run, spendStop))
    }
    return run.taskRuns.values
        .filter(::creatureNeedsYou)
        .sortedBy { it.taskDefinitionId.value }
        .map { inboxKey(run, it) }
}

/** The Messages key of the run's Nanny freeze. One definition, shared by the badge and the Messages rows. */
internal fun pauseInboxKey(run: WorkflowRun, pause: com.hereliesaz.geministrator.domain.WorkflowGlobalPause): String =
    inboxKey("pause", run.id.value, pause.reportArtifactId.value)

/** The Messages key of the run's spend cap stop. One definition, shared by the badge and the Messages rows. */
internal fun spendStopInboxKey(run: WorkflowRun, stop: com.hereliesaz.geministrator.domain.WorkflowSpendPause): String =
    inboxKey("spend-stop", run.id.value, stop.pausedAtEpochMillis.toString())

/** The Inbox items one creature, [taskId], stands for: its wait on the keeper, if it is waiting. */
internal fun inboxItemKeys(run: WorkflowRun, taskId: String): List<String> =
    run.taskRuns.values
        .filter { it.taskDefinitionId.value == taskId && creatureNeedsYou(it) }
        .map { inboxKey(run, it) }

// One definition of waiting on the keeper, shared with the creature panel ([creatureNeedsYou]).
private fun inboxKey(run: WorkflowRun, taskRun: com.hereliesaz.geministrator.domain.TaskRun): String {
    val question = taskRun.keeperQuestion
    if (taskRun.awaitsKeeperAnswer() && question != null) {
        // Each new question is a new item, so a second question is unread even after the first was seen.
        return inboxKey(
            "question",
            run.id.value,
            taskRun.taskDefinitionId.value,
            taskRun.attempt.toString(),
            AgentUi.questionKey(question),
        )
    }
    val kind = when {
        taskRun.status == TaskRunStatus.AwaitingApproval -> "approval"
        taskRun.status == TaskRunStatus.Escalated -> "escalation"
        taskRun.isHeldForRoleBudget() -> "budget"
        else -> "nested-approval"
    }
    return inboxKey(kind, run.id.value, taskRun.taskDefinitionId.value, taskRun.attempt.toString())
}

/** The Inbox items for whatever the application is showing; none unless a run is live. */
internal fun inboxItemKeys(state: ApplicationRuntimeState): List<String> =
    (state as? ApplicationRuntimeState.Live)?.presentation
        ?.let { inboxItemKeys(it.run) + queenSuggestionKeys(it) + listOfNotNull(com.hereliesaz.geministrator.tour.CheckInMessages.of(com.hereliesaz.geministrator.tour.TourController.state)?.key) }
        .orEmpty()

/**
 * The Messages keys of the queen's open suggestions: each one waits on the keeper's decision, so it counts toward the
 * badge like a wait does (at most one at Quiet, two at Helpful). None while the swarm is frozen or stopped: those
 * pages speak alone ([inboxItemKeys]).
 */
internal fun queenSuggestionKeys(presentation: LiveWorkflowPresentation): List<String> {
    val run = presentation.run
    if (run.globalPause != null || run.spendPause != null) return emptyList()
    return presentation.queen.filter { it.suggestion != null || it.takeover != null }.map { "queen|" + it.id }
}

private fun inboxKey(vararg parts: String): String =
    parts.joinToString("|") { it.replace(INBOX_READ_SEPARATOR, ' ') }

/** How many of [keys] have not been seen yet. Duplicates count once. */
internal fun unreadInboxCount(keys: Collection<String>, read: Set<String>): Int =
    keys.distinct().count { it !in read }

/** The badge text: no number for zero (the badge stays quiet), "99+" above the cap. */
internal fun inboxBadgeLabel(unread: Int): String? = when {
    unread <= 0 -> null
    unread > INBOX_BADGE_CAP -> "$INBOX_BADGE_CAP+"
    else -> unread.toString()
}

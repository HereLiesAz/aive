package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.orchestration.PendingPlanLaunch
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.tray_finishing
import com.hereliesaz.geministrator.resources.tray_open
import com.hereliesaz.geministrator.resources.tray_plan_text
import com.hereliesaz.geministrator.resources.tray_plan_title
import com.hereliesaz.geministrator.resources.tray_quit
import com.hereliesaz.geministrator.resources.tray_quit_now
import com.hereliesaz.geministrator.resources.tray_still_on
import com.hereliesaz.geministrator.resources.tray_swarm_text
import com.hereliesaz.geministrator.resources.tray_swarm_title
import com.hereliesaz.geministrator.resources.tray_tool_text
import com.hereliesaz.geministrator.resources.tray_tool_title
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** Whether closing the desktop app's window leaves the app in the system tray (docs/Remote-API.md, "On the desktop"); otherwise closing it quits. */
fun closingKeepsApp(
    traySupported: Boolean,
    remoteAccessOn: Boolean,
    agentServerOn: Boolean,
    /** The unfinished runs of the app's runtime; null before it is up, when nothing could start or go on. */
    unfinishedRuns: List<WorkflowRun>?,
): Boolean = traySupported && unfinishedRuns != null && (remoteAccessOn || agentServerOn || unfinishedRuns.any(::isAtWork))

/** Whether an unfinished [run] goes on by itself: a step is being worked on, or nothing holds the run for the person. */
internal fun isAtWork(run: WorkflowRun): Boolean =
    run.taskRuns.values.any { it.status in AT_WORK } ||
        (run.status != WorkflowRunStatus.AwaitingHuman && run.keeperPause == null && run.spendPause == null && run.globalPause == null)

private val AT_WORK = setOf(TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying, TaskRunStatus.Retrying)

/** The words of the tray icon. */
class TrayWords(val open: String, val quit: String, val quitNow: String, val stillOn: String, val finishing: String)

@Composable
fun trayWords(): TrayWords = TrayWords(
    open = stringResource(Res.string.tray_open),
    quit = stringResource(Res.string.tray_quit),
    quitNow = stringResource(Res.string.tray_quit_now),
    stillOn = stringResource(Res.string.tray_still_on),
    finishing = stringResource(Res.string.tray_finishing),
)

/** One thing that waits for the person: [keys] name what it asks, so a later question of the same swarm is a new one. */
data class ClosedWindowWait(val kind: Kind, val keys: Set<String>, val objective: String = "") {
    enum class Kind { Tool, Plan, Swarm }

    suspend fun title(): String = getString(
        when (kind) {
            Kind.Tool -> Res.string.tray_tool_title
            Kind.Plan -> Res.string.tray_plan_title
            Kind.Swarm -> Res.string.tray_swarm_title
        },
    )

    suspend fun text(): String {
        val goal = objective.trim().lineSequence().first().take(MAX_GOAL_CHARS)
        return when (kind) {
            Kind.Tool -> getString(Res.string.tray_tool_text)
            Kind.Plan -> getString(Res.string.tray_plan_text, goal)
            Kind.Swarm -> getString(Res.string.tray_swarm_text, goal)
        }
    }

    private companion object {
        const val MAX_GOAL_CHARS = 120
    }
}

/** What waits for the person now, the most pressing first: [toolQuestions] (they are refused after ten minutes), the reviewed [plan], then the gates of [runs]. */
fun closedWindowWaits(toolQuestions: List<Any>, plan: PendingPlanLaunch?, runs: List<WorkflowRun>): List<ClosedWindowWait> = buildList {
    toolQuestions.forEach { add(ClosedWindowWait(ClosedWindowWait.Kind.Tool, setOf("tool|${System.identityHashCode(it)}"))) }
    plan?.let { add(ClosedWindowWait(ClosedWindowWait.Kind.Plan, setOf("plan|${it.createdAtEpochMillis}|${it.fingerprint}"), it.objective)) }
    runs.forEach { run ->
        val keys = inboxItemKeys(run).toSet()
        if (keys.isNotEmpty()) add(ClosedWindowWait(ClosedWindowWait.Kind.Swarm, keys, run.objective))
    }
}

/** Which waits a tray notification still has to say. What waited when the window closed was on the screen, so it is not said. */
class ClosedWindowNews(atClose: List<ClosedWindowWait>) {
    private var told: Set<String> = atClose.flatMapTo(hashSetOf()) { it.keys }

    /** The first of [now] with something not said yet, or null. One at a time: the system shows one notification, and a second would replace it. */
    fun next(now: List<ClosedWindowWait>): ClosedWindowWait? {
        val fresh = now.firstOrNull { wait -> wait.keys.any { it !in told } }
        val waiting = now.flatMapTo(hashSetOf()) { it.keys }
        told = told.filterTo(hashSetOf()) { it in waiting } + fresh?.keys.orEmpty()
        return fresh
    }
}

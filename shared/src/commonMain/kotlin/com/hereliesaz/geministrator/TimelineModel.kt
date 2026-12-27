package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.ArtifactCreated
import com.hereliesaz.geministrator.events.HumanDecisionRequired
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.events.UiEventRecorded
import com.hereliesaz.geministrator.events.WorkflowCompleted
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowFailed
import com.hereliesaz.geministrator.workflow.ReplayRunState
import com.hereliesaz.geministrator.workflow.ReplayTaskState
import com.hereliesaz.geministrator.workflow.RunReplay

/*
 * The run's timeline (docs/Keepers-Room.md, "The timeline"): a quiet rail down the side of the world on which the keeper scrubs a
 * run to any tick of its journal, sees that tick in the world, and forks from it. This file is the part that is pure (tested in
 * TimelineModelTest): the marks the journal gives, the lanes the chat tree's open nodes make, where the rail may stand, and what
 * the world is shown while scrubbed. A tick is a count of run events (docs/RUST-ENGINE-RUNLOOP.md, default 56); time runs from
 * the top (the oldest) to the bottom.
 */

/** What a mark on the rail says, one glyph each. */
internal enum class TimelineMarkKind { Start, Finish, Fail, Ask, File }

/** One thing the journal recorded at [tick] for the step [taskId] (empty for the run itself). [label] is short; a file's is its name. */
internal data class TimelineMark(val tick: Long, val kind: TimelineMarkKind, val label: String, val taskId: String, val artifactId: String = "")

/** A node of the rail, mirroring a [ChatNode]: its span in ticks ([start] is -1 until it has anything in the journal) and its own marks. */
internal data class TimelineNode(
    val id: String,
    val title: String,
    val status: ChatStatus,
    val start: Long,
    val end: Long,
    val marks: List<TimelineMark>,
    val children: List<TimelineNode>,
)

internal data class Timeline(val last: Long, val root: TimelineNode)

/**
 * The timeline over the chat's own tree ([buildChatTree]: the queen, the steps under the step each builds on), so the two never disagree
 * about who is under whom. [events] is the run's journal; UI records are not run events and do not count as ticks. Every artifact an
 * agent made is a [TimelineMarkKind.File] mark on its step at the tick it was recorded.
 */
internal fun buildTimeline(tree: ChatNode, events: List<WorkflowEvent>): Timeline {
    val runEvents = events.filter { it !is UiEventRecorded }
    val last = runEvents.size.toLong()
    val marks = HashMap<String, MutableList<TimelineMark>>()
    val first = HashMap<String, Long>()
    val lastSeen = HashMap<String, Long>()
    fun note(task: String, tick: Long, mark: TimelineMark?) {
        if (task !in first) first[task] = tick
        lastSeen[task] = tick
        if (mark != null) marks.getOrPut(task) { mutableListOf() } += mark
    }
    runEvents.forEachIndexed { i, e ->
        val tick = i + 1L
        when (e) {
            is TaskStarted -> e.taskDefinitionId.value.let { note(it, tick, TimelineMark(tick, TimelineMarkKind.Start, "", it)) }
            is TaskCompleted -> e.taskDefinitionId.value.let { note(it, tick, TimelineMark(tick, TimelineMarkKind.Finish, "", it)) }
            is TaskFailed -> e.taskDefinitionId.value.let { note(it, tick, TimelineMark(tick, TimelineMarkKind.Fail, e.reason, it)) }
            is TaskEscalated -> e.taskDefinitionId.value.let { note(it, tick, TimelineMark(tick, TimelineMarkKind.Ask, e.reason, it)) }
            is HumanDecisionRequired -> {
                val task = e.taskDefinitionId?.value ?: CHAT_QUEEN_ID
                note(task, tick, TimelineMark(tick, TimelineMarkKind.Ask, e.reason, task))
            }
            is ArtifactCreated -> e.taskDefinitionId.value.let {
                note(it, tick, TimelineMark(tick, TimelineMarkKind.File, e.artifact.label, it, e.artifact.id.value))
            }
            is WorkflowCompleted -> note(CHAT_QUEEN_ID, tick, TimelineMark(tick, TimelineMarkKind.Finish, "", CHAT_QUEEN_ID))
            is WorkflowFailed -> note(CHAT_QUEEN_ID, tick, TimelineMark(tick, TimelineMarkKind.Fail, e.reason, CHAT_QUEEN_ID))
            else -> e.taskOf()?.let { note(it, tick, null) }
        }
    }
    fun node(n: ChatNode): TimelineNode {
        val live = n.status == ChatStatus.Working || n.status == ChatStatus.Waiting
        val start = if (n.isQueen) 0L else first[n.id] ?: -1L
        val end = when {
            n.isQueen -> last
            start < 0 -> -1L
            live -> last
            else -> lastSeen[n.id] ?: start
        }
        return TimelineNode(n.id, n.title, n.status, start, end, marks[n.id].orEmpty().sortedBy { it.tick }, n.children.map(::node))
    }
    return Timeline(last, node(tree))
}

private fun WorkflowEvent.taskOf(): String? = when (this) {
    is com.hereliesaz.geministrator.events.TaskBecameReady -> taskDefinitionId.value
    is com.hereliesaz.geministrator.events.AgentAssigned -> taskDefinitionId.value
    is com.hereliesaz.geministrator.events.ExecutorAssigned -> taskDefinitionId.value
    is com.hereliesaz.geministrator.events.ProviderUsageRecorded -> taskDefinitionId.value
    is com.hereliesaz.geministrator.events.RetryScheduled -> taskDefinitionId.value
    is com.hereliesaz.geministrator.events.TaskCancelled -> taskDefinitionId.value
    else -> null
}

/** What one drawn lane holds: a node, whether it stands open, and every mark it shows (its own, and those of the nodes folded under it). */
internal data class TimelineLane(val node: TimelineNode, val depth: Int, val open: Boolean, val start: Long, val end: Long, val marks: List<TimelineMark>, val parentId: String?)

/**
 * The lanes to draw, top to bottom in the tree's order: a node's children are lanes only while the node is open ([isOpen], the chat tree's own
 * open state), and a folded node carries the marks and the span of everything under it, so nothing a creature made is ever off the rail.
 */
internal fun timelineLanes(timeline: Timeline, isOpen: (String) -> Boolean): List<TimelineLane> {
    val out = ArrayList<TimelineLane>()
    fun all(n: TimelineNode): List<TimelineNode> = listOf(n) + n.children.flatMap(::all)
    fun walk(n: TimelineNode, depth: Int, parent: String?) {
        val open = isOpen(n.id) && n.children.isNotEmpty()
        val covered = if (open) listOf(n) else all(n)
        val starts = covered.map { it.start }.filter { it >= 0 }
        val ends = covered.map { it.end }.filter { it >= 0 }
        out += TimelineLane(
            n, depth, open,
            start = starts.minOrNull() ?: -1L, end = ends.maxOrNull() ?: -1L,
            marks = covered.flatMap { it.marks }.sortedBy { it.tick }, parentId = parent,
        )
        if (open) n.children.forEach { walk(it, depth + 1, n.id) }
    }
    walk(timeline.root, 0, null)
    return out
}

/** The tick a touch at [y] (from the rail's top, of [height]) means, from 0 to [last]. */
internal fun tickAtY(y: Float, height: Float, last: Long): Long =
    if (height <= 0f || last <= 0L) 0L else (y / height * last).toLong().coerceIn(0L, last)

/** Where [tick] stands from the rail's top, of [height]. */
internal fun yAtTick(tick: Long, height: Float, last: Long): Float = if (last <= 0L) 0f else tick.coerceIn(0L, last).toFloat() / last * height

/** The mark nearest [tick] among [marks] within [slop] ticks, or null. */
internal fun nearestMark(marks: List<TimelineMark>, tick: Long, slop: Long): TimelineMark? =
    marks.filter { kotlin.math.abs(it.tick - tick) <= slop }.minByOrNull { kotlin.math.abs(it.tick - tick) }

// ---- What the rail says -----------------------------------------------------------------------------------------------------

/** Every step the journal has begun, folded in the chat or not, in the order they started: each is named on the rail. */
internal fun timelineSteps(timeline: Timeline): List<TimelineNode> {
    fun all(n: TimelineNode): List<TimelineNode> = listOf(n) + n.children.flatMap(::all)
    return all(timeline.root).filter { it.start >= 0 }.sortedBy { it.start }
}

/**
 * Where names wanted at [wanted] (rising) stand so that each has [gap] of its own inside [height]: pushed down past the one above,
 * then back up from the foot. With more names than room the first keep their places and the rest are left out (the list is shorter).
 */
internal fun stackedLabels(wanted: List<Float>, gap: Float, height: Float): List<Float> {
    if (gap <= 0f || height < gap) return emptyList()
    val count = minOf(wanted.size, (height / gap).toInt())
    val out = FloatArray(count)
    for (i in 0 until count) out[i] = maxOf(wanted[i].coerceAtLeast(0f), if (i == 0) 0f else out[i - 1] + gap)
    for (i in count - 1 downTo 0) out[i] = minOf(out[i], if (i == count - 1) height - gap else out[i + 1] - gap)
    return out.toList()
}

/** The last thing that happened at or before [tick], with the step it happened to. */
internal fun timelineMoment(timeline: Timeline, tick: Long): Pair<TimelineNode, TimelineMark>? {
    fun all(n: TimelineNode): List<TimelineNode> = listOf(n) + n.children.flatMap(::all)
    return all(timeline.root).flatMap { node -> node.marks.map { node to it } }.filter { it.second.tick <= tick }.maxByOrNull { it.second.tick }
}

// ---- Where the rail stands ---------------------------------------------------------------------------------------------------

/** The two layouts the world has: a desktop window's three columns, and the immersive phone and tablet one with the chat as a sheet from the bottom. */
internal enum class TimelineLayout { Desktop, Immersive }

/** The rail's thin width when folded, and the room one level of nesting adds. */
internal val TIMELINE_RAIL_WIDTH = 20.dp
internal val TIMELINE_LANE_STEP = 8.dp

/** How far in from the rail's left edge the queen's lane stands. */
internal val TIMELINE_ROOT_INSET = 14.dp

/** Where a lane [depth] levels down stands, from the rail's left edge (in pixels): each level of nesting is one [step] further right. */
internal fun timelineLaneX(depth: Int, inset: Float, step: Float): Float = inset + depth * step

/** Where the faint activity bars start and how long one is (pixels): from the queen's lane rightwards, never off the screen's side of it. */
internal fun timelineBar(value: Long, top: Long, inset: Float, full: Float): Pair<Float, Float> = inset to full * value / top

/** Under the breadcrumbs on a phone or tablet. */
internal val TIMELINE_TOP_IMMERSIVE = hudBandBottom(false) + 8.dp

/** Room kept inside the rail's bounds at each end, so the first and last marks are drawn whole. */
internal val TIMELINE_END_PAD = 10.dp

/** The rail is not drawn when less than this is left for it. */
internal val TIMELINE_MIN_HEIGHT = 96.dp

/**
 * Where the rail stands on its side edge: [top] from the window's top and [bottom] kept clear at the window's bottom. The whole journal is
 * inside them, both ends on screen. A pure function of the layout and the room, so the two layouts are tested.
 *
 * Desktop: the chat is the middle column alone, not a sheet, so the rail runs the full height of the edge, from under the wordmark and
 * breadcrumbs to the toolbar (the side columns' own bounds, [DESKTOP_COLUMN_TOP] and [desktopColumnBottom]), whatever the chat's height.
 * Immersive: it starts under the breadcrumbs and ends a gap above where the prompts end, [promptsInset] from the screen's bottom
 * (`LocalHudBottomInset`: the bars or the keyboard, the rail, the box and the chat; with the chat closed, the bars and the rail alone).
 */
internal data class TimelineBounds(val top: Dp, val bottom: Dp) {
    fun height(window: Dp): Dp = (window - top - bottom).coerceAtLeast(0.dp)
    fun shown(window: Dp): Boolean = height(window) >= TIMELINE_MIN_HEIGHT
}

internal fun timelineBounds(layout: TimelineLayout, railShown: Boolean, promptsInset: Dp): TimelineBounds = when (layout) {
    TimelineLayout.Desktop -> TimelineBounds(hudBandBottom(true), desktopColumnBottom(railShown))
    TimelineLayout.Immersive -> TimelineBounds(TIMELINE_TOP_IMMERSIVE, promptsInset + ChatMargins.PANEL_GAP)
}

// ---- State -----------------------------------------------------------------------------------------------------------------

/**
 * What the chat tree has opened or shut by hand, one object for the chat and the rail: opening a node in either opens it in both, because both
 * read this (a key is a node's id, or "<node id>#<n>" for a folded run of lines in the chat). What is not chosen follows [chatDefaultOpen].
 */
internal class ChatTreeState {
    val chosen = mutableStateMapOf<String, Boolean>()
    fun isOpen(key: String, defaults: Set<String>): Boolean = chosen[key] ?: (key in defaults)
}

internal val LocalChatTreeState = androidx.compose.runtime.compositionLocalOf<ChatTreeState?> { null }

/** One event of the rail as its card tells it: the tick it was picked at and what happened, to whom (null before anything had). */
internal data class TimelineEvent(val tick: Long, val moment: Pair<TimelineNode, TimelineMark>?)

/** Where the keeper has scrubbed to. [tick] null is the live run; reaching the end of the journal is the live run. */
internal class TimelineScrub {
    var tick by mutableStateOf<Long?>(null)
        private set
    /** The fork form is open for the tick being viewed. */
    var forking by mutableStateOf(false)
    /** The event whose information is open ([inspect]), or null. */
    var inspected by mutableStateOf<TimelineEvent?>(null)

    /** Opens what is known about the event at [at] (the selected one, tapped again). */
    fun inspect(at: Long, moment: Pair<TimelineNode, TimelineMark>?) { inspected = TimelineEvent(at, moment) }

    fun scrubTo(target: Long, last: Long) {
        tick = if (last <= 0L || target >= last) null else target.coerceAtLeast(0L)
        inspected = null
        if (tick == null) forking = false
    }

    /** Back to the live run (the Hive crumb). */
    fun live() { tick = null; forking = false; inspected = null }
}

internal val LocalTimelineScrub = androidx.compose.runtime.compositionLocalOf<TimelineScrub?> { null }

/** How many ticks the journal being scrubbed has, for the crumb's "viewing tick N of M". */
internal val LocalTimelineLast = androidx.compose.runtime.compositionLocalOf { 0L }

// ---- What the world shows at a tick -----------------------------------------------------------------------------------------

/**
 * [run] as the journal shows it at [replay]: each step's status, and the artifacts it had made by then; a step the journal has not
 * named yet has not begun. A copy for the world to draw, read-only: nothing is stored.
 */
internal fun replayedRun(run: WorkflowRun, replay: RunReplay): WorkflowRun {
    val byTask = replay.tasks.associateBy { TaskDefinitionId(it.task) }
    return run.copy(
        status = when (replay.run) {
            ReplayRunState.Completed -> WorkflowRunStatus.Completed
            ReplayRunState.Failed -> WorkflowRunStatus.Failed
            ReplayRunState.Cancelled -> WorkflowRunStatus.Cancelled
            ReplayRunState.Running -> if (replay.tasks.isEmpty()) WorkflowRunStatus.Created else WorkflowRunStatus.Running
        },
        taskRuns = run.taskRuns.mapValues { (id, taskRun) ->
            val seen = byTask[id]
            if (seen == null) {
                taskRun.copy(status = TaskRunStatus.Created, artifacts = emptyList(), keeperQuestion = null, clock = null)
            } else {
                taskRun.copy(
                    status = when (seen.status) {
                        ReplayTaskState.Pending -> TaskRunStatus.Created
                        ReplayTaskState.Ready -> TaskRunStatus.Ready
                        ReplayTaskState.Running -> TaskRunStatus.Running
                        ReplayTaskState.Retrying -> TaskRunStatus.Retrying
                        ReplayTaskState.AwaitingHuman -> TaskRunStatus.AwaitingApproval
                        ReplayTaskState.Completed -> TaskRunStatus.Completed
                        ReplayTaskState.Failed -> TaskRunStatus.Failed
                        ReplayTaskState.Cancelled -> TaskRunStatus.Cancelled
                    },
                    artifacts = taskRun.artifacts.filter { it.id.value in seen.artifacts },
                    keeperQuestion = null,
                )
            }
        },
    )
}

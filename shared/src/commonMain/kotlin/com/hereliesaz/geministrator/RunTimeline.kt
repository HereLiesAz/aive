package com.hereliesaz.geministrator

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.queen_card_name
import com.hereliesaz.geministrator.resources.timeline_at_asked
import com.hereliesaz.geministrator.resources.timeline_at_failed
import com.hereliesaz.geministrator.resources.timeline_at_finished
import com.hereliesaz.geministrator.resources.timeline_at_made
import com.hereliesaz.geministrator.resources.timeline_at_started
import com.hereliesaz.geministrator.resources.timeline_file_mark
import com.hereliesaz.geministrator.resources.timeline_focus_tick
import com.hereliesaz.geministrator.resources.timeline_rail
import com.hereliesaz.geministrator.workflow.runActivity
import org.jetbrains.compose.resources.stringResource

/**
 * The run's timeline: a thin rail down the left edge, branching to the right, oldest at the top (docs/Keepers-Room.md, "The timeline"). Folded it is a line of ticks; its
 * lanes nest as the chat tree does (the queen, the steps under the step they build on) because it reads the chat's own open state
 * ([ChatTreeState]): opening a node in the chat opens it here, and a tap on a lane here opens or shuts the same node in the chat. Every file a
 * creature made is a hollow square on its lane at the tick it was recorded; a tap on one selects its creature (the creature's card). The
 * activity of the journal is the faint bars behind it. Dragging (or tapping) the rail puts the playhead on a tick and the world shows that
 * tick, read-only; the Hive crumb goes back to the live run. Tapping the selected event again (its place on the rail or its words) opens what is
 * known about it ([TimelineEventCard]), where a fork starts. Every step is named beside where it started. No round shapes, no handle, no button.
 */
@Composable
internal fun RunTimeline(
    presentation: LiveWorkflowPresentation,
    events: List<WorkflowEvent>,
    scrub: TimelineScrub,
    modifier: Modifier = Modifier,
) {
    val log = LocalWorldLog.current
    val shared = LocalChatTreeState.current ?: remember { ChatTreeState() }
    val refs = LocalRefNavigator.current
    val density = LocalDensity.current
    val queen = stringResource(Res.string.queen_card_name)
    val tree = buildChatTree(
        log?.lines?.toList().orEmpty(), chatStepsOf(presentation, log?.clock?.invoke() ?: 0L), queen,
        chatQueenStatusOf(presentation.run.status), queenAsking = presentation.run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.AwaitingHuman,
    )
    val timeline = buildTimeline(tree, events)
    val defaults = chatDefaultOpen(tree)
    val lanes = timelineLanes(timeline) { id -> shared.isOpen(id, defaults) }
    if (timeline.last <= 0L) return
    val depth = lanes.maxOf { it.depth }
    val width = (TIMELINE_RAIL_WIDTH + TIMELINE_LANE_STEP * depth).coerceAtLeast(48.dp)
    val lanesNow by rememberUpdatedState(lanes)
    var focus by remember { mutableStateOf<TimelineMark?>(null) }
    val ink = HudInk
    val playTick = scrub.tick

    val barsOf: (Int) -> List<Long> = { buckets -> runCatching { runActivity(events, buckets) }.getOrDefault(emptyList()) }
    val rail = stringResource(Res.string.timeline_rail)

    fun momentOf(mark: TimelineMark): Pair<TimelineNode, TimelineMark>? {
        fun all(n: TimelineNode): List<TimelineNode> = listOf(n) + n.children.flatMap(::all)
        return all(timeline.root).firstOrNull { it.id == mark.taskId }?.let { it to mark }
    }
    val timelineNow by rememberUpdatedState(timeline)

    BoxWithConstraints(modifier.width(width).fillMaxHeight().padding(vertical = TIMELINE_END_PAD)) {
        val railHeight = maxHeight
        fun railY(tick: Long): Dp = railHeight * (tick.coerceIn(0L, timeline.last).toFloat() / timeline.last)
        Canvas(
            Modifier.fillMaxHeight().width(width)
                .semantics { contentDescription = rail }
                .pointerInput(timeline.last) {
                    fun hit(at: Offset): Pair<TimelineLane?, TimelineMark?> {
                        val h = size.height.toFloat()
                        val near = with(density) { 14.dp.toPx() }
                        val inset = with(density) { TIMELINE_ROOT_INSET.toPx() }
                        val step = with(density) { TIMELINE_LANE_STEP.toPx() }
                        var bestMark: TimelineMark? = null
                        var bestLane: TimelineLane? = null
                        for (lane in lanesNow) {
                            val x = timelineLaneX(lane.depth, inset, step)
                            if (kotlin.math.abs(at.x - x) > near) continue
                            for (m in lane.marks) if (m.kind == TimelineMarkKind.File && kotlin.math.abs(yAtTick(m.tick, h, timeline.last) - at.y) <= near) bestMark = m
                            if (lane.start >= 0 && at.y in (yAtTick(lane.start, h, timeline.last) - near)..(yAtTick(lane.end, h, timeline.last) + near)) bestLane = lane
                        }
                        return bestLane to bestMark
                    }
                    detectTapGestures { at ->
                        val (lane, mark) = hit(at)
                        val selected = scrub.tick
                        val near = with(density) { 14.dp.toPx() }
                        when {
                            mark != null -> { focus = mark; refs?.go(Ref.Creature(mark.taskId)) }
                            selected != null && kotlin.math.abs(yAtTick(selected, size.height.toFloat(), timeline.last) - at.y) <= near -> {
                                focus = null
                                scrub.inspect(selected, timelineMoment(timelineNow, selected))
                            }
                            lane != null && lane.node.children.isNotEmpty() -> shared.chosen[lane.node.id] = !lane.open
                            else -> { focus = null; scrub.scrubTo(tickAtY(at.y, size.height.toFloat(), timeline.last), timeline.last) }
                        }
                    }
                }
                .pointerInput(timeline.last) {
                    detectDragGestures(
                        onDragStart = { at -> focus = null; scrub.scrubTo(tickAtY(at.y, size.height.toFloat(), timeline.last), timeline.last) },
                        onDrag = { change, _ -> change.consume(); scrub.scrubTo(tickAtY(change.position.y, size.height.toFloat(), timeline.last), timeline.last) },
                    )
                },
        ) {
            val h = size.height
            val inset = TIMELINE_ROOT_INSET.toPx()
            val step = TIMELINE_LANE_STEP.toPx()
            val hairline = 1.dp.toPx()
            // The activity of the journal, faint, out to the right of the queen's lane.
            val buckets = (h / 6.dp.toPx()).toInt().coerceAtLeast(1)
            val bars = barsOf(buckets)
            val top = bars.maxOrNull()?.takeIf { it > 0 }
            if (top != null) bars.forEachIndexed { i, v ->
                val (left, length) = timelineBar(v, top, inset, 12.dp.toPx())
                drawRect(ink.copy(alpha = 0.12f), Offset(left, i * h / buckets), Size(length, (h / buckets - 1.dp.toPx()).coerceAtLeast(1f)))
            }
            for (lane in lanes) {
                val x = timelineLaneX(lane.depth, inset, step)
                if (lane.start < 0) continue
                val y0 = yAtTick(lane.start, h, timeline.last)
                val y1 = yAtTick(lane.end, h, timeline.last).coerceAtLeast(y0 + hairline)
                val live = lane.node.status == ChatStatus.Working || lane.node.status == ChatStatus.Waiting
                drawLine(ink.copy(alpha = if (live) 0.6f else 0.32f), Offset(x, y0), Offset(x, y1), strokeWidth = hairline)
                // A thin connector from the node it builds on, and a short square where it starts.
                if (lane.parentId != null) drawLine(ink.copy(alpha = 0.22f), Offset(x, y0), Offset(x - step, y0), strokeWidth = hairline)
                drawRect(ink.copy(alpha = 0.7f), Offset(x - 2.dp.toPx(), y0 - 2.dp.toPx()), Size(4.dp.toPx(), 4.dp.toPx()))
                if (lane.node.children.isNotEmpty()) drawRect(ink.copy(alpha = 0.5f), Offset(x - 4.dp.toPx(), y0 - 4.dp.toPx()), Size(8.dp.toPx(), 8.dp.toPx()), style = Stroke(hairline))
                for (m in lane.marks) {
                    val y = yAtTick(m.tick, h, timeline.last)
                    when (m.kind) {
                        TimelineMarkKind.Start -> Unit
                        TimelineMarkKind.Finish -> drawLine(ink.copy(alpha = 0.8f), Offset(x - 3.dp.toPx(), y), Offset(x + 3.dp.toPx(), y), strokeWidth = 1.5f.dp.toPx())
                        TimelineMarkKind.Fail -> {
                            val r = 3.dp.toPx()
                            drawLine(ink, Offset(x - r, y - r), Offset(x + r, y + r), strokeWidth = 1.5f.dp.toPx())
                            drawLine(ink, Offset(x - r, y + r), Offset(x + r, y - r), strokeWidth = 1.5f.dp.toPx())
                        }
                        TimelineMarkKind.Ask -> {
                            val r = 3.dp.toPx()
                            drawLine(ink, Offset(x - r, y), Offset(x + r, y), strokeWidth = 1.5f.dp.toPx())
                            drawLine(ink, Offset(x, y - r), Offset(x, y + r), strokeWidth = 1.5f.dp.toPx())
                        }
                        // A file: a hollow square with a filled one inside, unlike every other mark.
                        TimelineMarkKind.File -> {
                            val lit = focus?.artifactId == m.artifactId
                            drawRect(ink.copy(alpha = if (lit) 1f else 0.85f), Offset(x - 4.dp.toPx(), y - 4.dp.toPx()), Size(8.dp.toPx(), 8.dp.toPx()), style = Stroke(if (lit) 2.dp.toPx() else hairline))
                            drawRect(ink.copy(alpha = 0.85f), Offset(x - 1.5f.dp.toPx(), y - 1.5f.dp.toPx()), Size(3.dp.toPx(), 3.dp.toPx()))
                        }
                    }
                }
            }
            // Where the journal ends is the live run: a short bar across the rail's foot, there to go back to while looking at an earlier tick.
            if (playTick != null) {
                drawLine(ink.copy(alpha = 0.9f), Offset(0f, h - 1.dp.toPx()), Offset(size.width, h - 1.dp.toPx()), strokeWidth = 2.dp.toPx())
                val y = yAtTick(playTick, h, timeline.last)
                drawLine(ink, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
            }
        }
        // Every step by name, beside where it started. Words only: stacked this close they are too small to be tap targets. The viewed tick's words keep their room.
        val steps = timelineSteps(timeline)
        val tops = stackedLabels(steps.map { railY(it.start).value - 8f }, STEP_NAME_GAP, railHeight.value)
        tops.forEachIndexed { i, top ->
            val playY = playTick?.let { railY(it).value }
            if (playY != null && top + STEP_NAME_GAP > playY - 8f && top < playY + 16f) return@forEachIndexed
            val step = steps[i]
            Text(
                step.title,
                style = TextStyle(fontFamily = hudSerif(), fontSize = 11.sp, color = HudInk.copy(alpha = 0.75f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(AbsoluteAlignment.TopLeft).wrapContentWidth(AbsoluteAlignment.Left, unbounded = true)
                    .absoluteOffset(x = width + 6.dp, y = top.dp).widthIn(max = STEP_NAME_WIDTH),
            )
        }
        // The focused file's name, or what had just happened at the tick being viewed.
        val labelTick = playTick
        val label = focus?.let { stringResource(Res.string.timeline_file_mark, it.label) }
        val focused = focus
        val labelY = focused?.tick ?: labelTick
        if (labelY != null) {
            val at = labelTick ?: focused?.tick ?: 0L
            // The selected event's words are the way into it: no button.
            Box(
                Modifier.align(AbsoluteAlignment.TopLeft).wrapContentWidth(AbsoluteAlignment.Left, unbounded = true)
                    .absoluteOffset(x = width + 6.dp, y = railY(labelY) - EVENT_TARGET / 2).heightIn(min = EVENT_TARGET)
                    .tappable({
                        val moment = focused?.let(::momentOf) ?: timelineMoment(timeline, at)
                        scrub.scrubTo(focused?.tick ?: at, timeline.last)
                        scrub.inspect(focused?.tick ?: at, moment)
                    })
                    .testTag("timeline-event"),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    label ?: momentText(timelineMoment(timeline, at), at),
                    style = TextStyle(fontFamily = hudSerif(), fontSize = 12.sp, color = HudInk),
                    maxLines = 1, softWrap = false,
                )
            }
        }
    }
}

private const val STEP_NAME_GAP = 16f
private val STEP_NAME_WIDTH = 160.dp
private val EVENT_TARGET = 32.dp

/** "Reader failed", or the bare tick before anything has happened. */
@Composable
internal fun momentText(moment: Pair<TimelineNode, TimelineMark>?, tick: Long): String {
    val (node, mark) = moment ?: return stringResource(Res.string.timeline_focus_tick, tick)
    return when (mark.kind) {
        TimelineMarkKind.Start -> stringResource(Res.string.timeline_at_started, node.title)
        TimelineMarkKind.Finish -> stringResource(Res.string.timeline_at_finished, node.title)
        TimelineMarkKind.Fail -> stringResource(Res.string.timeline_at_failed, node.title)
        TimelineMarkKind.Ask -> stringResource(Res.string.timeline_at_asked, node.title)
        TimelineMarkKind.File -> stringResource(Res.string.timeline_at_made, node.title, mark.label)
    }
}


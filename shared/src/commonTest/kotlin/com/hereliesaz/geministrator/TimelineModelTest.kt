package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.ArtifactCreated
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.events.UiEventRecorded
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelineModelTest {
    private val run = WorkflowRunId("r")
    private fun step(id: String, parent: String? = null, status: ChatStatus = ChatStatus.Done) =
        ChatStep(id, id, setOf(id), parent, status, null, false)
    private fun file(task: String, id: String, name: String) = ArtifactCreated(
        run, TaskDefinitionId(task),
        ArtifactRef(ArtifactId(id), ArtifactKind.Specification, TaskRunId("tr-$task"), name, textContent = name, createdAtEpochMillis = 1),
        1,
    )
    private val tree = buildChatTree(emptyList(), listOf(step("a"), step("b", parent = "a"), step("c", parent = "b")), "Queen", ChatStatus.Working)
    private val journal = listOf(
        TaskStarted(run, TaskDefinitionId("a"), 1, occurredAtEpochMillis = 1),
        file("a", "a1", "notes.md"),
        TaskCompleted(run, TaskDefinitionId("a"), 1),
        UiEventRecorded(run, 0, 3, "card.shown", "{}", 0.0, 0.0, 1),
        TaskStarted(run, TaskDefinitionId("b"), 1, occurredAtEpochMillis = 1),
        file("b", "b1", "patch.diff"),
        TaskFailed(run, TaskDefinitionId("b"), "boom", 1),
    )

    @Test fun uiRecordsAreNotTicksAndEveryFileIsAMarkOnItsStep() {
        val t = buildTimeline(tree, journal)
        assertEquals(6L, t.last)
        val a = t.root.children.single()
        assertEquals(listOf("notes.md"), a.marks.filter { it.kind == TimelineMarkKind.File }.map { it.label })
        assertEquals(2L, a.marks.single { it.kind == TimelineMarkKind.File }.tick)
        val b = a.children.single()
        assertEquals(listOf("patch.diff"), b.marks.filter { it.kind == TimelineMarkKind.File }.map { it.label })
        assertEquals(TimelineMarkKind.Fail, b.marks.last().kind)
        assertEquals(1L, a.start)
        assertEquals(3L, a.end)
        assertEquals(-1L, a.children.single().children.single().start, "a step the journal has not named has no span")
    }

    @Test fun theRailNestsLikeTheChatAndAFoldedNodeCarriesWhatIsUnderIt() {
        val t = buildTimeline(tree, journal)
        val folded = timelineLanes(t) { false }
        assertEquals(listOf("queen"), folded.map { it.node.id })
        assertEquals(setOf("notes.md", "patch.diff"), folded.single().marks.filter { it.kind == TimelineMarkKind.File }.map { it.label }.toSet(), "no file is ever off the rail")
        val open = setOf("queen", "a")
        val lanes = timelineLanes(t) { it in open }
        assertEquals(listOf("queen", "a", "b"), lanes.map { it.node.id })
        assertEquals(listOf(0, 1, 2), lanes.map { it.depth })
        assertEquals("a", lanes[2].parentId)
        assertTrue(lanes[2].marks.any { it.label == "patch.diff" }, "the folded b still holds its own files")
        assertEquals(listOf("patch.diff"), lanes[2].marks.filter { it.kind == TimelineMarkKind.File }.map { it.label })
        assertFalse(lanes[1].marks.any { it.label == "patch.diff" })
    }

    @Test fun theSameOpenStateDrivesTheChatAndTheRail() {
        val state = ChatTreeState()
        val defaults = chatDefaultOpen(tree)
        assertTrue(state.isOpen("queen", defaults))
        state.chosen["a"] = true
        state.chosen["queen"] = false
        assertFalse(state.isOpen("queen", defaults))
        assertTrue(state.isOpen("a", defaults))
        val lanes = timelineLanes(buildTimeline(tree, journal)) { state.isOpen(it, defaults) }
        assertEquals(listOf("queen"), lanes.map { it.node.id })
    }

    @Test fun ticksAndPositionsRoundTrip() {
        assertEquals(0L, tickAtY(-5f, 100f, 40))
        assertEquals(20L, tickAtY(50f, 100f, 40))
        assertEquals(40L, tickAtY(500f, 100f, 40))
        assertEquals(0L, tickAtY(10f, 0f, 40))
        assertEquals(50f, yAtTick(20, 100f, 40))
        val marks = listOf(TimelineMark(3, TimelineMarkKind.File, "x", "a"), TimelineMark(9, TimelineMarkKind.Start, "", "a"))
        assertEquals(3L, nearestMark(marks, 4, 2)?.tick)
        assertNull(nearestMark(marks, 6, 2))
    }

    @Test fun reachingTheEndOfTheJournalIsTheLiveRun() {
        val s = TimelineScrub()
        s.scrubTo(3, 10)
        assertEquals(3L, s.tick)
        s.forking = true
        s.scrubTo(10, 10)
        assertNull(s.tick)
        assertFalse(s.forking)
        s.scrubTo(2, 10)
        s.live()
        assertNull(s.tick)
    }

    @Test fun lanesStartAtTheLeftEdgeAndNestToTheRight() {
        assertEquals(14f, timelineLaneX(0, inset = 14f, step = 8f))
        assertEquals(30f, timelineLaneX(2, inset = 14f, step = 8f))
    }

    @Test fun activityBarsBranchRightFromTheQueensLane() {
        assertEquals(14f to 12f, timelineBar(value = 3L, top = 3L, inset = 14f, full = 12f))
        assertEquals(14f to 4f, timelineBar(value = 1L, top = 3L, inset = 14f, full = 12f))
    }

    @Test fun onADesktopTheRailRunsTheFullEdgeWhateverTheChatIs() {
        val window = 900.dp
        val tall = timelineBounds(TimelineLayout.Desktop, railShown = true, promptsInset = 520.dp)
        val short = timelineBounds(TimelineLayout.Desktop, railShown = true, promptsInset = 120.dp)
        assertEquals(tall, short, "the chat's height is not in it")
        assertEquals(DESKTOP_COLUMN_TOP, tall.top)
        assertEquals(desktopColumnBottom(true), tall.bottom)
        assertEquals(window - DESKTOP_COLUMN_TOP - desktopColumnBottom(true), tall.height(window))
    }

    @Test fun onAPhoneTheRailStopsAGapAboveWhatTheChatLeaves() {
        val window = 800.dp
        val low = timelineBounds(TimelineLayout.Immersive, railShown = true, promptsInset = 200.dp)
        val high = timelineBounds(TimelineLayout.Immersive, railShown = true, promptsInset = 450.dp)
        assertEquals(TIMELINE_TOP_IMMERSIVE, low.top)
        assertEquals(208.dp, low.bottom)
        assertTrue(high.height(window) < low.height(window), "a taller chat shortens the rail")
        assertTrue(low.height(window) <= window - low.top - 200.dp, "never reaches the chat")
        assertFalse(timelineBounds(TimelineLayout.Immersive, true, 700.dp).shown(window), "no room, no rail")
        assertTrue(low.shown(window))
    }

    @Test fun theForkFormMeansWhatIsFilledAndNothingElse() {
        val role = com.hereliesaz.geministrator.domain.RoleDefinitionId("coder")
        assertNull(forkRequestOf(4, "  ", "", mapOf(role to "")))
        assertNull(forkRequestOf(4, "", "abc", mapOf(role to "x")))
        val r = forkRequestOf(4, " smaller ", "900", mapOf(role to "5000"))!!
        assertEquals(4L, r.parentTick)
        assertEquals("smaller", r.objective)
        assertEquals(900L, r.stepAllowance)
        assertEquals(mapOf(role to 5000L), r.roleBudgets)
        assertEquals(0L, forkRequestOf(4, "", "0", emptyMap())!!.stepAllowance, "a zero is kept so the check can refuse it in words")
    }

    @Test fun theWorldAtATickShowsWhatHadHappenedByThen() {
        val a = TaskDefinitionId("a")
        val b = TaskDefinitionId("b")
        fun def(id: TaskDefinitionId, vararg after: TaskDefinitionId) = com.hereliesaz.geministrator.domain.TaskDefinition(
            id = id, name = id.value, objective = "x", roleId = com.hereliesaz.geministrator.domain.BuiltInRoles.Architect.id, dependsOn = after.toSet(),
        )
        val definition = com.hereliesaz.geministrator.domain.WorkflowDefinition(
            id = com.hereliesaz.geministrator.domain.WorkflowDefinitionId("wf"), name = "w", tasks = listOf(def(a), def(b, a)),
            testDesignPolicy = com.hereliesaz.geministrator.domain.TestDesignPolicy.None,
        )
        val created = com.hereliesaz.geministrator.workflow.WorkflowRunFactory.create(
            definition = definition, workflowRunId = run, projectId = com.hereliesaz.geministrator.domain.ProjectId("p"), objective = "o",
            nowEpochMillis = 1, taskRunIdFactory = { TaskRunId("t-${it.value}") }, roles = com.hereliesaz.geministrator.domain.BuiltInRoles.all,
        )
        val replay = com.hereliesaz.geministrator.workflow.RunReplay(
            tick = 3, run = com.hereliesaz.geministrator.workflow.ReplayRunState.Running, runReason = "",
            tasks = listOf(com.hereliesaz.geministrator.workflow.ReplayTask("a", com.hereliesaz.geministrator.workflow.ReplayTaskState.Completed, 1, "", emptyList(), "", 0)),
            tokens = 0, memory = emptyList(), ui = emptyList(),
        )
        val seen = replayedRun(created, replay)
        assertEquals(com.hereliesaz.geministrator.domain.TaskRunStatus.Completed, seen.taskRuns.getValue(a).status)
        assertEquals(com.hereliesaz.geministrator.domain.TaskRunStatus.Created, seen.taskRuns.getValue(b).status, "not yet named by the journal")
        assertEquals(com.hereliesaz.geministrator.domain.WorkflowRunStatus.Running, seen.status)
        assertEquals(created.id, seen.id, "the same run, drawn as it was")
    }

    @Test fun bothEndsOfTheRailClearTheBarsWhenTheChatIsClosed() {
        val closed = timelineBounds(TimelineLayout.Immersive, railShown = true, promptsInset = 80.dp)
        assertTrue(closed.bottom > 80.dp, "a gap above the bars, so the last mark and name are whole")
    }

    @Test fun anInspectedEventClosesWhenThePlayheadMoves() {
        val s = TimelineScrub()
        s.scrubTo(3, 10)
        s.inspect(3, null)
        assertEquals(3L, s.inspected?.tick)
        s.scrubTo(5, 10)
        assertNull(s.inspected)
        s.inspect(5, null)
        s.live()
        assertNull(s.inspected)
    }
}

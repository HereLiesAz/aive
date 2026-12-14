package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class WorldLogTest {
    @Test
    fun aLineIsCleanedAndBounded() {
        assertEquals("one two", logText("  one\u0000   two \n"))
        val long = logText("word ".repeat(200))
        assertTrue(long.length <= 361 && long.endsWith("…"), "a long line is cut at a word and marked: ${long.length}")
    }

    @Test
    fun aCutLineKeepsItsWholeMessageToBeRead() {
        val message = "word ".repeat(300).trim()
        val log = WorldLog()
        log.add(LogVoice.Agent, message, "Scout")
        val line = log.lines.single()
        assertTrue(line.text.endsWith("…") && line.text.length < message.length)
        assertEquals(message, line.whole, "the whole message is kept for the keeper to open")
        log.add(LogVoice.App, "short")
        assertEquals(null, log.lines.last().whole, "a line that was not cut has nothing more to read")
        assertTrue(logWhole("x".repeat(20_000)).length <= 8_001, "even the whole is bounded")
    }

    @Test
    fun aSourcesRawJsonFailureIsSaidPlainlyAndKeepsItsWholeText() {
        val raw = "LLM7: Unable to stream compatible chat response: HTTP 429: {\"error\":{\"message\":\"Your free token allowance has been reached. Please retry in 3600 seconds.\",\"type\":\"insufficient_quota\",\"retry_after\":3600}}"
        val plain = plainFailure(raw)
        assertTrue("{" !in plain && "free token allowance" in plain && plain.startsWith("LLM7"), plain)
        assertTrue("Try again later" in plain)
        val log = WorldLog()
        log.add(LogVoice.Agent, raw, "Writer")
        assertEquals(raw, log.lines.single().whole, "the raw text is kept to be opened")
        assertEquals("plain words are left as they are", plainFailure("plain words are left as they are"))
        val parser = "Field 'steps' is required for type with serial name 'com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep', but it was missing at path: \$.steps[0]"
        assertTrue("serial name" !in plainFailure(parser) && "Try again" in plainFailure(parser))
        assertEquals("HTTP 500: not json {", plainFailure("HTTP 500: not json {"))
    }

    @Test
    fun aLivingStatusLineTakesThePlaceOfTheLastOne() {
        val log = WorldLog()
        log.add(LogVoice.App, "Done so far: 1 of 8.", living = "queen-status")
        log.add(LogVoice.App, "A step moved to another Source.")
        log.add(LogVoice.App, "Done so far: 2 of 8.", living = "queen-status")
        assertEquals(listOf("A step moved to another Source.", "Done so far: 2 of 8."), log.lines.map { it.text })
    }

    @Test
    fun nothingIsLoggedTwiceInARow() {
        val log = WorldLog()
        log.add(LogVoice.App, "Kilo Gateway took too long")
        log.add(LogVoice.App, "Kilo Gateway took too long")
        log.add(LogVoice.App, "   ")
        assertEquals(1, log.lines.size)
    }

    @Test
    fun theKeepersPromptIsLoggedOnceWhateverBringsItBack() {
        val log = WorldLog()
        log.keeperSaid("Make a hive for the mural")
        log.add(LogVoice.Agent, "Sketching the wall", "Scout")
        log.keeperSaid("Make a hive for the mural")
        assertEquals(listOf(LogVoice.Keeper, LogVoice.Agent), log.lines.map { it.voice })
    }

    @Test
    fun theLogKeepsTheWholeHistoryUpToItsBound() {
        // The chat scrolls back through everything said (WorldPrompts), so a hundred lines are all kept; only a very long session is cut.
        val log = WorldLog()
        repeat(100) { log.add(LogVoice.App, "line $it") }
        assertEquals(100, log.lines.size)
        assertEquals("line 0", log.lines.first().text)
        repeat(1_100) { log.add(LogVoice.App, "more $it") }
        assertEquals(1_000, log.lines.size)
        assertEquals("more 1099", log.lines.last().text)
    }

    /** Draws the log over a dark teal ground and saves it where the keeper can look: no card, no edge, just lines. */
    @Test
    fun theLogIsDrawnAsLinesWithNoRectangle() {
        val log = WorldLog().apply {
            keeperSaid("Plan the mural wall for the Frenchmen Street alley")
            add(LogVoice.Agent, "Measuring the brick: about 4.2 m by 2.8 m, two windows, one drainpipe to paint around.", "Scout")
            add(LogVoice.Agent, "Sketching three palettes. The third is the one that looks like a funeral.", "Painter")
            add(LogVoice.App, "Every connected source failed: Kilo Gateway took too long to answer. Open Sources to fix it.")
        }
        val bytes = ImageComposeScene(width = 720, height = 420, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(20.dp), contentAlignment = Alignment.BottomStart) {
                WorldLogView(log)
            }
        }.use { scene ->
            scene.render(0L)
            scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("world log", bytes, 720, 420)
        System.getenv("AIVE_SHOTS")?.let { File(it, "world-log.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    /** The log has no box of its own: every line is drawn, and the chat around it scrolls (a cap here would hide the history). */
    @Test
    fun theLogDrawsEveryLineAndLeavesScrollingToTheChat() {
        val log = WorldLog()
        repeat(7) { log.add(LogVoice.Agent, "word ".repeat(70) + it, "Scout") }
        var height = 0
        ImageComposeScene(width = 360, height = 3000, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.onSizeChanged { height = it.height }) { WorldLogView(log) }
            }
        }.use { it.render(0L); it.render(100_000_000L) }
        assertTrue(height > 600, "seven long lines stood only $height px")
    }
}

class WorldLogSourcesTest {
    private fun presentation(): LiveWorkflowPresentation {
        val task = com.hereliesaz.geministrator.domain.TaskDefinition(
            id = com.hereliesaz.geministrator.domain.TaskDefinitionId("t"), name = "Scout", objective = "Look", roleId = null,
        )
        val taskRun = com.hereliesaz.geministrator.domain.TaskRun(
            id = com.hereliesaz.geministrator.domain.TaskRunId("tr1"), taskDefinitionId = task.id,
            status = com.hereliesaz.geministrator.domain.TaskRunStatus.Running, assignedRoleId = null,
        )
        val definition = com.hereliesaz.geministrator.domain.WorkflowDefinition(com.hereliesaz.geministrator.domain.WorkflowDefinitionId("d"), "D", tasks = listOf(task))
        val run = com.hereliesaz.geministrator.domain.WorkflowRun(
            id = com.hereliesaz.geministrator.domain.WorkflowRunId("r"), projectId = com.hereliesaz.geministrator.domain.ProjectId("p"),
            workflowDefinitionId = definition.id, objective = "o", status = com.hereliesaz.geministrator.domain.WorkflowRunStatus.Running,
            taskRuns = mapOf(task.id to taskRun), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
        )
        return LiveWorkflowPresentation(
            com.hereliesaz.geministrator.domain.Project(com.hereliesaz.geministrator.domain.ProjectId("p"), "P", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L),
            definition, run, emptyList(),
        )
    }

    @Test
    fun runEventsAPersonNeedsJoinTheLogOnceAndBookkeepingDoesNot() {
        val run = com.hereliesaz.geministrator.domain.WorkflowRunId("r")
        val task = com.hereliesaz.geministrator.domain.TaskDefinitionId("t")
        val events = listOf(
            com.hereliesaz.geministrator.events.TaskBecameReady(run, task, 1L),
            com.hereliesaz.geministrator.events.TaskStarted(run, task, 1, 2L),
            com.hereliesaz.geministrator.events.RetryScheduled(run, task, 2, "the checks failed", 3L),
            com.hereliesaz.geministrator.events.TaskFailed(run, task, "no answer", 4L),
        )
        val log = WorldLog()
        log.eventsSaid(events, presentation())
        log.eventsSaid(events, presentation())
        assertEquals(listOf("Retry scheduled, attempt 2: the checks failed", "Failed: no answer"), log.lines.map { it.text })
        assertEquals(listOf("Scout", "Scout"), log.lines.map { it.speaker })
    }

    @Test
    fun aFailureAnApprovalAndAnEscalationShareOneReasonAndSayItOnce() {
        val run = com.hereliesaz.geministrator.domain.WorkflowRunId("r")
        val task = com.hereliesaz.geministrator.domain.TaskDefinitionId("t")
        val reason = "Executor failed. Last status: Claude's page did not show its question box in time"
        val events = listOf(
            com.hereliesaz.geministrator.events.ApprovalRequired(run, task, com.hereliesaz.geministrator.domain.ApprovalGateId("g"), reason, 1L),
            com.hereliesaz.geministrator.events.TaskEscalated(run, task, reason, null, 2L),
            com.hereliesaz.geministrator.events.TaskFailed(run, task, "a different reason", 3L),
        )
        val log = WorldLog()
        log.eventsSaid(events, presentation())
        assertEquals(listOf("Approval required: $reason", "Escalated (the same reason)", "Failed: a different reason"), log.lines.map { it.text })
    }

    @Test
    fun thoughtsStepsAndPeerNotesJoinTheLogOnceEachInTheOrderTheyWereRecorded() {
        val feeds = com.hereliesaz.geministrator.workflow.SessionActivityFeeds(nowEpochMillis = run { var t = 0L; { ++t } })
        val key = com.hereliesaz.geministrator.workflow.SessionActivityKey(
            com.hereliesaz.geministrator.domain.TaskRunId("tr1"), com.hereliesaz.geministrator.domain.ProviderRunId("pr1"),
        )
        feeds.record(key, com.hereliesaz.geministrator.workflow.SessionActivityKind.Thinking, "The wall faces north.")
        feeds.record(key, com.hereliesaz.geministrator.workflow.SessionActivityKind.Progress, "Reading the survey")
        feeds.record(key, com.hereliesaz.geministrator.workflow.SessionActivityKind.Consultation, "Asked the Painter about palettes")
        val log = WorldLog()
        log.activitySaid(feeds.feeds.value, presentation())
        log.activitySaid(feeds.feeds.value, presentation())
        assertEquals(listOf(LogVoice.Thought, LogVoice.Agent, LogVoice.Thought), log.lines.map { it.voice })
        assertEquals(listOf("The wall faces north.", "Reading the survey", "Asked the Painter about palettes"), log.lines.map { it.text })
        assertEquals("Scout", log.lines.first().speaker)
        feeds.record(key, com.hereliesaz.geministrator.workflow.SessionActivityKind.Thinking, "And the sun is behind it.")
        log.activitySaid(feeds.feeds.value, presentation())
        assertEquals(4, log.lines.size)
        log.activitySaid(feeds.feeds.value, null)
        assertEquals(4, log.lines.size, "with no run there is no one to speak for")
    }

    @Test
    fun theAppsOwnJournalJoinsTheLogOnceAndItsHistoryDoesNot() {
        val old = com.hereliesaz.geministrator.log.LogLine(1L, "Old", "before the world opened")
        val log = WorldLog()
        log.appLogged(listOf(old))
        assertEquals(0, log.lines.size, "the journal's history is learned, not poured in")
        val fresh = com.hereliesaz.geministrator.log.LogLine(2L, "AiveLaunch", "Launch ignored")
        log.appLogged(listOf(old, fresh))
        log.appLogged(listOf(old, fresh))
        assertEquals(listOf("AiveLaunch: Launch ignored"), log.lines.map { it.text })
        assertEquals(LogVoice.App, log.lines.single().voice)
    }

    @Test
    fun aThoughtIsASeparateVoiceAndSavesAndRestoresAsOne() {
        val saved = WorldLogKeeping.decode(WorldLogKeeping.encode(listOf(LogLine(LogVoice.Thought, "Scout", "hmm"))))
        assertEquals(LogVoice.Thought, saved.single().voice)
    }
}

class LogFocusTest {
    private val painter = LogFocus(names = setOf("Painter"), taskIds = setOf("t-paint"))

    @Test
    fun aLineIsTheRolesWhenItSaidItWasToldItOrIsAboutItsCreature() {
        assertTrue(painter.matches(LogLine(LogVoice.Agent, "painter", "Mixing the greys")))
        assertTrue(painter.matches(LogLine(LogVoice.Thought, "Scout", "To Painter (inquiry): which palette?")))
        assertTrue(painter.matches(LogLine(LogVoice.App, "Scout", "Failed: no answer", target = LogTarget.Creature("t-paint"))))
        assertTrue(painter.matches(LogLine(LogVoice.Queen, "Queen", "The Painter has used most of its budget.")))
    }

    @Test
    fun otherLinesAndNearMissesAreNot() {
        assertFalse(painter.matches(LogLine(LogVoice.Agent, "Scout", "Measuring the brick")))
        assertFalse(painter.matches(LogLine(LogVoice.Agent, "Scout", "Repainted the wall")))
        assertFalse(painter.matches(LogLine(LogVoice.App, null, "A step moved", target = LogTarget.Creature("t-other"))))
    }

    @Test
    fun theChatShowsOnlyTheFocusedLinesUntilTheFocusIsLetGo() {
        val log = WorldLog()
        log.add(LogVoice.Agent, "Mixing the greys", "Painter")
        log.add(LogVoice.Agent, "Measuring the brick", "Scout")
        log.focus = painter
        assertEquals(listOf("Mixing the greys"), log.shown.map { it.text })
        log.focus = null
        assertEquals(2, log.shown.size)
    }
}

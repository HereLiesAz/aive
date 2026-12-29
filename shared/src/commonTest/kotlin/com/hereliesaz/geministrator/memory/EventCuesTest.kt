package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.procedural.actionBodyOf
import com.hereliesaz.geministrator.memory.procedural.eventCueMatchesNatively
import com.hereliesaz.geministrator.memory.procedural.eventCueWordsNatively
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.workflow.EventHabitCues
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The cue that recalls a memory can come from the session's events, by one generic function. */
class EventCuesTest {
    private val run = WorkflowRunId("run-1")
    private val failed = TaskFailed(run, TaskDefinitionId("build"), "CI report: flaky test in LoginSpec", 5L)

    @Test
    fun aWorkflowEventCuesByItsTypeWordsAndItsStringsAndNotItsNumbers() {
        val text = EventCues.nativeCueTextOf(failed)
        assertTrue("task failed" in text, text)
        assertTrue("flaky test in LoginSpec" in text, text)
        assertFalse("5" == text.trim())
        assertEquals("build", EventCues.stringOf(failed, "taskDefinitionId"))
    }

    @Test
    fun anEventWithNoStringSaysNothing() {
        assertEquals("", EventCues.nativeCueTextOf(AgentEvent.Completed(ProviderRunId("p"))))
        assertEquals("", EventCues.nativeCueTextOf(AgentEvent.UsageReported(ProviderRunId("p"), inputTokens = 3L)))
    }

    @Test
    fun anActionCuesByItsOperationArgumentsAndResultHead() {
        val action = ActionRecord(
            "mcp:srv/search_issues", buildJsonObject { put("query", "flaky test") }, "two hits in LoginSpec", false,
            ActionGate.None, false, 1L, 2L,
        )
        val text = EventCues.nativeCueTextOf(AgentEvent.ActionPerformed(ProviderRunId("p"), action))
        assertTrue("action performed" in text)
        assertTrue("flaky test" in text && "LoginSpec" in text && "search_issues" in text, text)
        assertTrue("failure reason" in EventCues.nativeCueTextOf(AgentEvent.Failed(ProviderRunId("p"), "failure reason")))
    }

    @Test
    fun anEventRecallsAnActionOnlyWhenItSaysEveryValueTheCallWasMadeWith() {
        val body = actionBodyOf(
            ActionRecord("mcp:srv/search_issues", buildJsonObject { put("query", "flaky test") }, "r", false, ActionGate.None, false, 1L, 2L),
        )!!
        val cues = eventCueWordsNatively(body.args)
        assertEquals(setOf("flaky", "test"), cues)
        assertTrue(eventCueMatchesNatively(EventCues.nativeCueTextOf(failed), cues))
        assertFalse(eventCueMatchesNatively("task failed: build broke", cues))
        assertFalse(eventCueMatchesNatively("flaky test", emptySet()))
    }

    private val ref = "proc:service:mcp-action:sha256:${"a".repeat(64)}@1"

    @Test
    fun anEventThatRecallsAHabitQueuesOneChoiceAndAReportedAgainIsIgnored(): Unit = runBlocking {
        val seen = mutableListOf<WorkflowEvent>()
        val cues = EventHabitCues(read = { { event -> seen += event; listOf(ref) } })
        cues.onEvent(failed)
        cues.onEvent(failed)
        val choices = cues.take()
        assertEquals(1, choices.size)
        assertEquals(ref, choices.single().ref)
        assertEquals(TaskDefinitionId("build"), choices.single().taskId)
        assertEquals("event:TaskFailed", choices.single().roleId)
        assertEquals(run, choices.single().runId)
        assertTrue(cues.take().isEmpty())
        // A different event about the same task is a different event.
        cues.onEvent(TaskFailed(run, TaskDefinitionId("build"), "CI report: flaky test in LoginSpec", 9L))
        assertEquals(1, cues.take().size)
    }

    @Test
    fun anEventThatNamesNoTaskOrRecallsNothingQueuesNoChoice(): Unit = runBlocking {
        val none = EventHabitCues(read = { { _ -> emptyList() } })
        none.onEvent(failed)
        assertTrue(none.take().isEmpty())
        val off = EventHabitCues(read = { null })
        off.onEvent(failed)
        assertTrue(off.take().isEmpty())
        val taskless = EventHabitCues(read = { { _ -> listOf(ref) } })
        taskless.onEvent(com.hereliesaz.geministrator.events.WorkflowCreated(run, objective = "o", occurredAtEpochMillis = 1L))
        // Nothing to follow, so no choice: it is a launch (HabitLaunchingTest).
        assertTrue(taskless.take().isEmpty())
        assertEquals(1, taskless.takeLaunches().size)
        val boom = EventHabitCues(read = { { _ -> error("no") } })
        boom.onEvent(TaskCompleted(run, TaskDefinitionId("build"), 3L))
        assertTrue(boom.take().isEmpty())
    }

    @Test
    fun everyHabitAnEventRecallsWaitsAndTheWholeMessageIsRead(): Unit = runBlocking {
        val refs = (1..40).map { "proc:github-action:job-$it.yml@1" }
        val read = mutableListOf<String>()
        val cues = EventHabitCues(read = { { _ -> refs } }, readText = { { _, text -> read += text; refs } })
        cues.onEvent(failed)
        val choices = cues.take()
        assertEquals(refs, choices.map { it.ref })
        choices.forEach { cues.requeue(it) }
        assertEquals(refs, cues.take().map { it.ref })
        val message = "x".repeat(5_000) + " flaky test"
        cues.onKeeperMessage(run, message, 1L)
        assertEquals(listOf(message), read)
        val launches = cues.takeLaunches()
        assertEquals(refs, launches.map { it.ref })
        launches.forEach { cues.requeueLaunch(it) }
        assertEquals(refs, cues.takeLaunches().map { it.ref })
    }

    @Test
    fun aChoiceWhoseTaskHasNotFinishedCanBePutBackAndIsKept(): Unit = runBlocking {
        val cues = EventHabitCues(read = { { _ -> listOf(ref) } })
        cues.onEvent(failed)
        val choice = cues.take().single()
        cues.requeue(choice)
        assertEquals(listOf(choice), cues.take())
        assertTrue(cues.take().isEmpty())
    }
}

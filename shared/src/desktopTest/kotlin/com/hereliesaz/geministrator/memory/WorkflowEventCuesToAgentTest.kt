package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.EventHabitCues
import com.hereliesaz.geministrator.workflow.HabitLaunch
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What happens in the run reaches its live agents as cues (not only what they or the keeper say), and a keeper's message cues the engine. */
class WorkflowEventCuesToAgentTest {
    private suspend fun controller(workflow: String): MemoryLayerController {
        val store = rustMemoryStore()
        MemoryConsolidationQueue(store).enqueueSession(
            MemorySessionEnvelope(
                "s1", workflowRunId = workflow, userPrompt = "Fix the keystore signing for the release build.",
                parts = listOf(
                    MemorySessionPart(MemorySourceKind.AgentNote, "Agent", "The keystore password moved to the CI secrets; signing reads KEYSTORE_PASSWORD."),
                ),
                closedAtEpochMillis = 1L,
            ),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(workflow to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.drain()
        controller.setDefaultAttentionLevel(1f)
        return controller
    }

    private fun handle(agent: String) = ManagedSessionHandle(TaskRunId(agent), AgentProviderId("p"), ProviderRunId("run-$agent"))

    /**
     * A turn in which the agent says nothing: what is delivered with it is only what events drew. A progress line would cue on its
     * own words (its event type and text are cue words), whatever run the event under test belongs to.
     */
    private fun silent(h: ManagedSessionHandle) = AgentEvent.Message(h.providerRunId, "")

    private fun request(agent: String, workflow: String) = AgentTaskRequest(
        TaskRunId(agent), "Release", "", emptyList(),
        orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId(workflow)),
    )

    @Test
    fun aWorkflowEventCuesTheLiveAgentsOfItsRunAndArrivesWithTheirNextEventOnce(): Unit = runBlocking {
        val controller = controller("wf-keys")
        val h = handle("agent-1")
        controller.observer.onSessionStarted(h, request("agent-1", "wf-keys"))
        controller.cueAgentsOfRun(TaskFailed(WorkflowRunId("wf-keys"), TaskDefinitionId("sign"), "keystore signing failed", 5L))
        val sent = mutableListOf<String>()
        val reply: suspend (String) -> ProviderActionResult = { sent += it; ProviderActionResult.Accepted }
        controller.observer.onSessionEvent(h, silent(h), reply)
        assertTrue(sent.any { "#keystore" in it }, sent.toString())
        val before = sent.size
        controller.observer.onSessionEvent(h, silent(h), reply)
        assertEquals(before, sent.size, "a cloud the event drew is sent once")
    }

    @Test
    fun anEventOfAnotherRunCuesNothingHere(): Unit = runBlocking {
        val controller = controller("wf-keys")
        val h = handle("agent-2")
        controller.observer.onSessionStarted(h, request("agent-2", "wf-keys"))
        controller.cueAgentsOfRun(TaskFailed(WorkflowRunId("wf-other"), TaskDefinitionId("sign"), "keystore signing failed", 5L))
        val sent = mutableListOf<String>()
        controller.observer.onSessionEvent(h, silent(h), { sent += it; ProviderActionResult.Accepted })
        assertTrue(sent.isEmpty(), sent.toString())
        // The same event of its own run does.
        controller.cueAgentsOfRun(TaskFailed(WorkflowRunId("wf-keys"), TaskDefinitionId("sign"), "keystore signing failed", 5L))
        controller.observer.onSessionEvent(h, silent(h), { sent += it; ProviderActionResult.Accepted })
        assertTrue(sent.any { "#keystore" in it }, sent.toString())
    }

    @Test
    fun aKeeperMessageThatRecallsAMacroIsALaunchOnceAndNothingWithoutASink(): Unit = runBlocking {
        val ref = "proc:service:mcp-action:sha256:${"a".repeat(64)}@1"
        val run = WorkflowRunId("run-1")
        val seen = mutableListOf<Pair<String, String>>()
        val cues = EventHabitCues(readText = { { workflow, text -> seen += workflow to text; listOf(ref) } })
        cues.onKeeperMessage(run, "check the flaky test report", 7L)
        cues.onKeeperMessage(run, "check the flaky test report", 7L)
        assertEquals(listOf(run.value to "check the flaky test report", run.value to "check the flaky test report"), seen)
        assertEquals(listOf(HabitLaunch(run, "keeper", ref, 7L)), cues.takeLaunches())
        assertTrue(cues.take().isEmpty())
        // The same words said again later are a new message.
        cues.onKeeperMessage(run, "check the flaky test report", 9L)
        assertEquals(1, cues.takeLaunches().size)
        val off = EventHabitCues(readText = { null })
        off.onKeeperMessage(run, "check the flaky test report", 7L)
        assertTrue(off.takeLaunches().isEmpty())
        val blank = EventHabitCues(readText = { { _, _ -> listOf(ref) } })
        blank.onKeeperMessage(run, "  ", 7L)
        assertTrue(blank.takeLaunches().isEmpty())
    }
}

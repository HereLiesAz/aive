package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.memory.procedural.ActionBody
import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.ProcedureBankCatalog
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An agent's own MCP calls become a body in the sidecar and uses of a habit; an event can then recall that habit. */
class ActionHabitCaptureTest {
    private val request = AgentTaskRequest(
        taskRunId = TaskRunId("task"), objective = "Triage flaky tests", roleInstructions = "Be brief.", acceptanceCriteria = emptyList(),
        orchestrationContext = AgentOrchestrationContext(projectId = ProjectId("p"), workflowRunId = WorkflowRunId("run-1")),
    )
    private val handle = ManagedSessionHandle(TaskRunId("task"), AgentProviderId("p"), ProviderRunId("run"))

    private fun action(args: JsonObject, at: Long, gate: ActionGate = ActionGate.None) = ActionRecord(
        operation = "mcp:srv/search_issues", args = args, resultText = "two hits", isError = false,
        gate = gate, effectHint = false, startedAt = at, finishedAt = at + 1,
    )

    private class Fixture(val controller: MemoryLayerController, val procedures: ProcedureBankCatalog)

    private fun fixture(): Fixture {
        val banks = rustMemoryBanks(mapOf("run-1" to rustMemoryStore()))
        val lineage = MemoryLineage()
        val procedures = ProcedureBankCatalog(lineage)
        val controller = MemoryLayerController(
            banks = banks,
            procedureCatalog = procedures,
            lineage = lineage,
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        return Fixture(controller, procedures)
    }

    @Test
    fun eachCallIsOneUseAndTheSameCallSharesOneBody(): Unit = runBlocking {
        val (controller, procedures) = fixture().let { it.controller to it.procedures }
        controller.observer.onSessionStarted(handle, request)
        val args = buildJsonObject { put("query", "flaky test") }
        listOf(10L, 20L, 30L).forEach { at ->
            controller.observer.onSessionEvent(handle, AgentEvent.ActionPerformed(ProviderRunId("run"), action(args, at)))
        }
        val snapshot = procedures.own("run-1").read()
        assertEquals(1, snapshot.artifacts.size)
        assertEquals(3, snapshot.traces.size)
        val habit = controller.formedHabits("run-1").single()
        assertEquals(ActionHabits.operationOf(snapshot.artifacts.single().digest), habit.operation)
        assertEquals(3, habit.uses)
        assertEquals(3, habit.usesSinceDecline)
        assertEquals(args, controller.actionBody("run-1", snapshot.artifacts.single().digest)?.args)
        // The same event twice is one use: the receipt is keyed by the call.
        controller.observer.onSessionEvent(handle, AgentEvent.ActionPerformed(ProviderRunId("run"), action(args, 30L)))
        assertEquals(3, procedures.own("run-1").read().traces.size)
    }

    @Test
    fun aCallAnEventFillsIsWrittenOnlyWhenItIsProposed(): Unit = runBlocking {
        val (controller, procedures) = fixture().let { it.controller to it.procedures }
        val saved = MemoryRuntimeBridge.replayLedger
        MemoryRuntimeBridge.replayLedger = HabitReplayLedger()
        try {
            controller.observer.onSessionStarted(handle, request)
            listOf("LoginSpec", "CartSpec", "SearchSpec").forEachIndexed { i, spec ->
                val args = buildJsonObject { put("query", "flaky test"); put("spec", spec) }
                controller.observer.onSessionEvent(handle, AgentEvent.ActionPerformed(ProviderRunId("run"), action(args, 10L * (i + 1))))
            }
            val failed = TaskFailed(WorkflowRunId("run-1"), TaskDefinitionId("build"), "flaky test in PaymentSpec", 99L)
            val filled = controller.eventHabitRefs(failed)
            assertEquals(3, procedures.own("run-1").read().artifacts.size, "a recall writes nothing")
            val ref = filled.single()
            val address = ActionHabits.addressOf(ref.removePrefix("proc:").substringBeforeLast('@'))!!
            assertNotNull(controller.actionBody("run-1", address), "what was recalled can be shown")
            assertIs<HabitInvocation.Result.Proposed>(controller.habitRefTask("run-1", ref, "habit"))
            assertNotNull(procedures.own("run-1").artifact(address), "what was proposed can be run after a restart")
        } finally {
            MemoryRuntimeBridge.replayLedger = saved
        }
    }

    @Test
    fun aCallWhoseArgumentsLookLikeASecretLeavesABodyAndAUse(): Unit = runBlocking {
        val (controller, procedures) = fixture().let { it.controller to it.procedures }
        controller.observer.onSessionStarted(handle, request)
        controller.observer.onSessionEvent(
            handle, AgentEvent.ActionPerformed(ProviderRunId("run"), action(buildJsonObject { put("api_key", "abc") }, 10L)),
        )
        val snapshot = procedures.own("run-1").read()
        assertEquals(1, snapshot.traces.size)
        val body = assertNotNull(controller.actionBody("run-1", snapshot.artifacts.single().digest))
        assertEquals(buildJsonObject { put("api_key", "abc") }, body.args)
    }

    @Test
    fun anEventThatSaysWhatTheCallWasAboutRecallsTheHabitOnceItIsEligible(): Unit = runBlocking {
        val (controller, _) = fixture().let { it.controller to it.procedures }
        val saved = MemoryRuntimeBridge.replayLedger
        MemoryRuntimeBridge.replayLedger = HabitReplayLedger()
        try {
            controller.observer.onSessionStarted(handle, request)
            val args = buildJsonObject { put("query", "flaky test") }
            val failed = TaskFailed(WorkflowRunId("run-1"), TaskDefinitionId("build"), "CI report: flaky test in LoginSpec", 99L)
            listOf(10L, 20L).forEach { at ->
                controller.observer.onSessionEvent(handle, AgentEvent.ActionPerformed(ProviderRunId("run"), action(args, at)))
            }
            assertTrue(controller.eventHabitRefs(failed).isEmpty(), "two uses are not a habit yet")
            controller.observer.onSessionEvent(handle, AgentEvent.ActionPerformed(ProviderRunId("run"), action(args, 30L)))
            val refs = controller.eventHabitRefs(failed)
            val habit = controller.formedHabits("run-1").single()
            assertEquals(listOf("proc:${habit.operation}@1"), refs)
            val body = controller.actionBody("run-1", ActionHabits.addressOf(habit.operation)!!)
            assertNotNull(body)
            assertTrue(controller.eventHabitRefs(TaskFailed(WorkflowRunId("run-1"), TaskDefinitionId("build"), "build broke", 100L)).isEmpty())
            assertEquals(false, ActionHabits.needsApproval(habit))
            assertEquals(args, (body as ActionBody).args)
        } finally {
            MemoryRuntimeBridge.replayLedger = saved
        }
    }
}

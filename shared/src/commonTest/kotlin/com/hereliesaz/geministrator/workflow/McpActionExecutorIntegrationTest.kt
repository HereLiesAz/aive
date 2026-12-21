package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.mcp.McpToolOffer
import com.hereliesaz.geministrator.mcp.McpToolOutcome
import com.hereliesaz.geministrator.mcp.McpToolSource
import com.hereliesaz.geministrator.mcp.McpToolbox
import com.hereliesaz.geministrator.memory.procedural.ActionBody
import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import com.hereliesaz.geministrator.memory.procedural.actionBodyOf
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Replaying an action habit: the recorded call, its arguments, no model, and the MCP host's own consent. */
class McpActionExecutorIntegrationTest {
    private val args = buildJsonObject { put("query", "flaky test"); put("limit", 5) }
    private val recorded = ActionRecord(
        operation = ActionRecord.operationOf("srv", "search_issues"), args = args, resultText = "old", isError = false,
        gate = ActionGate.None, effectHint = false, startedAt = 1L, finishedAt = 2L,
    )
    private val body = actionBodyOf(recorded)!!

    private class Toolbox(
        override val offers: List<McpToolOffer>,
        private val answer: (JsonObject) -> McpToolOutcome,
    ) : McpToolbox {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        override suspend fun call(offerName: String, arguments: JsonObject): McpToolOutcome {
            calls += offerName to arguments
            return answer(arguments)
        }
    }

    private fun offer(server: String = "srv", tool: String = "search_issues") = McpToolOffer(
        name = "m1_$tool", description = "d", inputSchema = JsonObject(emptyMap()), serverId = server, serverName = "S", toolName = tool,
    )

    private fun outcome(text: String, error: Boolean = false) = McpToolOutcome("m1_search_issues", "srv", "S", "search_issues", text, error)

    private fun integration(toolbox: Toolbox?, found: ActionBody? = body) = McpActionExecutorIntegration(
        source = { toolbox?.let { box -> McpToolSource { box } } },
        body = { _, _ -> found },
    )

    private fun context(address: String?): TaskExecutorContext {
        val executor = com.hereliesaz.geministrator.domain.TaskExecutor.ExternalService(ActionHabits.SERVICE, address)
        val task = TaskDefinition(TaskDefinitionId("t"), "Habit: x", "x", roleId = null, executor = executor)
        val definition = WorkflowDefinition(id = WorkflowDefinitionId("h"), name = "H", tasks = listOf(task), testDesignPolicy = TestDesignPolicy.None)
        val project = Project(ProjectId("p"), "P", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
        val taskRun = TaskRun(id = TaskRunId("tr"), taskDefinitionId = task.id, status = TaskRunStatus.Ready, assignedRoleId = null, executor = executor)
        val run = WorkflowRun(
            id = WorkflowRunId("r"), projectId = project.id, workflowDefinitionId = definition.id, objective = "o",
            status = WorkflowRunStatus.Running, taskRuns = mapOf(task.id to taskRun), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
        )
        return TaskExecutorContext(project, definition, run, task, taskRun, executor, 5L)
    }

    @Test
    fun itAnswersOnlyTheReplayServiceAndNeverRetriesByItself() {
        val i = integration(null)
        assertTrue(i.supports(com.hereliesaz.geministrator.domain.TaskExecutor.ExternalService(ActionHabits.SERVICE, "sha256:x")))
        assertTrue(!i.supports(com.hereliesaz.geministrator.domain.TaskExecutor.ExternalService("slack", "post")))
        assertTrue(!i.retryDispatchFailures)
    }

    @Test
    fun itCallsTheRecordedToolWithTheRecordedArgumentsAndNoModel(): Unit = runBlocking {
        val box = Toolbox(listOf(offer())) { outcome("found 3") }
        val done = integration(box).dispatch(context(body.address()))
        assertEquals(TaskRunStatus.Completed, done.status)
        assertEquals(listOf("m1_search_issues" to args), box.calls)
        assertTrue("found 3" in done.artifacts.single().textContent.orEmpty())
        assertEquals(ActionHabits.SERVICE, done.artifacts.single().metadata["source"])
    }

    @Test
    fun aServerOrToolThatIsNoLongerOfferedFailsTheStepAndCallsNothing(): Unit = runBlocking {
        val box = Toolbox(listOf(offer(server = "other"))) { outcome("x") }
        val done = integration(box).dispatch(context(body.address()))
        assertEquals(TaskRunStatus.Failed, done.status)
        assertTrue(box.calls.isEmpty())
        assertEquals(TaskRunStatus.Failed, integration(null).dispatch(context(body.address())).status)
    }

    @Test
    fun aRefusalOrAFailedCallIsAFailedStepNeverACompletedOne(): Unit = runBlocking {
        val refused = Toolbox(listOf(offer())) { outcome("The user did not allow tools from S in this run.", error = true) }
        val done = integration(refused).dispatch(context(body.address()))
        assertEquals(TaskRunStatus.Failed, done.status)
        assertTrue("did not allow" in done.progressMessage.orEmpty())
    }

    @Test
    fun aMissingBodyOrAnUnnamedStepFailsBeforeAnyCall(): Unit = runBlocking {
        val box = Toolbox(listOf(offer())) { outcome("x") }
        assertEquals(TaskRunStatus.Failed, integration(box, found = null).dispatch(context(body.address())).status)
        assertEquals(TaskRunStatus.Failed, integration(box).dispatch(context(null)).status)
        assertTrue(box.calls.isEmpty())
    }

    @Test
    fun aRestartInTheMiddleIsReportedNotRepeated(): Unit = runBlocking {
        val box = Toolbox(listOf(offer())) { outcome("x") }
        assertEquals(TaskRunStatus.Failed, integration(box).reconcile(context(body.address())).status)
        assertTrue(box.calls.isEmpty())
    }

    @Test
    fun aCallInterruptedAfterItBeganIsNeverSentAgainAndReconcilesAsUncertain(): Unit = runBlocking {
        val journal = McpActionAttemptJournal.InMemory()
        fun make(box: Toolbox) = McpActionExecutorIntegration(
            source = { McpToolSource { box } }, body = { _, _ -> body }, attempts = journal,
        )
        val first = Toolbox(listOf(offer())) { outcome("x") }
        assertEquals(TaskRunStatus.Completed, make(first).dispatch(context(body.address())).status)
        // The app restarted before the result was saved: the same task run and attempt is dispatched again.
        val second = Toolbox(listOf(offer())) { outcome("x") }
        val again = make(second).dispatch(context(body.address()))
        assertEquals(TaskRunStatus.Running, again.status)
        assertTrue(second.calls.isEmpty())
        assertEquals(TaskRunStatus.Failed, make(second).reconcile(context(body.address())).status)
    }

    @Test
    fun theAttemptIsRecordedBeforeTheServerIsContacted(): Unit = runBlocking {
        val journal = McpActionAttemptJournal.InMemory()
        var recordedWhenCalled = false
        val box = Toolbox(listOf(offer())) { recordedWhenCalled = !journal.begin("tr#1"); outcome("x") }
        McpActionExecutorIntegration(source = { McpToolSource { box } }, body = { _, _ -> body }, attempts = journal)
            .dispatch(context(body.address()))
        assertTrue(recordedWhenCalled)
    }

    @Test
    fun theScriptSandboxsOwnCallMakesNoReplayableBody() {
        val sandbox = ActionRecord(
            operation = ActionRecord.operationOf("aive-script-sandbox", "run_script"), args = args, resultText = "r", isError = false,
            gate = ActionGate.None, effectHint = false, startedAt = 1L, finishedAt = 2L,
        )
        assertEquals(null, actionBodyOf(sandbox))
    }
}

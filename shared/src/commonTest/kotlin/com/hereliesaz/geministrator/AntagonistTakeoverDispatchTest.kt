package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.queen.grantTakeover
import com.hereliesaz.geministrator.workflow.AgentProviderRegistry
import com.hereliesaz.geministrator.workflow.ProviderBackedManagedSessionGateway
import com.hereliesaz.geministrator.workflow.WorkflowEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The engine hands a role's unstarted work to the Antagonist after a takeover, and only that work. */
class AntagonistTakeoverDispatchTest {
    private val host = RoleDefinition(RoleDefinitionId("host"), "Host", "d", "HOST-INSTRUCTIONS")
    private val other = RoleDefinition(RoleDefinitionId("other"), "Other", "d", "OTHER-INSTRUCTIONS")
    private val antagonist = BuiltInRoles.Antagonist
    private val roles = listOf(host, other, antagonist)

    private fun task(id: String, role: RoleDefinition) = TaskDefinition(
        id = TaskDefinitionId(id), name = id, objective = "o", roleId = role.id, executor = TaskExecutor.RoleAgent(role.id),
    )

    @Test
    fun theTakenRolesUnstartedWorkIsActedByTheAntagonistAndNothingElseChanges() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = CapturingProvider()
        try {
            val engine = WorkflowEngine(
                ProviderBackedManagedSessionGateway(AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings()), scope), roles,
            )
            val project = Project(ProjectId("p"), "P", createdAtEpochMillis = 0, updatedAtEpochMillis = 0)
            val hostTask = task("host-task", host)
            val otherTask = task("other-task", other)
            val definition = WorkflowDefinition(WorkflowDefinitionId("d"), "hive", tasks = listOf(hostTask, otherTask))
            val ready = listOf(hostTask, otherTask).associate {
                it.id to TaskRun(TaskRunId("r-${it.id.value}"), it.id, TaskRunStatus.Ready, assignedRoleId = it.roleId)
            }
            val base = WorkflowRun(
                WorkflowRunId("w"), ProjectId("p"), WorkflowDefinitionId("d"), "o", WorkflowRunStatus.Running, ready,
                createdAtEpochMillis = 0, updatedAtEpochMillis = 0, roleSnapshot = roles,
            )
            val taken = requireNotNull(grantTakeover(base, host, TakeoverApprover.Queen, "plea", 1))
            val result = engine.dispatchReadyTasks(project, definition, taken, nowEpochMillis = 2)
            val byTask = provider.requests.associateBy { it.taskRunId.value }
            assertTrue(antagonist.instructions.take(40) in byTask.getValue("r-host-task").roleInstructions)
            assertFalse("HOST-INSTRUCTIONS" in byTask.getValue("r-host-task").roleInstructions)
            assertTrue("OTHER-INSTRUCTIONS" in byTask.getValue("r-other-task").roleInstructions)
            // The task run carries the Antagonist's own id (it stays the Antagonist); the other creature's is unchanged; each started once.
            assertEquals(antagonist.id, result.run.taskRuns.getValue(hostTask.id).assignedRoleId)
            assertEquals(other.id, result.run.taskRuns.getValue(otherTask.id).assignedRoleId)
            assertEquals(2, provider.requests.size)
            // The engine holds the Antagonist to its own budget plus what the role had left: 400 of 1000 spent leaves 600.
            val budgeted = requireNotNull(grantTakeover(
                base.copy(taskRuns = base.taskRuns + (TaskDefinitionId("spent") to TaskRun(
                    TaskRunId("r-spent"), TaskDefinitionId("spent"), TaskRunStatus.Completed, assignedRoleId = host.id,
                    usage = com.hereliesaz.geministrator.domain.TaskUsage(inputTokens = 400),
                ))),
                host.copy(tokenBudget = 1_000), TakeoverApprover.Queen, "plea", 1,
            ))
            assertEquals(antagonist.effectiveTokenBudget()!! + 600L, engine.roleTokenBudget(budgeted, antagonist.id))
            assertEquals(antagonist.effectiveTokenBudget(), engine.roleTokenBudget(base, antagonist.id)) // its own, without a takeover
            assertFalse(engine.roleBudgetSpent(budgeted, antagonist.id))
            // The taken role's own running work, spending after the grant, comes out of the same total: 200 more on its side is
            // 200 less on the Antagonist's, so the two never spend more than the role's remainder plus the Antagonist's own.
            val hostMore = budgeted.copy(taskRuns = budgeted.taskRuns + (TaskDefinitionId("still-running") to TaskRun(
                TaskRunId("r-still"), TaskDefinitionId("still-running"), TaskRunStatus.Running, assignedRoleId = host.id,
                usage = com.hereliesaz.geministrator.domain.TaskUsage(inputTokens = 200),
            )))
            assertEquals(antagonist.effectiveTokenBudget()!! + 600L - 200L, engine.roleTokenBudget(hostMore, antagonist.id))
            // A spent ceiling parks the taken work under the Antagonist, and nothing else.
            val spentCeiling = budgeted.copy(taskRuns = budgeted.taskRuns + (TaskDefinitionId("antagonist-spent") to TaskRun(
                TaskRunId("r-antagonist-spent"), TaskDefinitionId("antagonist-spent"), TaskRunStatus.Completed, assignedRoleId = antagonist.id,
                usage = com.hereliesaz.geministrator.domain.TaskUsage(inputTokens = requireNotNull(budgeted.takeovers.single().antagonistTokenCeiling)),
            )))
            provider.requests.clear()
            val parked = engine.dispatchReadyTasks(project, definition, spentCeiling, nowEpochMillis = 2)
            assertEquals(TaskRunStatus.Blocked, parked.run.taskRuns.getValue(hostTask.id).status)
            assertEquals(antagonist.id, parked.run.taskRuns.getValue(hostTask.id).assignedRoleId)
            assertEquals(listOf("r-other-task"), provider.requests.map { it.taskRunId.value })
            // Without a takeover, the host acts as itself.
            provider.requests.clear()
            engine.dispatchReadyTasks(project, definition, base, nowEpochMillis = 2)
            assertTrue("HOST-INSTRUCTIONS" in provider.requests.first { it.taskRunId.value == "r-host-task" }.roleInstructions)
        } finally {
            scope.cancel()
        }
    }
}

private class CapturingProvider : AgentProvider {
    override val id = AgentProviderId("fake")
    val requests = mutableListOf<AgentTaskRequest>()
    override suspend fun capabilities() = AgentCapabilities(supported = AgentCapability.entries.toSet())
    override suspend fun start(request: AgentTaskRequest): AgentRunHandle {
        requests += request
        return AgentRunHandle(ProviderRunId("fake-${requests.size}"))
    }
    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = emptyFlow()
    override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted
    override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted
    override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
}

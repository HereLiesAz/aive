package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.ApprovalGateStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ApplicationRuntimePlanRejectionTest {
    @Test
    fun rejectingProviderPlanCancelsSessionAndAppliesPlanRejectedPolicy() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val provider = RejectablePlanProvider()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = ApplicationRuntime.create(
                providers = listOf(provider),
                scope = scope,
                persistence = persistence,
            )
            runtime.launchStarterWorkflow(
                projectName = "Plan rejection",
                objective = "Reject the first implementation plan",
                repository = com.hereliesaz.geministrator.domain.RepositoryRef("test", "project"),
            )

            val implementationId = TaskDefinitionId("implementation")
            // The tests written before the code are held for a person's yes too (the keeper's ruling); say it so the implementation is reached.
            val preCodeId = TaskDefinitionId("implementation--pre-code-tests")
            var preCodeApproved = false
            withTimeout(12_000L) {
                while (true) {
                    val live = runtime.state.value as? ApplicationRuntimeState.Live
                    if (!preCodeApproved && live?.presentation?.run?.taskRuns?.get(preCodeId)?.status == TaskRunStatus.AwaitingApproval) {
                        runtime.approveTask(preCodeId)
                        preCodeApproved = true
                    }
                    if (live?.presentation?.run?.taskRuns?.get(implementationId)?.status == TaskRunStatus.AwaitingApproval) {
                        break
                    }
                    delay(25L)
                }
            }

            val before = assertIs<ApplicationRuntimeState.Live>(runtime.state.value)
            val beforeTask = before.presentation.run.taskRuns.getValue(implementationId)
            val rejectedProviderRun = beforeTask.providerRunId
            runtime.rejectPlan(implementationId)

            val after = assertIs<ApplicationRuntimeState.Live>(runtime.state.value)
            val afterTask = after.presentation.run.taskRuns.getValue(implementationId)
            val gateId = ApprovalGateId(
                "plan:${after.presentation.run.id.value}:implementation:${beforeTask.attempt}",
            )
            assertEquals(1, provider.cancelCalls)
            assertEquals(ApprovalGateStatus.Rejected, persistence.approvalGates.get(gateId)?.status)
            assertNotEquals(TaskRunStatus.AwaitingApproval, afterTask.status)
            assertTrue(afterTask.attempt > beforeTask.attempt || afterTask.status == TaskRunStatus.Escalated)
            assertTrue(afterTask.providerRunId != rejectedProviderRun || afterTask.status == TaskRunStatus.Escalated)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun negotiatedRevisionIsRefusedByTheGateAndNothingIsApplied() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = ApplicationRuntime.create(providers = listOf(RejectablePlanProvider()), scope = scope, persistence = persistence)
            runtime.launchStarterWorkflow(
                projectName = "Negotiation",
                objective = "Negotiate a revision",
                repository = com.hereliesaz.geministrator.domain.RepositoryRef("test", "project"),
            )
            withTimeout(12_000L) { while (runtime.state.value !is ApplicationRuntimeState.Live) delay(25L) }
            val stepsBefore = (runtime.state.value as ApplicationRuntimeState.Live).presentation.run.taskRuns.keys

            var asked = 0
            // A proposal written against another version of the swarm is rejected by the gate every round; the loop is bounded.
            val stale = runtime.negotiateRunRevision(maxRounds = 2) { base, _, _ ->
                asked++
                com.hereliesaz.geministrator.workflow.WorkflowRevisionProposal("stale", base, "why", "test")
            }
            assertTrue(stale != null && stale.contains("No acceptable revision"))
            assertEquals(2, asked)

            // A proposer with nothing to offer ends the loop at once.
            assertTrue(runtime.negotiateRunRevision { _, _, _ -> null } != null)

            val stepsAfter = (runtime.state.value as ApplicationRuntimeState.Live).presentation.run.taskRuns.keys
            assertEquals(stepsBefore, stepsAfter)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun liveRuntime(scope: CoroutineScope): ApplicationRuntime {
        val runtime = ApplicationRuntime.create(providers = listOf(RejectablePlanProvider()), scope = scope, persistence = InMemoryWorkflowPersistence())
        runtime.launchStarterWorkflow(
            projectName = "Negotiation",
            objective = "Negotiate a revision",
            repository = com.hereliesaz.geministrator.domain.RepositoryRef("test", "project"),
        )
        // The run takes steps once it has started (Running, or AwaitingHuman while a step waits for the keeper), not while it is only Created.
        withTimeout(12_000L) {
            while ((runtime.state.value as? ApplicationRuntimeState.Live)?.presentation?.run?.status
                ?.let { it == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Running || it == com.hereliesaz.geministrator.domain.WorkflowRunStatus.AwaitingHuman } != true) delay(25L)
        }
        return runtime
    }

    @Test
    fun anAcceptedNegotiatedRevisionAddsTheStepToTheRun() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = liveRuntime(scope)
            val added = TaskDefinitionId("added-by-negotiation")
            val result = runtime.negotiateRunRevision { base, hash, _ ->
                val last = base.tasks.last()
                // A step added to a swarm is done by a creature (RunAmend refuses any other executor), so it is made from a creature's step.
                val creatureStep = base.tasks.last { it.executor is com.hereliesaz.geministrator.domain.TaskExecutor.RoleAgent }
                val step = creatureStep.copy(
                    id = added, name = "Added", dependsOn = setOf(last.id), contract = null,
                    approvalPolicy = com.hereliesaz.geministrator.domain.ApprovalPolicy.None,
                    verificationPolicy = com.hereliesaz.geministrator.domain.VerificationPolicy.None,
                )
                com.hereliesaz.geministrator.workflow.WorkflowRevisionProposal(hash, base.copy(tasks = base.tasks + step), "why", "test")
            }
            assertEquals(null, result)
            val live = assertIs<ApplicationRuntimeState.Live>(runtime.state.value)
            assertTrue(added in live.presentation.run.taskRuns.keys)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun amendRunFromPlanStillRefusesAsBeforeAfterTheSharedBuilder() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = liveRuntime(scope)
            val none = com.hereliesaz.geministrator.orchestration.OrchestrationPlan(emptyList())
            val notApproved = com.hereliesaz.geministrator.orchestration.PlanReviewOutcome(none, emptyList(), problem = "no")
            assertEquals("The plan was not approved by its review.", runtime.amendRunFromPlan(none, notApproved))
            val approved = com.hereliesaz.geministrator.orchestration.PlanReviewOutcome(
                none, listOf(com.hereliesaz.geministrator.orchestration.PlanReviewRound(none, com.hereliesaz.geministrator.orchestration.PlanVerdict.Approve("ok"))),
            )
            assertEquals("The plan adds no steps.", runtime.amendRunFromPlan(none, approved))
            // A step staffed by a role that is not there goes through the shared builder and is refused with a reason, nothing applied.
            val unknown = com.hereliesaz.geministrator.orchestration.OrchestrationPlan(listOf(
                com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep("ghost", "Ghost", "Do it", "no-such-role"),
            ))
            val reason = runtime.amendRunFromPlan(unknown, approved)
            assertTrue(reason != null)
            assertTrue("ghost" !in (runtime.state.value as ApplicationRuntimeState.Live).presentation.run.taskRuns.keys.map { it.value })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aProposedStepRunsNothingUntilTheKeeperApprovesAndDeclineChangesNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = liveRuntime(scope)
            val live = assertIs<ApplicationRuntimeState.Live>(runtime.state.value)
            val before = live.presentation.run.taskRuns.keys
            val role = runtime.persistence.roles.all().first { it.enabled && it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent }
            val box = runtime.providerRegistry.delegationProposals
            val parsed = com.hereliesaz.geministrator.workflow.ParsedDelegation("${role.id.value}", "Proposed check", "Look it over.")
            assertTrue(box.submit("project", live.presentation.run.id.value, "someone-else", parsed))
            val id = box.pending.value.single().id
            // Submitted is only text: the run has exactly the steps it had.
            assertEquals(before, (runtime.state.value as ApplicationRuntimeState.Live).presentation.run.taskRuns.keys)
            // Declining forgets it and changes nothing.
            runtime.declineDelegation(id)
            assertTrue(box.pending.value.isEmpty())
            assertEquals(before, (runtime.state.value as ApplicationRuntimeState.Live).presentation.run.taskRuns.keys)
            // A proposal for another run cannot be approved into this one.
            assertTrue(box.submit("project", "some-other-run", "someone-else", parsed))
            val stray = box.pending.value.single().id
            assertTrue(runtime.approveDelegation(stray) != null)
            assertEquals(before, (runtime.state.value as ApplicationRuntimeState.Live).presentation.run.taskRuns.keys)
            box.clear()
            // Approving adds exactly one new step.
            assertTrue(box.submit("project", live.presentation.run.id.value, "someone-else", parsed))
            assertEquals(null, runtime.approveDelegation(box.pending.value.single().id))
            val after = (runtime.state.value as ApplicationRuntimeState.Live).presentation.run.taskRuns.keys
            assertEquals(1, (after - before).size)
            assertTrue(box.pending.value.isEmpty())
            // One found to use its proposer's work waits for that step without the keeper adding the link.
            val proposer = before.first()
            assertTrue(box.submit("project", live.presentation.run.id.value, "someone-else", parsed.copy(title = "Second check"), proposer.value))
            assertEquals(null, runtime.approveDelegation(box.pending.value.single().id))
            val definition = (runtime.state.value as ApplicationRuntimeState.Live).presentation.definition
            assertEquals(setOf(proposer), definition.tasks.last().dependsOn)
        } finally {
            scope.cancel()
        }
    }
}

private class RejectablePlanProvider : AgentProvider {
    override val id = AgentProviderId("rejectable-plan-provider")
    private val approvalRequired = mutableSetOf<ProviderRunId>()
    private var runCount = 0
    var cancelCalls = 0

    override suspend fun capabilities() = AgentCapabilities(
        supported = setOf(
            AgentCapability.RepositoryRead,
            AgentCapability.RepositoryWrite,
            AgentCapability.TestAuthoring,
            AgentCapability.Testing,
        ),
    )

    override suspend fun start(request: AgentTaskRequest): AgentRunHandle {
        runCount += 1
        val runId = ProviderRunId("rejectable-run-$runCount")
        if (request.requirePlanApproval) approvalRequired += runId
        return AgentRunHandle(runId)
    }

    private val approved = MutableStateFlow(emptySet<ProviderRunId>())

    // A plan waits for its yes and then finishes, as a real provider's run does; a rejected plan is cancelled and never finishes.
    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = flow {
        if (runId in approvalRequired) {
            emit(AgentEvent.PlanGenerated(runId, "1. Inspect\n2. Implement"))
            approved.first { runId in it }
        }
        emit(AgentEvent.Completed(runId))
    }

    override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted

    override suspend fun approvePlan(runId: ProviderRunId): ProviderActionResult {
        approved.value = approved.value + runId
        return ProviderActionResult.Accepted
    }

    override suspend fun cancel(runId: ProviderRunId): ProviderActionResult {
        cancelCalls += 1
        approvalRequired -= runId
        return ProviderActionResult.Accepted
    }
}

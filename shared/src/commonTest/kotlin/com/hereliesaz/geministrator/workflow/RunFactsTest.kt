package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.SpendCapKind
import com.hereliesaz.geministrator.domain.TaskClock
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowGlobalPause
import com.hereliesaz.geministrator.domain.WorkflowGlobalPauseKind
import com.hereliesaz.geministrator.domain.WorkflowKeeperPause
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.WorkflowSpendPause
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The facts the run machine reads each cycle (docs/RUST-ENGINE-RUNLOOP.md, default 41 (d)), gathered by plain reads. */
class RunFactsTest {
    private val engineer = BuiltInRoles.ImplementationEngineer
    private val a = TaskDefinitionId("a")
    private val b = TaskDefinitionId("b")
    private val executor = TaskExecutor.RoleAgent(engineer.id)
    private val definition = WorkflowDefinition(
        id = WorkflowDefinitionId("facts"),
        name = "Facts",
        tasks = listOf(
            TaskDefinition(id = a, name = "a", objective = "A", roleId = engineer.id, executor = executor),
            TaskDefinition(id = b, name = "b", objective = "B", roleId = engineer.id, executor = executor, dependsOn = setOf(a)),
        ),
        testDesignPolicy = TestDesignPolicy.None,
    )
    private val handle = ManagedSessionHandle(TaskRunId("tr-a"), AgentProviderId("provider"), ProviderRunId("run-a"))

    private fun taskRun(id: TaskDefinitionId, status: TaskRunStatus, clock: TaskClock? = null) = TaskRun(
        id = TaskRunId("tr-${id.value}"),
        taskDefinitionId = id,
        status = status,
        assignedRoleId = engineer.id,
        executor = executor,
        clock = clock,
    )

    private fun run(vararg runs: TaskRun) = WorkflowRun(
        id = WorkflowRunId("run"),
        projectId = ProjectId("project"),
        workflowDefinitionId = definition.id,
        objective = "Facts",
        status = WorkflowRunStatus.Running,
        taskRuns = runs.associateBy { it.taskDefinitionId },
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    @Test
    fun theFlagsAreThePauseAndTheSpendStop() {
        val running = run(taskRun(a, TaskRunStatus.Running))
        assertEquals(RunInput.Flags(paused = false, spendStopped = false), runFlagsInput(running))
        assertEquals(RunInput.Flags(paused = true, spendStopped = false), runFlagsInput(running.copy(keeperPause = WorkflowKeeperPause(5L))))
        val capped = WorkflowSpendPause(SpendCapKind.RunCost, "cap", 1.0, 1.0, emptyList(), 0)
        assertEquals(RunInput.Flags(paused = false, spendStopped = true), runFlagsInput(running.copy(spendPause = capped)))
    }

    @Test
    fun dollarsCrossAsWholeMicroDollarsAndUnpricedSpendCountsUntilTheKeeperAcceptsIt() {
        assertEquals(1_500_000L, usdMicros(1.5))
        assertEquals(10L, usdMicros(0.00001))
        val spent = taskRun(a, TaskRunStatus.Running).copy(
            usage = com.hereliesaz.geministrator.domain.TaskUsage(inputTokens = 10, outputTokens = 5, costUsd = 0.25, costUnknown = true),
        )
        val withCost = run(spent)
        val caps = SpendCaps(runCostCapUsd = 2.0, hourlySpendCapUsd = 3.0)
        val fact = runSpendingInput(withCost, caps, HourlySpend(knownUsd = 1.0, unpricedUsage = true))
        assertEquals(RunInput.Spending(2_000_000L, 3_000_000L, 250_000L, runUnpriced = true, hourlyKnownMicros = 1_000_000L, hourlyUnpriced = true), fact)
        val accepted = runSpendingInput(withCost.copy(unpricedCostAccepted = true), caps, HourlySpend(1.0, true))
        assertEquals(false, accepted.runUnpriced)
        assertEquals(false, accepted.hourlyUnpriced)
        val noHour = runSpendingInput(withCost, SpendCaps(runCostCapUsd = 2.0), hourly = null)
        assertNull(noHour.hourlyCapMicros)
        assertEquals(0L, noHour.hourlyKnownMicros)
    }

    @Test
    fun aWorkingCreatureWithNoClockForThisAttemptBringsTheQueensAllowanceAndOneWithAClockDoesNot() {
        val clock = TaskClock(attempt = 1, startedAtEpochMillis = 1L, autoMillis = 9L, autoHardMillis = 18L, lastSeenEpochMillis = 1L, progressAtEpochMillis = 1L)
        val live = run(taskRun(a, TaskRunStatus.Running), taskRun(b, TaskRunStatus.Running, clock))
        var asked = 0
        val inputs = runClockInputs(definition, live, progressAt = { if (it == a) 77L else null }, allowance = { _, _ ->
            asked += 1
            Allowance(60_000L, 120_000L, Basis.Baseline)
        })
        assertEquals(1, asked)
        assertEquals(
            listOf(
                RunInput.Clock(a, progressAt = 77L, autoMillis = 60_000L, autoHardMillis = 120_000L, awaits = false),
                RunInput.Clock(b, progressAt = null, autoMillis = 0L, autoHardMillis = 0L, awaits = false),
            ),
            inputs,
        )
    }

    @Test
    fun aCreatureWaitingOnTheKeeperAwaitsAndOneNotWorkingGetsNoClock() {
        val live = run(taskRun(a, TaskRunStatus.AwaitingApproval).copy(attempt = 1), taskRun(b, TaskRunStatus.Ready))
        assertTrue(runClockInputs(definition, live, { null }, { _, _ -> Allowance.None }).isEmpty(), "AwaitingApproval is not a working status")
        val verifying = run(taskRun(a, TaskRunStatus.Verifying).copy(keeperQuestion = "Which one?"))
        val inputs = runClockInputs(definition, verifying, { null }, { _, _ -> Allowance.None })
        assertEquals(1, inputs.size)
        assertEquals(verifying.taskRuns.getValue(a).let { com.hereliesaz.geministrator.creatureNeedsYou(it) }, inputs.single().awaits)
        // A run the Nanny froze counts for nobody, whatever its creatures are doing.
        val freeze = WorkflowGlobalPause(
            kind = WorkflowGlobalPauseKind.HallMonitorReview, reason = "Nanny report passed.",
            reportArtifactId = ArtifactId("report"), antagonistReviewArtifactId = ArtifactId("review"),
            orchestratorGateId = ApprovalGateId("o"), humanGateId = ApprovalGateId("h"),
            taskSnapshots = emptyList(), pausedAtEpochMillis = 0,
        )
        val frozen = run(taskRun(a, TaskRunStatus.Running)).copy(globalPause = freeze)
        assertTrue(runClockInputs(definition, frozen, { null }, { _, _ -> Allowance.None }).single().awaits)
    }

    @Test
    fun theBudgetOfEachRoleATaskCountsAgainstCrossesAndAClearedBudgetIsNull() {
        val gateway = ReportingGateway()
        val engine = WorkflowEngine(gateway, BuiltInRoles.all)
        val live = run(taskRun(a, TaskRunStatus.Running), taskRun(b, TaskRunStatus.Blocked))
        val inputs = runBudgetInputs(engine, definition, live)
        assertEquals(1, inputs.size)
        assertEquals(engineer.id.value, inputs.single().roleId)
        assertEquals(engine.roleTokenBudget(live, engineer.id), inputs.single().budget)
        assertEquals(emptyMap(), runBudgetsOf(listOf(RunInput.RoleBudget("r", null))))
        assertEquals(mapOf("r" to 9L), runBudgetsOf(listOf(RunInput.RoleBudget("r", 9L), RunInput.RoleBudget("s", null))))
    }

    @Test
    fun theAntagonistsOwnBudgetCrossesNotTheTotalTheMachineMakesOfIt() {
        val roles = BuiltInRoles.all.map { if (it.id == BuiltInRoles.Antagonist.id) it.copy(tokenBudget = 100L) else it }
        val engine = WorkflowEngine(ReportingGateway(), roles)
        val taken = run(taskRun(a, TaskRunStatus.Ready)).copy(
            takeovers = listOf(
                com.hereliesaz.geministrator.domain.RoleTakeover(
                    engineer.id, com.hereliesaz.geministrator.domain.TakeoverApprover.Queen, "p", 1, antagonistTokenCeiling = 500L,
                ),
            ),
        )
        assertEquals(500L, engine.roleTokenBudget(taken, BuiltInRoles.Antagonist.id))
        val sent = runBudgetInputs(engine, definition, taken).single { it.roleId == BuiltInRoles.Antagonist.id.value }
        assertEquals(100L, sent.budget)
    }

    @Test
    fun aSessionsReportCrossesAsTokensAndKeysAndKeepsItsBodiesInKotlin() = runBlocking<Unit> {
        val gateway = ReportingGateway(
            status = ManagedSessionStatus.Completed,
            usage = ManagedSessionUsage(inputTokens = 300L, outputTokens = 200L, costUsd = 0.1),
            artifacts = listOf(ProviderArtifact(kind = ArtifactKind.Research, label = "Result", textContent = "body")),
        )
        val engine = WorkflowEngine(gateway, BuiltInRoles.all)
        val live = run(taskRun(a, TaskRunStatus.Running))
        val seen = engine.observeSession(definition, live, a, handle, 10L) { _, _, index -> ArtifactId("artifact-$index") }
        assertNotNull(seen)
        assertEquals(RunVerdict.Pass, seen.verdict)
        assertEquals("", seen.message)
        assertEquals(1, seen.artifacts.size)
        assertEquals("body", seen.artifacts.single().textContent)
        val input = seen.toInput()
        assertEquals(500L, input.usageTokens)
        assertEquals(ManagedSessionStatus.Completed, input.status)
        assertEquals(listOf(RunArtifactFact("artifact-0", artifactKey(seen.artifacts.single()))), input.artifacts)
    }

    @Test
    fun aSessionWithNoUsageReportCrossesWithNullTokensAndAFinishedTaskIsNotObserved() = runBlocking<Unit> {
        val engine = WorkflowEngine(ReportingGateway(), BuiltInRoles.all)
        val live = run(taskRun(a, TaskRunStatus.Running), taskRun(b, TaskRunStatus.Completed))
        assertNull(engine.observeSession(definition, live, a, handle, 10L) { _, _, _ -> ArtifactId("x") }!!.toInput().usageTokens)
        assertNull(engine.observeSession(definition, live, b, handle, 10L) { _, _, _ -> ArtifactId("x") })
        assertNull(engine.observeSession(definition, live, TaskDefinitionId("missing"), handle, 10L) { _, _, _ -> ArtifactId("x") })
    }
}

private class ReportingGateway(
    private val status: ManagedSessionStatus = ManagedSessionStatus.Running,
    private val usage: ManagedSessionUsage? = null,
    private val artifacts: List<ProviderArtifact> = emptyList(),
) : ManagedSessionGateway {
    override suspend fun resolveProvider(selection: ProviderSelectionRequest) = AgentProviderId("provider")
    override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle = error("unused")
    override suspend fun status(handle: ManagedSessionHandle) = status
    override suspend fun usageReport(handle: ManagedSessionHandle) = usage
    override suspend fun message(handle: ManagedSessionHandle, message: String) = ProviderActionResult.Accepted
    override suspend fun approvePlan(handle: ManagedSessionHandle) = ProviderActionResult.Accepted
    override suspend fun artifacts(handle: ManagedSessionHandle) = artifacts
}

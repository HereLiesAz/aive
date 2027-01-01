package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.EscalationPolicy
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RetryPolicy
import com.hereliesaz.geministrator.domain.RetryReason
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.SpendCapKind
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TaskUsage
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpendCircuitBreakerTest {
    private val engineer = BuiltInRoles.ImplementationEngineer
    private val executor = TaskExecutor.RoleAgent(engineer.id)
    private val working = TaskDefinitionId("working")
    private val waiting = TaskDefinitionId("waiting")

    @Test
    fun autonomousReservationCountsAgainstRoleRunAndHourlyBudgetWithoutTaskOrAmbientDuplication() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        val project = project()
        persistence.projects.put(project)
        val definition = definition(task(working))
        val base = run(definition, taskRun(working, TaskRunStatus.Completed))
        val role = RoleDefinitionId("dormant")
        val charge = com.hereliesaz.geministrator.domain.AutonomousAdvisoryCharge(
            "claim", role, "anthropic", "claude-sonnet-5", 100L, 20L, 0.5, 100L)
        val empty = HourlySpend(0.0, false)
        assertNull(base.reserveAutonomousAdvisory(charge, 119L, SpendCaps(), empty))
        assertNull(base.reserveAutonomousAdvisory(charge, 120L, SpendCaps(runCostCapUsd = 0.5), empty))
        assertNull(base.reserveAutonomousAdvisory(charge, 120L, SpendCaps(hourlySpendCapUsd = 1.0), HourlySpend(0.6, false)))
        val reserved = assertNotNull(base.reserveAutonomousAdvisory(charge, 120L, SpendCaps(), empty))
        assertEquals(120L, reserved.roleTokensSpent(role))
        assertEquals(0.5, reserved.knownCostUsd())
        assertNull(reserved.reserveAutonomousAdvisory(charge, 1000L, SpendCaps(), empty))
        persistence.runs.put(reserved)
        assertEquals(0.5, hourlySpendUsd(persistence, 101L, reserved.id))
        val settled = assertNotNull(reserved.settleAutonomousAdvisory("claim", 8, 4, 0.1, 102L))
        assertEquals(12L, settled.roleTokensSpent(role))
        assertEquals(0.1, settled.knownCostUsd())
        persistence.runs.put(settled)
        assertEquals(0.1, hourlySpendUsd(persistence, 103L, settled.id))
        assertNull(settled.settleAutonomousAdvisory("claim", 1, 1, 0.01, 104L))
        val violated = assertNotNull(reserved.settleAutonomousAdvisory("claim", 101, 20, 0.6, 104L))
        assertTrue(violated.autonomousAdvisoryCharges.single().boundViolated)
        assertNull(violated.reserveAutonomousAdvisory(charge.copy(requestId = "another"), 1000L, SpendCaps(), empty))
    }

    // ---- Role token budget ----

    @Test
    fun aRoleThatSpendsItsBudgetStopsItsRunningTaskAndStartsNoMore() = runTest {
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] = ManagedSessionUsage(inputTokens = 80, outputTokens = 40)
        val persistence = InMemoryWorkflowPersistence()
        val coordinator = coordinator(persistence, gateway, roles(budget = 100))
        val definition = definition(task(working), task(waiting))
        val run = run(
            definition,
            taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"),
            taskRun(waiting, TaskRunStatus.Ready),
        )

        val result = coordinator.cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)

        val stopped = result.run.taskRuns.getValue(working)
        assertEquals(TaskRunStatus.Blocked, stopped.status)
        assertEquals(ROLE_BUDGET_SPENT, stopped.blockingReason?.code)
        assertEquals(2, stopped.attempt, "the stopped session's work resumes as a fresh attempt")
        assertNull(stopped.providerRunId)
        assertEquals(120L, stopped.usage?.totalTokens, "what it spent stays on the record")
        assertEquals(listOf(ProviderRunId("run-working")), gateway.cancelled.map { it.providerRunId })

        val held = result.run.taskRuns.getValue(waiting)
        assertEquals(TaskRunStatus.Blocked, held.status)
        assertEquals(ROLE_BUDGET_SPENT, held.blockingReason?.code)
        assertEquals(0, gateway.created, "a role with no budget left starts nothing")
        assertTrue(result.handles.isEmpty())
    }

    @Test
    fun beingParkedForASpendLimitDoesNotUseUpATasksRetryBudget() = runTest {
        val budgeted = definition(task(working).copy(retryPolicy = RetryPolicy(maxAttempts = 2), escalationPolicy = EscalationPolicy.FailWorkflow))
        fun decisionAfterAFailure(taskRun: TaskRun) = failureStep(
            definition = budgeted,
            run = run(budgeted, taskRun.copy(status = TaskRunStatus.Failed)),
            taskDefinitionId = working,
            retryReason = RetryReason.ProviderFailure,
            nowEpochMillis = 50L,
            allowRetry = true,
            allowReassign = true,
        ).decision

        // Stopped mid-run because its role spent its budget.
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] = ManagedSessionUsage(inputTokens = 80, outputTokens = 40)
        val definition = definition(task(working), task(waiting))
        val run = run(
            definition,
            taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"),
            taskRun(waiting, TaskRunStatus.Ready),
        )
        val parkedForBudget = coordinator(InMemoryWorkflowPersistence(), gateway, roles(budget = 100))
            .cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)
            .run.taskRuns.getValue(working)
        assertEquals(2, parkedForBudget.attempt, "a parked task still starts a fresh attempt (its approval gates are keyed by it)")
        // The first real failure after the hold is its first failure, so it is retried.
        assertEquals(FailureDecision.Retry(3), decisionAfterAFailure(parkedForBudget))

        // Stopped by a spend cap and lifted.
        val paused = pauseRunForSpendCap(run, SpendCapTrip(SpendCapKind.RunCost, 1.0, 2.0), setOf(working), 15L)
        val resumed = liftSpendPause(paused, 40L).taskRuns.getValue(working)
        assertEquals(2, resumed.attempt)
        assertEquals(FailureDecision.Retry(3), decisionAfterAFailure(resumed))

        // A task that really failed once and is then retried has used that retry.
        assertEquals(FailureDecision.FailWorkflow, decisionAfterAFailure(taskRun(working, TaskRunStatus.Running).copy(attempt = 2)))
    }

    @Test
    fun raisingTheBudgetReleasesTheRolesTasks() = runTest {
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] = ManagedSessionUsage(inputTokens = 80, outputTokens = 40)
        val persistence = InMemoryWorkflowPersistence()
        val definition = definition(task(working), task(waiting))
        val run = run(
            definition,
            taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"),
            taskRun(waiting, TaskRunStatus.Ready),
        )
        val stopped = coordinator(persistence, gateway, roles(budget = 100))
            .cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)
        // A budget-held task is not released by readiness alone.
        val idle = coordinator(persistence, gateway, roles(budget = 100))
            .cycle(project(), definition, stopped, 30L, ::artifactId)
        assertEquals(TaskRunStatus.Blocked, idle.run.taskRuns.getValue(waiting).status)

        // The keeper raises the budget: the runtime is rebuilt with the edited role.
        val resumed = coordinator(persistence, gateway, roles(budget = 1_000))
            .cycle(project(), definition, idle, 40L, ::artifactId)

        assertEquals(TaskRunStatus.Running, resumed.run.taskRuns.getValue(working).status)
        assertEquals(TaskRunStatus.Running, resumed.run.taskRuns.getValue(waiting).status)
        assertEquals(2, gateway.created)
    }

    @Test
    fun aRoleWithNeitherANumberNorAClassIsNeverStopped() = runTest {
        // The owner's rule: a role's own number wins, else its class's number, else no limit. A built-in role has a class
        // (so no number still means its class number); this role is a custom one with neither.
        val bare = engineer.copy(id = RoleDefinitionId("unclassed-engineer"), tokenBudget = null, budgetClass = null)
        val bareExecutor = TaskExecutor.RoleAgent(bare.id)
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] = ManagedSessionUsage(inputTokens = 1_000_000, outputTokens = 1_000_000)
        val definition = definition(task(working).copy(roleId = bare.id, executor = bareExecutor))
        val run = run(definition, taskRun(working, TaskRunStatus.Running, providerRunId = "run-working").copy(assignedRoleId = bare.id, executor = bareExecutor))

        val result = coordinator(InMemoryWorkflowPersistence(), gateway, BuiltInRoles.all + bare)
            .cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)

        assertEquals(TaskRunStatus.Running, result.run.taskRuns.getValue(working).status)
        assertTrue(gateway.cancelled.isEmpty())
    }

    @Test
    fun aRoleWithoutANumberRunsUnderItsClassBudget() = runTest {
        // The built-in engineer has no number here but is a Large role: two million tokens spent reaches its class budget.
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] = ManagedSessionUsage(inputTokens = 1_000_000, outputTokens = 1_000_000)
        val definition = definition(task(working))
        val run = run(definition, taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"))

        val result = coordinator(InMemoryWorkflowPersistence(), gateway, roles(budget = null))
            .cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)

        assertEquals(ROLE_BUDGET_SPENT, result.run.taskRuns.getValue(working).blockingReason?.code)
        assertEquals(listOf(ProviderRunId("run-working")), gateway.cancelled.map { it.providerRunId })
    }

    // ---- The keeper's pause ----

    @Test
    fun aKeeperPauseStartsNothingNewAndCancelsNothingUntilItIsCleared() = runTest {
        val gateway = UsageGateway()
        val definition = definition(task(working), task(waiting))
        val run = run(
            definition,
            taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"),
            taskRun(waiting, TaskRunStatus.Ready),
        ).copy(keeperPause = com.hereliesaz.geministrator.domain.WorkflowKeeperPause(pausedAtEpochMillis = 10L))
        val coordinator = coordinator(InMemoryWorkflowPersistence(), gateway, roles(budget = null))

        // The control: the same hive without the pause starts the waiting creature, so the pause is what held it.
        val controlGateway = UsageGateway()
        coordinator(InMemoryWorkflowPersistence(), controlGateway, roles(budget = null)).cycle(
            project(), definition,
            WorkflowRuntimeState(run.copy(keeperPause = null), mapOf(working to handle(working, "run-working"))), 20L, ::artifactId,
        )
        assertEquals(1, controlGateway.created, "without a pause the Ready creature starts")

        val paused = coordinator.cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)

        assertEquals(TaskRunStatus.Running, paused.run.taskRuns.getValue(working).status, "what runs keeps running")
        assertEquals(TaskRunStatus.Ready, paused.run.taskRuns.getValue(waiting).status, "nothing new starts")
        assertEquals(0, gateway.created)
        assertTrue(gateway.cancelled.isEmpty(), "nothing is cancelled")
        assertNotNull(paused.run.keeperPause)

        val resumed = coordinator.cycle(
            project(), definition,
            // As the runtime does it: the cleared pause is a newer run, so it wins over the persisted one.
            WorkflowRuntimeState(paused.run.copy(keeperPause = null, updatedAtEpochMillis = 25L), paused.handles), 30L, ::artifactId,
        )
        assertEquals(1, gateway.created, "resuming starts what waited")
        assertTrue(resumed.run.taskRuns.getValue(waiting).status != TaskRunStatus.Ready, "it is no longer waiting to start")
    }

    @Test
    fun rewindingACreatureRestartsItAndWhatFollowsWhileAnUnrelatedOneKeepsRunning() = runTest {
        val gateway = UsageGateway()
        val other = TaskDefinitionId("other")
        val definition = definition(task(working), task(waiting, dependsOn = working), task(other))
        val spent = TaskUsage(inputTokens = 5, outputTokens = 5)
        val run = run(
            definition,
            taskRun(working, TaskRunStatus.Running, providerRunId = "run-working", usage = spent),
            taskRun(waiting, TaskRunStatus.Blocked),
            taskRun(other, TaskRunStatus.Running, providerRunId = "run-other"),
        )
        val state = WorkflowRuntimeState(
            run,
            mapOf(working to handle(working, "run-working"), other to handle(other, "run-other")),
        )

        val result = coordinator(InMemoryWorkflowPersistence(), gateway, roles(budget = null))
            .rewind(project(), definition, state, working, 20L)

        val again = result.run.taskRuns.getValue(working)
        assertEquals(2, again.attempt, "a new attempt")
        assertEquals(TaskRunStatus.Ready, again.status)
        assertNull(again.providerRunId)
        assertEquals(spent, again.usage, "what it spent stays on the record")
        assertTrue(again.id != run.taskRuns.getValue(working).id, "its old attempt stays as history")
        assertEquals(2, result.run.taskRuns.getValue(waiting).attempt, "what follows it starts again too")
        assertEquals(TaskRunStatus.Running, result.run.taskRuns.getValue(other).status, "the unrelated creature keeps running")
        assertEquals(listOf(ProviderRunId("run-working")), gateway.cancelled.map { it.providerRunId }, "only the rewound session is stopped")
        assertEquals(setOf(other), result.handles.keys)
    }

    // ---- Spend caps ----

    @Test
    fun reachingTheRunCostCapStopsTheRunUntilTheKeeperLiftsIt() = runTest {
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] = ManagedSessionUsage(inputTokens = 10, outputTokens = 10, costUsd = 2.0)
        val persistence = InMemoryWorkflowPersistence()
        val definition = definition(task(working), task(waiting, dependsOn = working))
        val run = run(
            definition,
            taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"),
            taskRun(waiting, TaskRunStatus.Blocked),
        )
        val coordinator = coordinator(persistence, gateway, roles(budget = null), SpendCaps(runCostCapUsd = 1.0))

        val result = coordinator.cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)

        val pause = assertNotNull(result.run.spendPause)
        assertEquals(SpendCapKind.RunCost, pause.kind)
        assertEquals(1.0, pause.capUsd)
        assertEquals(2.0, pause.spentUsd)
        assertEquals(WorkflowRunStatus.AwaitingHuman, result.run.status)
        assertTrue(result.run.taskRuns.values.all { it.blockingReason?.code == SPEND_CAP_STOP })
        assertEquals(listOf(ProviderRunId("run-working")), gateway.cancelled.map { it.providerRunId })
        assertTrue(result.handles.isEmpty())
        // The store also keeps the session the stop ended, which the returned run does not carry.
        assertEquals(result.run, persistence.runs.get(run.id)?.copy(earlierAttempts = emptyList()), "the stop is durable")

        // While stopped, nothing starts.
        val stillStopped = coordinator.cycle(project(), definition, result, 30L, ::artifactId)
        assertEquals(result.run, stillStopped.run)
        assertEquals(0, gateway.created)

        val lifted = liftSpendPause(result.run, 40L)
        assertNull(lifted.spendPause)
        assertEquals(WorkflowRunStatus.Running, lifted.status)
        assertEquals(TaskRunStatus.Retrying, lifted.taskRuns.getValue(working).status)
        assertEquals(2, lifted.taskRuns.getValue(working).attempt)
        assertEquals(TaskRunStatus.Blocked, lifted.taskRuns.getValue(waiting).status)
        assertEquals("WAITING", lifted.taskRuns.getValue(waiting).blockingReason?.code)
    }

    @Test
    fun usageWithoutACostNeverTripsACap() = runTest {
        val gateway = UsageGateway()
        // A keyless or token-only provider: plenty of tokens, no cost.
        gateway.pending[ProviderRunId("run-working")] = ManagedSessionUsage(inputTokens = 500_000, outputTokens = 500_000)
        val persistence = InMemoryWorkflowPersistence()
        persistence.projects.put(project())
        val definition = definition(task(working))
        val run = run(definition, taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"))
        val caps = SpendCaps(runCostCapUsd = 0.01, hourlySpendCapUsd = 0.01)

        val result = coordinator(persistence, gateway, roles(budget = null), caps)
            .cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)

        assertNull(result.run.spendPause)
        assertEquals(TaskRunStatus.Running, result.run.taskRuns.getValue(working).status)
        assertTrue(gateway.cancelled.isEmpty())
        assertNull(runCostTrip(run.copy(taskRuns = mapOf(working to taskRun(working, TaskRunStatus.Running, usage = TaskUsage(10, 10, null)))), caps))
    }

    @Test
    fun hourlySpendAcrossRunsStopsTheRun() = runTest {
        val now = 10 * ONE_HOUR_MILLIS
        val persistence = InMemoryWorkflowPersistence()
        persistence.projects.put(project())
        // Another run on this device spent $3 ten minutes ago, and $100 two hours ago.
        val other = WorkflowRun(
            id = WorkflowRunId("other"),
            projectId = ProjectId("project"),
            workflowDefinitionId = WorkflowDefinitionId("other"),
            objective = "Other",
            status = WorkflowRunStatus.Completed,
            taskRuns = emptyMap(),
            createdAtEpochMillis = now - 2 * ONE_HOUR_MILLIS,
            updatedAtEpochMillis = now - 600_000L,
        )
        persistence.runs.put(other)
        persistence.events.append(usageEvent(other.id, costUsd = 3.0, at = now - 600_000L))
        persistence.events.append(usageEvent(other.id, costUsd = 100.0, at = now - 2 * ONE_HOUR_MILLIS))
        persistence.events.append(usageEvent(other.id, costUsd = null, at = now - 60_000L))
        assertEquals(3.0, hourlySpendUsd(persistence, now))

        val gateway = UsageGateway()
        val definition = definition(task(working))
        val run = run(definition, taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"))
        val result = coordinator(persistence, gateway, roles(budget = null), SpendCaps(hourlySpendCapUsd = 2.5))
            .cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), now, ::artifactId)

        val pause = assertNotNull(result.run.spendPause)
        assertEquals(SpendCapKind.HourlySpend, pause.kind)
        assertEquals(3.0, pause.spentUsd)
    }

    // ---- Spend caps at dispatch ----

    @Test
    fun hourlySpendThatLandedSinceTheLastCheckStopsTheRunBeforeAReadyTaskStarts(): Unit = runTest {
        val now = 10 * ONE_HOUR_MILLIS
        val persistence = InMemoryWorkflowPersistence()
        persistence.projects.put(project())
        val other = WorkflowRun(
            id = WorkflowRunId("other"),
            projectId = ProjectId("project"),
            workflowDefinitionId = WorkflowDefinitionId("other"),
            objective = "Other",
            status = WorkflowRunStatus.Running,
            taskRuns = emptyMap(),
            createdAtEpochMillis = now - 600_000L,
            updatedAtEpochMillis = now - 600_000L,
        )
        persistence.runs.put(other)
        persistence.events.append(usageEvent(other.id, costUsd = 1.0, at = now - 600_000L))

        val gateway = UsageGateway()
        val definition = definition(task(working))
        val paused = run(definition, taskRun(working, TaskRunStatus.Ready))
            .copy(keeperPause = com.hereliesaz.geministrator.domain.WorkflowKeeperPause(pausedAtEpochMillis = 10L))
        val coordinator = coordinator(persistence, gateway, roles(budget = null), SpendCaps(hourlySpendCapUsd = 2.5))

        // First cycle: under the cap. The hourly sum is taken (and not again for a minute); nothing starts, the keeper paused it.
        val first = coordinator.cycle(project(), definition, WorkflowRuntimeState(paused, emptyMap()), now, ::artifactId)
        assertNull(first.run.spendPause)
        assertEquals(0, gateway.created)

        // Another run's spend lands, taking the hour over the cap. The keeper resumes ten seconds later, inside the
        // minute the cycle's own hourly check waits between sums.
        persistence.events.append(usageEvent(other.id, costUsd = 3.0, at = now + 5_000L))
        val resumedRun = first.run.copy(keeperPause = null, updatedAtEpochMillis = now + 6_000L)
        val second = coordinator.cycle(project(), definition, WorkflowRuntimeState(resumedRun, first.handles), now + 10_000L, ::artifactId)

        assertEquals(0, gateway.created, "no session starts once the hour is over its cap")
        val pause = assertNotNull(second.run.spendPause, "the stop is raised, not just the start refused")
        assertEquals(SpendCapKind.HourlySpend, pause.kind)
        assertEquals(4.0, pause.spentUsd)
        assertEquals(SPEND_CAP_STOP, second.run.taskRuns.getValue(working).blockingReason?.code)
    }

    @Test
    fun aRunAlreadyOverItsCostCapStartsNothingAndTheStopIsRaised(): Unit = runTest {
        val gateway = UsageGateway()
        val done = TaskDefinitionId("done")
        val withDone = definition(task(done), task(working), task(waiting))
        val run = run(
            withDone,
            taskRun(done, TaskRunStatus.Completed, usage = TaskUsage(10, 10, 2.0)),
            taskRun(working, TaskRunStatus.Ready),
            taskRun(waiting, TaskRunStatus.Ready),
        )
        val result = coordinator(InMemoryWorkflowPersistence(), gateway, roles(budget = null), SpendCaps(runCostCapUsd = 1.0))
            .cycle(project(), withDone, WorkflowRuntimeState(run, emptyMap()), 20L, ::artifactId)

        assertEquals(0, gateway.created)
        assertEquals(SpendCapKind.RunCost, assertNotNull(result.run.spendPause).kind)
    }

    @Test
    fun dispatchStartsNothingWhileTheGuardReportsAReachedCapAndReturnsTheTrip(): Unit = runTest {
        val gateway = UsageGateway()
        val definition = definition(task(working), task(waiting))
        val run = run(definition, taskRun(working, TaskRunStatus.Ready), taskRun(waiting, TaskRunStatus.Ready))
        val trip = SpendCapTrip(SpendCapKind.HourlySpend, 1.0, 1.5)

        val result = WorkflowEngine(gateway, roles(budget = null))
            .dispatchReadyTasks(project(), definition, run, nowEpochMillis = 2L, spendGuard = { trip })

        assertEquals(0, gateway.created, "no session starts")
        assertEquals(trip, result.spendTrip)
        assertTrue(result.handles.isEmpty())
        assertEquals(TaskRunStatus.Ready, result.run.taskRuns.getValue(working).status, "the task waits, untouched")
        assertEquals(TaskRunStatus.Ready, result.run.taskRuns.getValue(waiting).status)
    }

    @Test
    fun dispatchUnderTheCapIsUnchanged(): Unit = runTest {
        val gateway = UsageGateway()
        val definition = definition(task(working), task(waiting))
        val run = run(definition, taskRun(working, TaskRunStatus.Ready), taskRun(waiting, TaskRunStatus.Ready))
        val caps = SpendCaps(runCostCapUsd = 5.0)

        val guarded = WorkflowEngine(gateway, roles(budget = null))
            .dispatchReadyTasks(project(), definition, run, nowEpochMillis = 2L, spendGuard = { runCostTrip(it, caps) })
        val control = UsageGateway()
        val unguarded = WorkflowEngine(control, roles(budget = null))
            .dispatchReadyTasks(project(), definition, run, nowEpochMillis = 2L)

        assertNull(guarded.spendTrip)
        assertEquals(2, gateway.created)
        assertEquals(control.created, gateway.created)
        assertEquals(unguarded.run.taskRuns.mapValues { it.value.status }, guarded.run.taskRuns.mapValues { it.value.status })
    }

    @Test
    fun theCapIsCheckedForEachTaskInThePassNotOncePerCycle(): Unit = runTest {
        val gateway = UsageGateway()
        val definition = definition(task(working), task(waiting))
        val run = run(definition, taskRun(working, TaskRunStatus.Ready), taskRun(waiting, TaskRunStatus.Ready))
        var asked = 0
        // Under the cap for the first task, over it by the time the second is considered (usage landed in between).
        val guard: suspend (WorkflowRun) -> SpendCapTrip? = {
            asked += 1
            if (asked >= 2) SpendCapTrip(SpendCapKind.RunCost, 1.0, 1.2) else null
        }

        val result = WorkflowEngine(gateway, roles(budget = null))
            .dispatchReadyTasks(project(), definition, run, nowEpochMillis = 2L, spendGuard = guard)

        assertEquals(2, asked, "asked before each task, not once for the pass")
        assertNotNull(result.spendTrip)
        assertEquals(0, gateway.created, "what was chosen before the cap was seen had not started, and does not")
    }

    @Test
    fun unpricedUsageStillStopsDispatchUnderADollarCapUntilTheKeeperAcceptsIt(): Unit = runTest {
        val billed = TaskUsage(inputTokens = 5_000, outputTokens = 900, costUsd = null, costUnknown = true)
        val done = TaskDefinitionId("done")
        val withDone = definition(task(done), task(working))
        val run = run(withDone, taskRun(done, TaskRunStatus.Completed, usage = billed), taskRun(working, TaskRunStatus.Ready))
        val caps = SpendCaps(runCostCapUsd = 5.0)

        val refused = UsageGateway()
        val first = WorkflowEngine(refused, roles(budget = null))
            .dispatchReadyTasks(project(), withDone, run, nowEpochMillis = 2L, spendGuard = { runCostTrip(it, caps) })
        assertTrue(assertNotNull(first.spendTrip).unknownCost)
        assertEquals(0, refused.created)

        val accepted = UsageGateway()
        val second = WorkflowEngine(accepted, roles(budget = null))
            .dispatchReadyTasks(project(), withDone, run.copy(unpricedCostAccepted = true), nowEpochMillis = 2L, spendGuard = { runCostTrip(it, caps) })
        assertNull(second.spendTrip, "the keeper's word that unpriced spend may go on is kept")
        assertEquals(1, accepted.created)
    }

    // ---- Spend a dollar cap cannot count ----

    @Test
    fun unpricedUsageStopsARunUnderADollarCapInsteadOfCountingAsFree() = runTest {
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] =
            ManagedSessionUsage(inputTokens = 5_000, outputTokens = 900, costUnknown = true)
        val definition = definition(task(working))
        val run = run(definition, taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"))

        val result = coordinator(InMemoryWorkflowPersistence(), gateway, roles(budget = null), SpendCaps(runCostCapUsd = 5.0))
            .cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)

        val pause = assertNotNull(result.run.spendPause, "tokens were billed and no price is known: the cap cannot say it is under")
        assertTrue(pause.unknownCost)
        assertEquals(SpendCapKind.RunCost, pause.kind)
        assertEquals(1, gateway.cancelled.size)
    }

    @Test
    fun unpricedUsageStopsNothingWhenNoDollarCapIsSet() = runTest {
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] =
            ManagedSessionUsage(inputTokens = 5_000, outputTokens = 900, costUnknown = true)
        val definition = definition(task(working))
        val run = run(definition, taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"))

        val result = coordinator(InMemoryWorkflowPersistence(), gateway, roles(budget = null))
            .cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)

        assertNull(result.run.spendPause)
        assertEquals(5_900L, result.run.taskRuns.getValue(working).usage?.totalTokens, "token counting is unaffected")
        assertTrue(result.run.taskRuns.getValue(working).usage?.costUnknown == true)
    }

    @Test
    fun liftingAStopForUnpricedUsageLetsThatRunGoOn() = runTest {
        val gateway = UsageGateway()
        gateway.pending[ProviderRunId("run-working")] =
            ManagedSessionUsage(inputTokens = 100, outputTokens = 10, costUnknown = true)
        val definition = definition(task(working))
        val run = run(definition, taskRun(working, TaskRunStatus.Running, providerRunId = "run-working"))
        val coordinator = coordinator(InMemoryWorkflowPersistence(), gateway, roles(budget = null), SpendCaps(runCostCapUsd = 5.0))
        val stopped = coordinator.cycle(project(), definition, WorkflowRuntimeState(run, mapOf(working to handle(working, "run-working"))), 20L, ::artifactId)
        assertNotNull(stopped.run.spendPause)

        val lifted = liftSpendPause(stopped.run, 30L)

        assertNull(runCostTrip(lifted, SpendCaps(runCostCapUsd = 5.0)), "the keeper accepted spend that cannot be priced")
        assertTrue(lifted.unpricedCostAccepted)
        // Known cost still counts after the lift.
        val priced = lifted.copy(taskRuns = lifted.taskRuns.mapValues { (_, t) -> t.copy(usage = TaskUsage(10, 10, 6.0, costUnknown = true)) })
        assertEquals(SpendCapKind.RunCost, runCostTrip(priced, SpendCaps(runCostCapUsd = 5.0))?.kind)
    }

    @Test
    fun theHourSpendSaysWhenSomeOfItWasBilledButUnpricedAndCountsSpendOutsideRuns() = runTest {
        val now = 10 * ONE_HOUR_MILLIS
        val persistence = InMemoryWorkflowPersistence()
        persistence.projects.put(project())
        val other = WorkflowRun(
            id = WorkflowRunId("other"),
            projectId = ProjectId("project"),
            workflowDefinitionId = WorkflowDefinitionId("other"),
            objective = "Other",
            status = WorkflowRunStatus.Completed,
            taskRuns = emptyMap(),
            createdAtEpochMillis = now - 600_000L,
            updatedAtEpochMillis = now - 600_000L,
        )
        persistence.runs.put(other)
        persistence.events.append(usageEvent(other.id, costUsd = 1.5, at = now - 600_000L))
        val before = hourlySpend(persistence, now)
        assertEquals(1.5, before.knownUsd)
        assertEquals(false, before.unpricedUsage)

        persistence.events.append(usageEvent(other.id, costUsd = null, at = now - 60_000L).copy(costUnknown = true))
        assertTrue(hourlySpend(persistence, now).unpricedUsage)

        val ledger = AmbientSpendLedger { now - 1_000L }
        ledger.record(costUsd = 0.25)
        ledger.record(costUsd = null, costUnknown = true)
        val withAmbient = hourlySpend(persistence, now, ambient = ledger)
        assertEquals(1.75, withAmbient.knownUsd)
        assertTrue(withAmbient.unpricedUsage)
    }

    @Test
    fun usdFormatsToTheCent() {
        assertEquals("\$2.50", formatUsd(2.5))
        assertEquals("\$0.07", formatUsd(0.0701))
        assertEquals("\$12.00", formatUsd(12.0))
    }

    // ---- Fixtures ----

    private fun roles(budget: Long?): List<RoleDefinition> =
        BuiltInRoles.all.map { if (it.id == engineer.id) it.copy(tokenBudget = budget) else it }

    private fun coordinator(
        persistence: InMemoryWorkflowPersistence,
        gateway: UsageGateway,
        roles: List<RoleDefinition>,
        caps: SpendCaps = SpendCaps(),
    ) = WorkflowRuntimeCoordinator(
        persistence = persistence,
        engine = WorkflowEngine(sessionGateway = gateway, roles = roles),
        sessionGateway = gateway,
        spendCaps = { caps },
    )

    private fun task(id: TaskDefinitionId, dependsOn: TaskDefinitionId? = null) = TaskDefinition(
        id = id,
        name = id.value,
        objective = "Do ${id.value}",
        roleId = engineer.id,
        dependsOn = setOfNotNull(dependsOn),
        executor = executor,
    )

    private fun definition(vararg tasks: TaskDefinition) = WorkflowDefinition(
        id = WorkflowDefinitionId("spend"),
        name = "Spend",
        tasks = tasks.toList(),
        testDesignPolicy = TestDesignPolicy.None,
    )

    private fun run(definition: WorkflowDefinition, vararg taskRuns: TaskRun) = WorkflowRun(
        id = WorkflowRunId("run-spend"),
        projectId = ProjectId("project"),
        workflowDefinitionId = definition.id,
        objective = "Ship",
        status = WorkflowRunStatus.Running,
        taskRuns = taskRuns.associateBy { it.taskDefinitionId },
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    private fun taskRun(
        id: TaskDefinitionId,
        status: TaskRunStatus,
        providerRunId: String? = null,
        usage: TaskUsage? = null,
    ) = TaskRun(
        id = TaskRunId("task-run-${id.value}"),
        taskDefinitionId = id,
        status = status,
        assignedRoleId = engineer.id,
        assignedProviderId = providerRunId?.let { AgentProviderId("provider") },
        providerRunId = providerRunId?.let(::ProviderRunId),
        blockingReason = if (status == TaskRunStatus.Blocked) {
            com.hereliesaz.geministrator.domain.BlockingReason("WAITING", "Waiting for task dependencies.")
        } else {
            null
        },
        executor = executor,
        usage = usage,
    )

    private fun handle(id: TaskDefinitionId, providerRunId: String) = ManagedSessionHandle(
        taskRunId = TaskRunId("task-run-${id.value}"),
        providerId = AgentProviderId("provider"),
        providerRunId = ProviderRunId(providerRunId),
    )

    private fun usageEvent(runId: WorkflowRunId, costUsd: Double?, at: Long) = ProviderUsageRecorded(
        workflowRunId = runId,
        taskDefinitionId = working,
        providerId = AgentProviderId("provider"),
        providerRunId = ProviderRunId("elsewhere"),
        inputTokens = 10,
        outputTokens = 10,
        costUsd = costUsd,
        occurredAtEpochMillis = at,
    )

    private fun project() = Project(
        id = ProjectId("project"),
        name = "Project",
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    @Suppress("UNUSED_PARAMETER")
    private fun artifactId(taskRun: TaskRun, artifact: ProviderArtifact, index: Int) = ArtifactId("artifact")
}

/** Sessions that stay Running and report each queued usage once; records creates and cancels. */
private class UsageGateway : ManagedSessionGateway {
    val pending = mutableMapOf<ProviderRunId, ManagedSessionUsage>()
    val cancelled = mutableListOf<ManagedSessionHandle>()
    var created = 0

    override suspend fun resolveProvider(selection: ProviderSelectionRequest) = AgentProviderId("provider")

    override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle {
        created += 1
        return ManagedSessionHandle(
            taskRunId = request.taskRequest.taskRunId,
            providerId = AgentProviderId("provider"),
            providerRunId = ProviderRunId("created-$created"),
        )
    }

    override suspend fun status(handle: ManagedSessionHandle) = ManagedSessionStatus.Running

    override suspend fun message(handle: ManagedSessionHandle, message: String) = ProviderActionResult.Accepted

    override suspend fun approvePlan(handle: ManagedSessionHandle) = ProviderActionResult.Accepted

    override suspend fun cancel(handle: ManagedSessionHandle): ProviderActionResult {
        cancelled += handle
        return ProviderActionResult.Accepted
    }

    override suspend fun artifacts(handle: ManagedSessionHandle) = emptyList<ProviderArtifact>()

    override suspend fun usageReport(handle: ManagedSessionHandle): ManagedSessionUsage? =
        pending.remove(handle.providerRunId)
}

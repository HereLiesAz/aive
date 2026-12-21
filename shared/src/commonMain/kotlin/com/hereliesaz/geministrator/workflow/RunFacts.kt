package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.creatureNeedsYou
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.effectiveExecutor
import kotlin.math.roundToLong

/*
 * The facts the run machine reads each cycle, gathered from the engine's state (docs/RUST-ENGINE-RUNLOOP.md, default 41 (d)):
 * the flags, the spend, each working creature's clock, each system executor's availability, each role's budget, and what each
 * live session reported. Every function here is a plain read: it changes no run and appends no event, so the Kotlin loop (the
 * oracle) and the machine can be given the same state and compared.
 */

/** What one live session reports this cycle, read from the gateway by [WorkflowEngine.observeSession]. */
internal data class SessionObservation(
    val taskId: TaskDefinitionId,
    val handle: ManagedSessionHandle,
    val status: ManagedSessionStatus,
    val verdict: RunVerdict,
    /** The wording Kotlin gives the blocking reason when [verdict] is not [RunVerdict.Pass]; empty otherwise. */
    val message: String,
    /** This report's usage, sanitized; null when the gateway has none (or the read failed). */
    val usage: ManagedSessionUsage?,
    /** The artifacts the session handed back, labelled with where they came from; bodies stay here. */
    val artifacts: List<ArtifactRef>,
    val progress: ManagedSessionProgress?,
    val question: KeeperQuestionState?,
) {
    /** The machine's `Reconcile` input: tokens (input plus output) and artifact keys cross, bodies do not. */
    fun toInput(): RunInput.Reconcile = RunInput.Reconcile(
        taskId = taskId,
        status = status,
        verdict = verdict,
        message = message,
        usageTokens = usage?.let { (it.inputTokens ?: 0L) + (it.outputTokens ?: 0L) },
        artifacts = artifacts.map { RunArtifactFact(it.id.value, artifactKey(it)) },
    )
}

/** Dollars as the machine counts them: whole micro-dollars (default 39). */
internal fun usdMicros(usd: Double): Long = (usd * 1_000_000.0).roundToLong()

/** The pause and spend stop the machine holds dispatch and the creature clocks for. */
internal fun runFlagsInput(run: WorkflowRun): RunInput.Flags =
    RunInput.Flags(paused = run.keeperPause != null, spendStopped = run.spendPause != null)

/**
 * The spend caps and what has been spent, in micro-dollars. [hourly] is null while no hourly cap is set (the hour is not summed then,
 * as [WorkflowRuntimeCoordinator] does not sum it). Spend that could not be priced counts only while the keeper has not accepted that.
 */
internal fun runSpendingInput(run: WorkflowRun, caps: SpendCaps, hourly: HourlySpend?): RunInput.Spending = RunInput.Spending(
    runCostCapMicros = caps.runCostCapUsd?.let(::usdMicros),
    hourlyCapMicros = caps.hourlySpendCapUsd?.let(::usdMicros),
    runKnownMicros = usdMicros(run.knownCostUsd()),
    runUnpriced = run.hasUnpricedUsage() && !run.unpricedCostAccepted,
    hourlyKnownMicros = hourly?.let { usdMicros(it.knownUsd) } ?: 0L,
    hourlyUnpriced = hourly?.unpricedUsage == true && !run.unpricedCostAccepted,
)

private val workingStatuses = setOf(TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying)

/**
 * One `Clock` input per working creature ([DeadlineReducer.reduce]'s reads): its last sign of life, the queen's allowance for a
 * creature with no clock for this attempt (asked only then), and whether it waits on the keeper ([creatureNeedsYou], or the run is
 * frozen by a global pause). A creature whose task is not in the definition is judged by nothing, as [DeadlineReducer] leaves it.
 */
internal fun runClockInputs(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    progressAt: (TaskDefinitionId) -> Long?,
    allowance: (TaskDefinition, TaskRun) -> Allowance,
): List<RunInput.Clock> {
    val tasks = definition.tasks.associateBy { it.id }
    return run.taskRuns.entries.sortedBy { it.key.value }.mapNotNull { (id, taskRun) ->
        if (taskRun.status !in workingStatuses) return@mapNotNull null
        val task = tasks[id] ?: return@mapNotNull null
        val needsClock = taskRun.clock?.attempt != taskRun.attempt
        val auto = if (needsClock) allowance(task, taskRun) else Allowance.None
        RunInput.Clock(
            taskId = id,
            progressAt = progressAt(id),
            autoMillis = auto.millis,
            autoHardMillis = auto.hardMillis,
            awaits = creatureNeedsYou(taskRun) || run.globalPause != null,
        )
    }
}

/**
 * One `Availability` input per system-executor task that can be blocked or recovered (`blockUnavailableSystemExecutors`,
 * `recoverAvailableSystemExecutors`): its integration's presence in this runtime. A task the remote compute pool owns is not asked
 * about, as the coordinator does not (the pool polls it; default 35).
 */
internal fun runAvailabilityInputs(
    project: Project,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    integrations: TaskExecutorIntegrationRegistry,
    remoteOwns: (TaskRun) -> Boolean,
): List<RunInput.Availability> {
    val tasks = definition.tasks.associateBy { it.id }
    return run.taskRuns.entries.sortedBy { it.key.value }.mapNotNull { (id, taskRun) ->
        val executor = taskRun.executor ?: tasks[id]?.effectiveExecutor() ?: return@mapNotNull null
        if (!executor.isSystemExecutor() || remoteOwns(taskRun)) return@mapNotNull null
        RunInput.Availability(id, integrations.isAvailable(executor, project))
    }
}

/**
 * One `RoleBudget` input per role a task counts against (the machine's `budgetRole`: the assigned role, else the definition's), with
 * the budget [WorkflowEngine.roleTokenBudget] gives it now; null clears it. Sent every cycle, so a raised or cleared budget applies.
 */
internal fun runBudgetInputs(engine: WorkflowEngine, definition: WorkflowDefinition, run: WorkflowRun): List<RunInput.RoleBudget> {
    val tasks = definition.tasks.associateBy { it.id }
    // A takeover's acting role is counted before any task is assigned to it, so it is always sent with one.
    val counted = run.taskRuns.entries.mapNotNull { (id, taskRun) -> (taskRun.assignedRoleId ?: tasks[id]?.roleId)?.value }
    val acting = listOfNotNull(run.takeover?.let { BuiltInRoles.Antagonist.id.value })
    val roles = (counted + acting).distinct().sorted()
    return roles.map { RunInput.RoleBudget(it, engine.roleTokenBudget(run, RoleDefinitionId(it))) }
}

/** The role budgets as `openRunMachine` takes them: only the roles that have one. */
internal fun runBudgetsOf(inputs: List<RunInput.RoleBudget>): Map<String, Long> =
    inputs.mapNotNull { input -> input.budget?.let { input.roleId to it } }.toMap()

/** The tasks of [run] whose system executor has no integration in this runtime, as `openRunMachine` takes them. */
internal fun runUnavailableExecutors(inputs: List<RunInput.Availability>): Set<TaskDefinitionId> =
    inputs.filterNot { it.available }.mapTo(mutableSetOf()) { it.taskId }

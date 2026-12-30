package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.SpendCapKind
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.policy.PolicyDecision
import com.hereliesaz.geministrator.policy.PolicyRequest

/**
 * Drives the run machine for the coordinator's and the engine's passes (docs/RUST-ENGINE-RUNLOOP.md, defaults 48 and 60). Each pass
 * takes the run's machine from [machines], which brings it up to the run as it stands, so a run changed outside the cycle (a keeper
 * command, an edit, a gate decision) is never out of step with it. A pass sends the inputs it reads and nothing else.
 */
internal class RunMachineDriver(val machines: RunMachines = RunMachines()) {
    /** What the deadline pass did: the run with every clock stepped, and the creatures it stopped (their sessions are Kotlin's to stop). */
    data class DeadlineOutcome(val run: WorkflowRun, val hardStopped: Set<TaskDefinitionId>)

    /**
     * `DeadlineReducer.reduce` as a machine step: the clocks stepped, the soft marks set once, a creature past its hard point marked
     * Failed with the timed-out wording and counted in `timedOutAttempts`. [progressAt] is a session's last sign of life and [allowance]
     * the queen's own figure for a creature with no clock for this attempt.
     */
    fun deadlines(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        nowEpochMillis: Long,
        progressAt: (TaskDefinitionId) -> Long?,
        allowance: (TaskDefinition, TaskRun) -> Allowance,
    ): DeadlineOutcome {
        val flags = runFlagsInput(run)
        val inputs = listOf<RunInput>(RunInput.Tick(nowEpochMillis), flags) + runClockInputs(definition, run, progressAt, allowance)
        val result = machines.open(RunOpening(definition, run, paused = flags.paused, spendStopped = flags.spendStopped)).use { machine ->
            machine.step(inputs, RunPasses.DEADLINES)
        }
        val hardStopped = result.effects
            .filterIsInstance<RunEffect.CancelSession>()
            .filter { it.why == RunStopCause.Deadline }
            .mapTo(linkedSetOf()) { it.taskId }
        if (result.changes.isEmpty()) return DeadlineOutcome(run, hardStopped)
        val tasks = definition.tasks.associateBy { it.id }
        val next = run.taskRuns.toMutableMap()
        for (change in result.changes) {
            val before = next[change.taskId] ?: continue
            var taskRun = before
            change.status?.let { taskRun = taskRun.copy(status = it) }
            change.timedOutAttempts?.let { taskRun = taskRun.copy(timedOutAttempts = it) }
            change.clock?.let { taskRun = taskRun.copy(clock = it) }
            if (change.clockCleared) taskRun = taskRun.copy(clock = null)
            val clock = taskRun.clock
            if (change.taskId in hardStopped && clock != null) {
                val allowed = DeadlinePolicy.effective(tasks[change.taskId]?.timeLimit ?: continue, ActiveClock.auto(clock)).millis
                taskRun = taskRun.copy(progressMessage = DeadlineReducer.timedOutMessage(clock.activeMillisAtEnd ?: 0L, allowed))
            }
            next[change.taskId] = taskRun
        }
        return DeadlineOutcome(run.copy(taskRuns = next), hardStopped)
    }

    /**
     * `releaseRoleBudgetHolds` as a machine step: a task parked for a spent role budget is Ready again once its role has budget (the
     * keeper raised or cleared it). The run goes back to Running unless it waits on the keeper or ended.
     */
    fun releaseBudgetHolds(engine: WorkflowEngine, definition: WorkflowDefinition, run: WorkflowRun, nowEpochMillis: Long): WorkflowRun {
        if (run.taskRuns.values.none { it.isHeldForRoleBudget() }) return run
        val budgets = runBudgetInputs(engine, definition, run)
        val inputs = listOf<RunInput>(RunInput.Tick(nowEpochMillis)) + budgets
        val result = machines.open(RunOpening(definition, run, roleBudgets = runBudgetsOf(budgets))).use { machine ->
            machine.step(inputs, RunPasses.BUDGET_HOLDS)
        }
        val released = result.changes.filter { it.status == TaskRunStatus.Ready }
        if (released.isEmpty()) return run
        val next = run.taskRuns.toMutableMap()
        for (change in released) {
            val taskRun = next[change.taskId] ?: continue
            next[change.taskId] = taskRun.copy(status = TaskRunStatus.Ready, blockingReason = null, progressMessage = null)
        }
        val status = if (run.status == WorkflowRunStatus.AwaitingHuman || run.status.isTerminal()) run.status else WorkflowRunStatus.Running
        return run.copy(status = status, taskRuns = next, updatedAtEpochMillis = nowEpochMillis)
    }

    /** What the availability pass did: the run with its system tasks parked or released, and the tasks whose effect may already have happened. */
    data class AvailabilityOutcome(val run: WorkflowRun, val uncertain: List<TaskDefinitionId>)

    /**
     * Parks the system tasks whose integration this runtime does not have, and releases the ones it has again (`AVAILABILITY`).
     * [availability] is what [runAvailabilityInputs] gathered, and [parkedBecause] words a parked task's reason. A task that was
     * dispatched, declares an effect and has no remote run to ask about is [AvailabilityOutcome.uncertain]: the caller takes it to
     * the keeper, and the run here still holds it as it was.
     */
    fun availability(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        availability: List<RunInput.Availability>,
        nowEpochMillis: Long,
        parkedBecause: (TaskDefinitionId) -> String,
    ): AvailabilityOutcome {
        if (availability.isEmpty()) return AvailabilityOutcome(run, emptyList())
        val opening = RunOpening(definition, run, unavailableExecutors = runUnavailableExecutors(availability))
        val result = machines.open(opening).use { machine ->
            machine.step(listOf(RunInput.Tick(nowEpochMillis)), RunPasses.AVAILABILITY)
        }
        val uncertain = result.effects.filterIsInstance<RunEffect.EnsureGate>().map { it.taskId }
        val next = run.taskRuns.toMutableMap()
        for (change in result.changes) {
            val taskRun = next[change.taskId] ?: continue
            val status = change.status ?: continue
            next[change.taskId] = when (status) {
                TaskRunStatus.Blocked -> taskRun.copy(
                    status = TaskRunStatus.Blocked,
                    blockingReason = BlockingReason(WorkflowRunFactory.EXECUTOR_INTEGRATION_UNAVAILABLE, parkedBecause(change.taskId)),
                    progress = null,
                    progressMessage = null,
                )
                TaskRunStatus.Ready, TaskRunStatus.Running -> taskRun.copy(status = status, blockingReason = null)
                // Uncertain: escalated by the caller, with its own words and journal.
                else -> continue
            }
        }
        if (next == run.taskRuns) return AvailabilityOutcome(run, uncertain)
        return AvailabilityOutcome(run.copy(taskRuns = next, updatedAtEpochMillis = nowEpochMillis), uncertain)
    }

    /**
     * `WorkflowRunFactory.refreshReadiness` as machine steps: the blocked tasks their dependencies release or can never release are
     * settled to a fixed point inside the machine (`SETTLE`); a task Kotlin may veto (`CheckRelease`) is answered with [releaseVeto]'s
     * verdict (`Release` or `Veto`), and the machine settles what that opens. Each non-allow policy decision goes to [onPolicyDecision].
     * [undecidedFailures] are failures whose policy has not run: for what waits on them they still count as working.
     */
    fun settle(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        nowEpochMillis: Long,
        undecidedFailures: Set<TaskDefinitionId>,
        onPolicyDecision: (PolicyRequest, PolicyDecision) -> Unit,
    ): WorkflowRun {
        if (run.taskRuns.values.none { it.status == TaskRunStatus.Blocked }) return run
        val tasks = definition.tasks.associateBy { it.id }
        val changes = LinkedHashMap<TaskDefinitionId, RunTaskChange>()
        machines.open(RunOpening(definition, run, undecidedFailures = undecidedFailures)).use { machine ->
            var inputs = listOf<RunInput>(RunInput.Tick(nowEpochMillis))
            while (true) {
                val result = machine.step(inputs, RunPasses.SETTLE)
                for (change in result.changes) {
                    changes[change.taskId] = changes[change.taskId]?.merge(change) ?: change
                }
                val asked = result.effects.filterIsInstance<RunEffect.CheckRelease>()
                if (asked.isEmpty()) break
                inputs = asked.map { effect ->
                    val id = effect.taskId
                    val task = tasks[id]
                    val veto = task?.let {
                        WorkflowRunFactory.releaseVeto(definition, run, it, effect.granted, onPolicyDecision)
                    }
                    if (veto == null) RunInput.Release(id) else RunInput.Veto(id, veto.code, veto.message, veto.cancel)
                }
            }
        }
        if (changes.isEmpty()) return run
        val next = run.taskRuns.toMutableMap()
        for ((id, change) in changes) {
            val before = next[id] ?: continue
            val code = change.code
            val reason = when {
                code == null -> before.blockingReason
                code.isEmpty() -> null
                else -> BlockingReason(
                    code,
                    change.message?.takeIf { it.isNotEmpty() }
                        ?: if (code == WorkflowRunFactory.CONDITION_NOT_MET) WorkflowRunFactory.CONDITION_NOT_MET_MESSAGE else "",
                )
            }
            val after = before.copy(status = change.status ?: before.status, blockingReason = reason)
            if (after != before) next[id] = after
        }
        if (next == run.taskRuns) return run
        return run.copy(taskRuns = next, updatedAtEpochMillis = nowEpochMillis)
    }

    /**
     * `SpendCircuitBreakers`' run-cost and hourly caps as a machine step (`SPEND`): the caps and what was spent cross as whole
     * micro-dollars, the machine says which cap is reached ([RunEffect.SpendStop]), and Kotlin
     * words the trip. [hourly] is null while the hour was not summed.
     */
    fun spendTrip(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        caps: SpendCaps,
        hourly: HourlySpend?,
        nowEpochMillis: Long,
    ): SpendCapTrip? {
        if (caps.runCostCapUsd == null && caps.hourlySpendCapUsd == null) return null
        val inputs = listOf(RunInput.Tick(nowEpochMillis), runSpendingInput(run, caps, hourly))
        val result = machines.open(RunOpening(definition, run)).use { machine -> machine.step(inputs, RunPasses.SPEND) }
        val stop = result.effects.firstNotNullOfOrNull { it as? RunEffect.SpendStop } ?: return null
        return when (stop.cap) {
            RunSpendCap.RunCost -> SpendCapTrip(SpendCapKind.RunCost, requireNotNull(caps.runCostCapUsd), run.knownCostUsd())
            RunSpendCap.RunCostUnknown ->
                SpendCapTrip(SpendCapKind.RunCost, requireNotNull(caps.runCostCapUsd), run.knownCostUsd(), unknownCost = true)
            RunSpendCap.Hourly -> {
                val cap = requireNotNull(caps.hourlySpendCapUsd)
                val known = requireNotNull(hourly).knownUsd
                SpendCapTrip(SpendCapKind.HourlySpend, cap, known, unknownCost = usdMicros(known) < usdMicros(cap))
            }
        }
    }
}

/** [other] over this change: a field it sets replaces the one here. */
private fun RunTaskChange.merge(other: RunTaskChange): RunTaskChange = copy(
    status = other.status ?: status,
    code = other.code ?: code,
    message = other.message ?: message,
)

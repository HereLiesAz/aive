package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
<<<<<<< HEAD
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
=======
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
>>>>>>> origin/main

/**
 * Drives the run machine for the passes `cycleLocked` has moved onto it (docs/RUST-ENGINE-RUNLOOP.md, default 48). One machine is
 * opened over the run each time a pass is asked for and closed after the step, so a run changed outside the cycle (a keeper command,
 * an edit, a gate decision) is never out of step with it; the machine holds nothing between cycles, and a pass asks for the inputs it
 * reads and nothing else. A later pass that needs the machine to remember an effect it asked (dispatch) keeps one machine open for
 * the cycle instead.
 */
internal object RunMachineDriver {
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
        val result = openRunMachine(definition, run, paused = flags.paused, spendStopped = flags.spendStopped).use { machine ->
            machine.step(inputs, RunPasses.DEADLINES)
        }
        val hardStopped = result.effects
            .filter { it.kind == "CancelSession" && it.cause == "deadline" }
            .mapTo(linkedSetOf()) { TaskDefinitionId(it.taskId) }
        if (result.changes.isEmpty()) return DeadlineOutcome(run, hardStopped)
        val tasks = definition.tasks.associateBy { it.id }
        val next = run.taskRuns.toMutableMap()
        for (change in result.changes) {
            val before = next[change.taskId] ?: continue
            var taskRun = before
            change.status?.let { taskRun = taskRun.copy(status = it) }
            change.timedOutAttempts?.let { taskRun = taskRun.copy(timedOutAttempts = it) }
            change.clock?.let { taskRun = taskRun.copy(clock = it) }
            val clock = taskRun.clock
            if (change.taskId in hardStopped && clock != null) {
                val allowed = DeadlinePolicy.effective(tasks[change.taskId]?.timeLimit ?: continue, ActiveClock.auto(clock)).millis
                taskRun = taskRun.copy(progressMessage = DeadlineReducer.timedOutMessage(clock.activeMillisAtEnd ?: 0L, allowed))
            }
            next[change.taskId] = taskRun
        }
        return DeadlineOutcome(run.copy(taskRuns = next), hardStopped)
    }
<<<<<<< HEAD

    /**
     * `releaseRoleBudgetHolds` as a machine step: a task parked for a spent role budget is Ready again once its role has budget (the
     * keeper raised or cleared it). The run goes back to Running unless it waits on the keeper or ended.
     */
    fun releaseBudgetHolds(engine: WorkflowEngine, definition: WorkflowDefinition, run: WorkflowRun, nowEpochMillis: Long): WorkflowRun {
        if (run.taskRuns.values.none { it.isHeldForRoleBudget() }) return run
        val budgets = runBudgetInputs(engine, definition, run)
        val inputs = listOf<RunInput>(RunInput.Tick(nowEpochMillis)) + budgets
        val result = openRunMachine(definition, run, roleBudgets = runBudgetsOf(budgets)).use { machine ->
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
=======
>>>>>>> origin/main
}

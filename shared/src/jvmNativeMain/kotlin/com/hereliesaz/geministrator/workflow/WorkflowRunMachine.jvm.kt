package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveExecutor
import java.util.concurrent.atomic.AtomicLong
import uniffi.aive_ffi.ConditionKind
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.NativeRunMachine
import com.hereliesaz.geministrator.domain.TaskClock
import com.hereliesaz.geministrator.domain.TimeLimit
import uniffi.aive_ffi.ClockFact
import uniffi.aive_ffi.ExecutorKind
import uniffi.aive_ffi.TimeLimitKind
import uniffi.aive_ffi.ProviderLimitFact
import uniffi.aive_ffi.RoleBudgetFact
import uniffi.aive_ffi.RunConfigFacts
import uniffi.aive_ffi.RunArtifact
import uniffi.aive_ffi.RunFresh
import uniffi.aive_ffi.RunRestore
import uniffi.aive_ffi.RunMachineTask
import uniffi.aive_ffi.RunObservation
import uniffi.aive_ffi.RunReopen
import uniffi.aive_ffi.SessionStatusKind
import uniffi.aive_ffi.VerdictKind
import uniffi.aive_ffi.RunStepInput
import uniffi.aive_ffi.RunTakeoverFact
import uniffi.aive_ffi.SpendCapReached
import uniffi.aive_ffi.StopCauseKind
import uniffi.aive_ffi.TaskRunStatusKind
import uniffi.aive_ffi.UsageReportKind
import uniffi.aive_ffi.WorkflowRunStatusKind

/** How many calls into the run machine the process has made (section 9 of docs/RUST-ENGINE-RUNLOOP.md). */
internal object RunMachineCrossings {
    private val calls = AtomicLong()
    val count: Long get() = calls.get()
    fun record() {
        calls.incrementAndGet()
    }
}

internal actual fun openRunMachine(opening: RunOpening): RunMachineHandle {
    NativeCore.require()
    RunMachineCrossings.record()
    return NativeRunHandle(
        NativeRunMachine.open(
            nativeRunStatus(opening.run.status),
            nativeTasks(opening, opening.run.taskRuns.keys),
            nativeBudgets(opening),
            nativeConfig(opening),
        ),
    )
}

/** The tasks named by [ids], each with everything the machine is told of it, in run order. */
private fun nativeTasks(opening: RunOpening, ids: Set<TaskDefinitionId>): List<RunMachineTask> {
    if (ids.isEmpty()) return emptyList()
    val definitions = opening.definition.tasks.associateBy { it.id }
    return opening.run.taskRuns.filterKeys { it in ids }.map { (id, taskRun) -> nativeTask(opening, id, taskRun, definitions[id]) }
}

private fun nativeBudgets(opening: RunOpening): List<RoleBudgetFact> =
    opening.roleBudgets.map { (role, budget) -> RoleBudgetFact(role, budget.toULong()) }

private fun nativeConfig(opening: RunOpening): RunConfigFacts {
    val policy = opening.definition.concurrencyPolicy
    return RunConfigFacts(
        maxConcurrent = policy.maxConcurrentTasks.toUInt(),
        providerLimits = policy.perProviderLimits.map { (id, limit) -> ProviderLimitFact(id.value, limit.toUInt()) },
        paused = opening.paused,
        spendStopped = opening.spendStopped,
        takeovers = opening.run.takeovers.map {
            RunTakeoverFact(
                BuiltInRoles.Antagonist.id.value, it.hostRoleId.value, it.antagonistTokenCeiling?.toULong(), it.hostTokensSpentAtGrant.toULong(),
                it.seat.coerceAtLeast(0).toUInt(),
            )
        },
    )
}

private fun nativeTask(opening: RunOpening, id: TaskDefinitionId, taskRun: TaskRun, task: TaskDefinition?): RunMachineTask {
    val condition = task?.condition
    return RunMachineTask(
        id = id.value,
        status = nativeStatus(taskRun.status),
        attempt = taskRun.attempt.toUInt(),
        code = taskRun.blockingReason?.code.orEmpty(),
        message = taskRun.blockingReason?.message.orEmpty(),
        undecidedFailure = id in opening.undecidedFailures,
        dependsOn = task?.dependsOn?.map { it.value }.orEmpty(),
        condition = when (condition) {
            is TaskCondition.OnAnyOutcome -> ConditionKind.ON_ANY_OUTCOME
            is TaskCondition.OnFailure -> ConditionKind.ON_FAILURE
            else -> ConditionKind.ALWAYS
        },
        conditionTarget = when (condition) {
            is TaskCondition.OnAnyOutcome -> condition.ofTask.value
            is TaskCondition.OnFailure -> condition.ofTask.value
            else -> null
        },
        humanApproval = task?.executor is TaskExecutor.HumanApproval,
        releaseCheck = task != null && releaseCheckNeeded(task),
        role = taskRun.assignedRoleId?.value.orEmpty(),
        tokens = (taskRun.usage?.totalTokens ?: 0L).toULong(),
        heldAttempts = taskRun.heldAttempts.toUInt(),
        timedOutAttempts = taskRun.timedOutAttempts.toUInt(),
        executor = when (taskRun.executor ?: task?.effectiveExecutor()) {
            is TaskExecutor.RoleAgent -> ExecutorKind.ROLE_AGENT
            is TaskExecutor.HumanApproval -> ExecutorKind.HUMAN_APPROVAL
            else -> if ((taskRun.executor ?: task?.effectiveExecutor())?.isSystemExecutor() == true) ExecutorKind.SYSTEM else ExecutorKind.OTHER
        },
        budgetRole = (taskRun.assignedRoleId ?: task?.roleId)?.value.orEmpty(),
        provider = taskRun.assignedProviderId?.value.orEmpty(),
        providerRun = taskRun.providerRunId?.value.orEmpty(),
        retryNotBefore = taskRun.retryNotBefore,
        estimate = (opening.estimates[id] ?: 0L).toULong(),
        effectful = task?.isEffectfulStep() == true,
        timeLimit = when (val limit = task?.timeLimit) {
            is TimeLimit.Minutes -> TimeLimitKind.Minutes(limit.value.toUInt())
            TimeLimit.Off -> TimeLimitKind.Off
            else -> TimeLimitKind.Auto
        },
        clock = taskRun.clock?.let { c ->
            ClockFact(
                attempt = c.attempt.toUInt(), startedAt = c.startedAtEpochMillis, autoMillis = c.autoMillis, autoHardMillis = c.autoHardMillis,
                waitedMillis = c.waitedMillis, waitingSince = c.waitingSinceEpochMillis, lastSeen = c.lastSeenEpochMillis,
                progressAt = c.progressAtEpochMillis, softAt = c.softAtEpochMillis, activeAtEnd = c.activeMillisAtEnd,
            )
        },
        progressAt = null,
        autoMillis = 0L,
        autoHardMillis = 0L,
        awaits = false,
        externalRun = taskRun.externalRunId.orEmpty(),
        unavailable = id in opening.unavailableExecutors,
        allowance = allowanceOf(task)?.toULong(),
        artifacts = taskRun.artifacts.map { RunArtifact(it.id.value, artifactKey(it), it.metadata[ARTIFACT_NOT_PASSED_METADATA] != null) },
    )
}

private class NativeRunHandle(private val machine: NativeRunMachine) : RunMachineHandle {
    override fun step(inputs: List<RunInput>, passes: Int, reopen: RunReopening?): RunStepResult {
        RunMachineCrossings.record()
        val out = try {
            machine.stepPasses(
                reopen?.let { (opening, changed) ->
                    RunReopen(nativeRunStatus(opening.run.status), nativeTasks(opening, changed), nativeBudgets(opening), nativeConfig(opening))
                },
                inputs.map {
                    when (it) {
                        is RunInput.Tick -> RunStepInput.Tick(it.nowEpochMillis)
                        is RunInput.Reconcile -> RunStepInput.Reconcile(
                            RunObservation(
                                task = it.taskId.value,
                                status = when (it.status) {
                                    ManagedSessionStatus.Planning -> SessionStatusKind.PLANNING
                                    ManagedSessionStatus.AwaitingApproval -> SessionStatusKind.AWAITING_APPROVAL
                                    ManagedSessionStatus.Running -> SessionStatusKind.RUNNING
                                    ManagedSessionStatus.Completed -> SessionStatusKind.COMPLETED
                                    ManagedSessionStatus.Failed -> SessionStatusKind.FAILED
                                    ManagedSessionStatus.Unknown -> SessionStatusKind.UNKNOWN
                                },
                                verdict = when (it.verdict) {
                                    RunVerdict.Pass -> VerdictKind.PASS
                                    RunVerdict.GateTurnedBack -> VerdictKind.GATE_TURNED_BACK
                                    RunVerdict.ContractViolated -> VerdictKind.CONTRACT_VIOLATED
                                    RunVerdict.Rejected -> VerdictKind.REJECTED
                                },
                                message = it.message,
                                usage = it.usageTokens?.toULong(),
                                artifacts = it.artifacts.map { a -> RunArtifact(a.id, a.key, a.notPassed) },
                            ),
                        )
                        is RunInput.RoleBudget -> RunStepInput.RoleBudget(it.roleId, it.budget?.toULong())
                        is RunInput.Stopped -> RunStepInput.Stopped(it.taskId.value, it.usageTokens?.toULong(), it.refusal)
                        is RunInput.Clock -> RunStepInput.Clock(it.taskId.value, it.progressAt, it.autoMillis, it.autoHardMillis, it.awaits)
                        is RunInput.Spending -> RunStepInput.Spending(
                            it.runCostCapMicros, it.hourlyCapMicros, it.runKnownMicros, it.runUnpriced, it.hourlyKnownMicros, it.hourlyUnpriced,
                        )
                        is RunInput.Availability -> RunStepInput.Availability(it.taskId.value, it.available)
                        is RunInput.ExecutorObserved -> RunStepInput.ExecutorObserved(it.taskId.value, nativeStatus(it.status), it.externalRunId)
                        is RunInput.Flags -> RunStepInput.Flags(it.paused, it.spendStopped)
                        is RunInput.Prepared -> RunStepInput.Prepared(it.taskId.value, it.providerId, it.estimateTokens.toULong(), it.planGate)
                        is RunInput.Drafted -> RunStepInput.Drafted(it.taskId.value, it.spentTokens?.toULong(), it.plan)
                        is RunInput.DraftFailed -> RunStepInput.DraftFailed(it.taskId.value, it.spentTokens?.toULong())
                        is RunInput.Started -> RunStepInput.Started(it.taskId.value, it.providerId, it.providerRunId)
                        is RunInput.PrepareFailed -> RunStepInput.PrepareFailed(it.taskId.value)
                        is RunInput.Refused -> RunStepInput.Refused(it.taskId.value)
                        is RunInput.Keeper -> RunStepInput.Keeper(
                            when (val c = it.command) {
                                is RunCommand.ApprovePlanGate -> uniffi.aive_ffi.RunCommand.ApprovePlanGate(c.taskId.value, c.enginePlanGate)
                                is RunCommand.ResolveEscalation -> uniffi.aive_ffi.RunCommand.ResolveEscalation(c.taskId.value, c.approved)
                                is RunCommand.EscalateTimedOut -> uniffi.aive_ffi.RunCommand.EscalateTimedOut(c.taskId.value, c.reason)
                                is RunCommand.EscalateOutcomeUncertain -> uniffi.aive_ffi.RunCommand.EscalateOutcomeUncertain(c.taskId.value, c.reason)
                                is RunCommand.CompleteHumanApproval -> uniffi.aive_ffi.RunCommand.CompleteHumanApproval(c.taskId.value)
                                RunCommand.Cancel -> uniffi.aive_ffi.RunCommand.Cancel
                                RunCommand.Pause -> uniffi.aive_ffi.RunCommand.Pause
                                RunCommand.Resume -> uniffi.aive_ffi.RunCommand.Resume
                                is RunCommand.LiftSpend -> uniffi.aive_ffi.RunCommand.LiftSpend(
                                    c.restores.map { r -> RunRestore(r.taskId.value, nativeStatus(r.status), r.code, r.message, r.resumeAsRetry) },
                                )
                                is RunCommand.Rewind -> uniffi.aive_ffi.RunCommand.Rewind(
                                    c.fresh.map { f -> RunFresh(f.taskId.value, nativeStatus(f.status), f.code, f.message, f.roleId, f.stoppedTokens.toULong()) },
                                )
                            },
                        )
                        is RunInput.Undecided -> RunStepInput.Undecided(it.taskId.value)
                        is RunInput.Decided -> RunStepInput.Decided(it.taskId.value)
                        is RunInput.Observed -> RunStepInput.Observed(it.taskId.value, nativeStatus(it.status))
                        is RunInput.Release -> RunStepInput.Release(it.taskId.value)
                        is RunInput.Veto -> RunStepInput.Veto(it.taskId.value, it.code, it.message, it.cancel)
                    }
                },
                passes.toUInt(),
            )
        } catch (refused: FfiException.Run) {
            val reason = refused.reason
            if (reason.startsWith("Illegal task transition") || reason.endsWith("is not in the run") || reason.endsWith("is already finished") || reason.endsWith("is not a human approval gate") || reason.endsWith("has no question pending")) {
                throw IllegalArgumentException(reason)
            }
            throw NativeCoreUnavailable("the native core refused the call: $reason", refused)
        }
        return RunStepResult(
            changes = out.deltas.map {
                RunTaskChange(
                    taskId = TaskDefinitionId(it.task), status = it.status?.let(::runStatusOf), code = it.code, message = it.message,
                    attempt = it.attempt?.toInt(), heldAttempts = it.heldAttempts?.toInt(), timedOutAttempts = it.timedOutAttempts?.toInt(),
                    tokens = it.tokens?.toLong(), providerId = it.provider, providerRunId = it.providerRun, externalRunId = it.externalRun,
                    clock = it.clock?.let { c ->
                        TaskClock(
                            attempt = c.attempt.toInt(), startedAtEpochMillis = c.startedAt, autoMillis = c.autoMillis, autoHardMillis = c.autoHardMillis,
                            waitedMillis = c.waitedMillis, waitingSinceEpochMillis = c.waitingSince, lastSeenEpochMillis = c.lastSeen,
                            progressAtEpochMillis = c.progressAt, softAtEpochMillis = c.softAt, activeMillisAtEnd = c.activeAtEnd,
                        )
                    },
                    clockCleared = it.clockCleared,
                    artifactIds = it.artifactIds,
                )
            },
            runStatus = out.runStatus?.let(::workflowStatusOf),
            entries = out.events.map(::journalEntryOf),
            effects = out.effects.map(::effectOf),
            persist = out.persist,
        )
    }

    override fun snapshot(): String {
        RunMachineCrossings.record()
        return machine.snapshot()
    }

    override fun close() {
        machine.close()
    }
}

private fun journalEntryOf(event: uniffi.aive_ffi.RunEvent): RunJournalEntry = when (event) {
    uniffi.aive_ffi.RunEvent.WorkflowCompleted -> RunJournalEntry.WorkflowCompleted
    uniffi.aive_ffi.RunEvent.WorkflowCancelled -> RunJournalEntry.WorkflowCancelled
    uniffi.aive_ffi.RunEvent.WorkflowFailed -> RunJournalEntry.WorkflowFailed
    is uniffi.aive_ffi.RunEvent.TaskCompleted -> RunJournalEntry.TaskCompleted(TaskDefinitionId(event.task))
    is uniffi.aive_ffi.RunEvent.TaskCancelled -> RunJournalEntry.TaskCancelled(TaskDefinitionId(event.task))
    is uniffi.aive_ffi.RunEvent.TaskFailed -> RunJournalEntry.TaskFailed(TaskDefinitionId(event.task))
    is uniffi.aive_ffi.RunEvent.HumanDecisionRequired -> RunJournalEntry.HumanDecisionRequired(
        TaskDefinitionId(event.task),
        when (val decision = event.decision) {
            uniffi.aive_ffi.RunDecision.HumanApproval -> RunDecision.HumanApproval
            uniffi.aive_ffi.RunDecision.PlanGate -> RunDecision.PlanGate
            is uniffi.aive_ffi.RunDecision.Escalated -> RunDecision.Escalated(escalationOf(decision.why))
        },
    )
    is uniffi.aive_ffi.RunEvent.TaskEscalated -> RunJournalEntry.TaskEscalated(TaskDefinitionId(event.task), escalationOf(event.why))
    is uniffi.aive_ffi.RunEvent.AgentAssigned -> RunJournalEntry.AgentAssigned(TaskDefinitionId(event.task), RoleDefinitionId(event.role))
    is uniffi.aive_ffi.RunEvent.ExecutorAssigned -> RunJournalEntry.ExecutorAssigned(TaskDefinitionId(event.task))
    is uniffi.aive_ffi.RunEvent.TaskStarted -> RunJournalEntry.TaskStarted(TaskDefinitionId(event.task), event.attempt.toInt())
    is uniffi.aive_ffi.RunEvent.ProviderUsageRecorded -> RunJournalEntry.ProviderUsageRecorded(
        TaskDefinitionId(event.task),
        when (event.report) {
            UsageReportKind.OBSERVED -> RunUsageReport.Observed
            UsageReportKind.STOPPED -> RunUsageReport.Stopped
        },
    )
    is uniffi.aive_ffi.RunEvent.VerificationFailed -> RunJournalEntry.VerificationFailed(TaskDefinitionId(event.task), event.reason)
    is uniffi.aive_ffi.RunEvent.ArtifactCreated -> RunJournalEntry.ArtifactCreated(TaskDefinitionId(event.task), event.artifact)
    is uniffi.aive_ffi.RunEvent.ExternalRunCancelFailed ->
        RunJournalEntry.ExternalRunCancelFailed(TaskDefinitionId(event.task), event.runId, event.reason)
}

private fun escalationOf(why: uniffi.aive_ffi.RunEscalation): RunEscalation = when (why) {
    uniffi.aive_ffi.RunEscalation.OutcomeUncertain -> RunEscalation.OutcomeUncertain
    is uniffi.aive_ffi.RunEscalation.Given -> RunEscalation.Given(why.reason)
}

private fun effectOf(effect: uniffi.aive_ffi.RunEffect): RunEffect = when (effect) {
    is uniffi.aive_ffi.RunEffect.Prepare -> RunEffect.Prepare(TaskDefinitionId(effect.task), effect.attempt.toInt())
    is uniffi.aive_ffi.RunEffect.DraftPlan -> RunEffect.DraftPlan(TaskDefinitionId(effect.task), effect.attempt.toInt(), effect.provider)
    is uniffi.aive_ffi.RunEffect.StartSession ->
        RunEffect.StartSession(TaskDefinitionId(effect.task), effect.attempt.toInt(), effect.provider, effect.planning)
    is uniffi.aive_ffi.RunEffect.CancelSession -> RunEffect.CancelSession(
        TaskDefinitionId(effect.task), effect.attempt.toInt(),
        when (effect.why) {
            StopCauseKind.DEADLINE -> RunStopCause.Deadline
            StopCauseKind.ROLE_BUDGET -> RunStopCause.RoleBudget
            StopCauseKind.ALLOWANCE -> RunStopCause.Allowance
        },
    )
    is uniffi.aive_ffi.RunEffect.CheckRelease -> RunEffect.CheckRelease(TaskDefinitionId(effect.task), effect.attempt.toInt(), effect.granted)
    is uniffi.aive_ffi.RunEffect.DispatchExecutor -> RunEffect.DispatchExecutor(TaskDefinitionId(effect.task), effect.attempt.toInt())
    is uniffi.aive_ffi.RunEffect.PollExecutor -> RunEffect.PollExecutor(TaskDefinitionId(effect.task), effect.attempt.toInt())
    is uniffi.aive_ffi.RunEffect.NoteSoftDeadline -> RunEffect.NoteSoftDeadline(TaskDefinitionId(effect.task), effect.attempt.toInt())
    is uniffi.aive_ffi.RunEffect.EnsureGate -> RunEffect.EnsureGate(TaskDefinitionId(effect.task), effect.attempt.toInt())
    is uniffi.aive_ffi.RunEffect.SpendStop -> RunEffect.SpendStop(
        when (effect.cap) {
            SpendCapReached.RUN_COST -> RunSpendCap.RunCost
            SpendCapReached.RUN_COST_UNKNOWN -> RunSpendCap.RunCostUnknown
            SpendCapReached.HOURLY -> RunSpendCap.Hourly
        },
    )
}

internal fun nativeRunStatus(status: WorkflowRunStatus): WorkflowRunStatusKind = when (status) {
    WorkflowRunStatus.Created -> WorkflowRunStatusKind.CREATED
    WorkflowRunStatus.Running -> WorkflowRunStatusKind.RUNNING
    WorkflowRunStatus.AwaitingHuman -> WorkflowRunStatusKind.AWAITING_HUMAN
    WorkflowRunStatus.Completed -> WorkflowRunStatusKind.COMPLETED
    WorkflowRunStatus.Failed -> WorkflowRunStatusKind.FAILED
    WorkflowRunStatus.Cancelled -> WorkflowRunStatusKind.CANCELLED
}

private fun workflowStatusOf(kind: WorkflowRunStatusKind): WorkflowRunStatus = when (kind) {
    WorkflowRunStatusKind.CREATED -> WorkflowRunStatus.Created
    WorkflowRunStatusKind.RUNNING -> WorkflowRunStatus.Running
    WorkflowRunStatusKind.AWAITING_HUMAN -> WorkflowRunStatus.AwaitingHuman
    WorkflowRunStatusKind.COMPLETED -> WorkflowRunStatus.Completed
    WorkflowRunStatusKind.FAILED -> WorkflowRunStatus.Failed
    WorkflowRunStatusKind.CANCELLED -> WorkflowRunStatus.Cancelled
}

internal fun runStatusOf(kind: TaskRunStatusKind): TaskRunStatus = when (kind) {
    TaskRunStatusKind.CREATED -> TaskRunStatus.Created
    TaskRunStatusKind.BLOCKED -> TaskRunStatus.Blocked
    TaskRunStatusKind.READY -> TaskRunStatus.Ready
    TaskRunStatusKind.PLANNING -> TaskRunStatus.Planning
    TaskRunStatusKind.AWAITING_APPROVAL -> TaskRunStatus.AwaitingApproval
    TaskRunStatusKind.RUNNING -> TaskRunStatus.Running
    TaskRunStatusKind.VERIFYING -> TaskRunStatus.Verifying
    TaskRunStatusKind.RETRYING -> TaskRunStatus.Retrying
    TaskRunStatusKind.COMPLETED -> TaskRunStatus.Completed
    TaskRunStatusKind.FAILED -> TaskRunStatus.Failed
    TaskRunStatusKind.ESCALATED -> TaskRunStatus.Escalated
    TaskRunStatusKind.CANCELLED -> TaskRunStatus.Cancelled
}

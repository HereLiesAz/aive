package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import java.util.concurrent.atomic.AtomicLong
import uniffi.aive_ffi.ConditionKind
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.NativeRunMachine
import uniffi.aive_ffi.RunMachineTask
import uniffi.aive_ffi.RunStepInput
import uniffi.aive_ffi.TaskRunStatusKind
import uniffi.aive_ffi.WorkflowRunStatusKind

/** How many calls into the run machine the process has made (slice 0's counter; the baseline of section 9 of docs/RUST-ENGINE-RUNLOOP.md). */
internal object RunMachineCrossings {
    private val calls = AtomicLong()
    val count: Long get() = calls.get()
    fun record() {
        calls.incrementAndGet()
    }
}

internal actual fun openRunMachine(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    undecidedFailures: Set<TaskDefinitionId>,
): RunMachineHandle {
    NativeCore.require()
    val definitions = definition.tasks.associateBy { it.id }
    val tasks = run.taskRuns.map { (id, taskRun) ->
        val task = definitions[id]
        val condition = task?.condition
        RunMachineTask(
            id = id.value,
            status = nativeStatus(taskRun.status),
            attempt = taskRun.attempt.toUInt(),
            code = taskRun.blockingReason?.code.orEmpty(),
            message = taskRun.blockingReason?.message.orEmpty(),
            undecidedFailure = id in undecidedFailures,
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
        )
    }
    RunMachineCrossings.record()
    return NativeRunHandle(NativeRunMachine.open(nativeRunStatus(run.status), tasks))
}

private class NativeRunHandle(private val machine: NativeRunMachine) : RunMachineHandle {
    override fun step(inputs: List<RunInput>): RunStepResult {
        RunMachineCrossings.record()
        val out = try {
            machine.step(
                inputs.map {
                    when (it) {
                        is RunInput.Tick -> RunStepInput.Tick(it.nowEpochMillis)
                        is RunInput.Undecided -> RunStepInput.Undecided(it.taskId.value)
                        is RunInput.Decided -> RunStepInput.Decided(it.taskId.value)
                        is RunInput.Observed -> RunStepInput.Observed(it.taskId.value, nativeStatus(it.status))
                        is RunInput.Release -> RunStepInput.Release(it.taskId.value)
                        is RunInput.Veto -> RunStepInput.Veto(it.taskId.value, it.code, it.message, it.cancel)
                    }
                },
            )
        } catch (refused: FfiException.Run) {
            val reason = refused.reason
            if (reason.startsWith("Illegal task transition") || reason.endsWith("is not in the run") || reason.endsWith("has no question pending")) {
                throw IllegalArgumentException(reason)
            }
            throw NativeCoreUnavailable("the native core refused the call: $reason", refused)
        }
        return RunStepResult(
            changes = out.deltas.map {
                RunTaskChange(TaskDefinitionId(it.task), it.status?.let(::runStatusOf), it.code, it.message)
            },
            runStatus = out.runStatus?.let(::workflowStatusOf),
            entries = out.events.map { RunJournalEntry(it.kind, it.task) },
            effects = out.effects.map { RunEffect(it.kind, it.task, it.attempt.toInt()) },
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

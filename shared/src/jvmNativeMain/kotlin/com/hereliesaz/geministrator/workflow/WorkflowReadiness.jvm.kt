package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import uniffi.aive_ffi.BlockedBy
import uniffi.aive_ffi.ConditionKind
import uniffi.aive_ffi.DefinitionFacts
import uniffi.aive_ffi.RunStateFacts
import uniffi.aive_ffi.RunTaskFacts
import uniffi.aive_ffi.SettlementKind
import uniffi.aive_ffi.TaskRunStatusKind
import uniffi.aive_ffi.settleTaskReadiness

internal actual fun settleDependencies(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    undecidedFailures: Set<TaskDefinitionId>,
): Map<TaskDefinitionId, DependencySettlement> {
    NativeCore.require()
    val definitions = definition.tasks.associateBy { it.id }
    // The run's tasks in run order (the order the answer comes back in), then the definitions the run has no entry for.
    val facts = run.taskRuns.map { (id, taskRun) ->
        RunTaskFacts(id = id.value, run = runFacts(taskRun, id in undecidedFailures), definition = definitions[id]?.let(::definitionFacts))
    } + definitions.filterKeys { it !in run.taskRuns }.map { (id, task) ->
        RunTaskFacts(id = id.value, run = null, definition = definitionFacts(task))
    }
    return settleTaskReadiness(facts).associate { settlement ->
        TaskDefinitionId(settlement.task) to DependencySettlement(
            met = settlement.kind == SettlementKind.MET,
            unreachable = settlement.kind == SettlementKind.UNREACHABLE,
            grantedApprovalAncestor = settlement.grantedApprovalAncestor,
        )
    }
}

private fun runFacts(taskRun: TaskRun, undecidedFailure: Boolean) = RunStateFacts(
    status = nativeStatus(taskRun.status),
    why = when (taskRun.blockingReason?.code) {
        WorkflowRunFactory.EXECUTOR_INTEGRATION_UNAVAILABLE, ROLE_BUDGET_SPENT, SPEND_CAP_STOP, OUTPUT_QUARANTINE_PENDING -> BlockedBy.HELD
        WorkflowRunFactory.CONDITION_NOT_MET -> BlockedBy.CONDITION_NOT_MET
        WorkflowRunFactory.APPROVAL_NOT_GRANTED -> BlockedBy.APPROVAL_NOT_GRANTED
        OPTIONAL_STEP_SKIPPED -> BlockedBy.OPTIONAL_SKIPPED
        else -> BlockedBy.OTHER
    },
    undecidedFailure = undecidedFailure,
)

private fun definitionFacts(task: TaskDefinition): DefinitionFacts {
    val condition = task.condition
    return DefinitionFacts(
        dependsOn = task.dependsOn.map { it.value },
        condition = when (condition) {
            is TaskCondition.Always -> ConditionKind.ALWAYS
            is TaskCondition.OnAnyOutcome -> ConditionKind.ON_ANY_OUTCOME
            is TaskCondition.OnFailure -> ConditionKind.ON_FAILURE
        },
        conditionTarget = when (condition) {
            is TaskCondition.Always -> null
            is TaskCondition.OnAnyOutcome -> condition.ofTask.value
            is TaskCondition.OnFailure -> condition.ofTask.value
        },
        humanApproval = task.executor is TaskExecutor.HumanApproval,
    )
}

internal fun nativeStatus(status: TaskRunStatus): TaskRunStatusKind = when (status) {
    TaskRunStatus.Created -> TaskRunStatusKind.CREATED
    TaskRunStatus.Blocked -> TaskRunStatusKind.BLOCKED
    TaskRunStatus.Ready -> TaskRunStatusKind.READY
    TaskRunStatus.Planning -> TaskRunStatusKind.PLANNING
    TaskRunStatus.AwaitingApproval -> TaskRunStatusKind.AWAITING_APPROVAL
    TaskRunStatus.Running -> TaskRunStatusKind.RUNNING
    TaskRunStatus.Verifying -> TaskRunStatusKind.VERIFYING
    TaskRunStatus.Retrying -> TaskRunStatusKind.RETRYING
    TaskRunStatus.Completed -> TaskRunStatusKind.COMPLETED
    TaskRunStatus.Failed -> TaskRunStatusKind.FAILED
    TaskRunStatus.Escalated -> TaskRunStatusKind.ESCALATED
    TaskRunStatus.Cancelled -> TaskRunStatusKind.CANCELLED
}

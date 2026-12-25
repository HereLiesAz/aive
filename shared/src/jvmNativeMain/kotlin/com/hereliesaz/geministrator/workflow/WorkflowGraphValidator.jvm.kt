package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.chat.CHAT_POST_SERVICE
import com.hereliesaz.geministrator.chat.ChatPostStep
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.template.StepInstantiation
import uniffi.aive_ffi.ConditionKind
import uniffi.aive_ffi.GraphFinding
import uniffi.aive_ffi.GraphFindingKind
import uniffi.aive_ffi.InputBindingRecord
import uniffi.aive_ffi.PlacedWork
import uniffi.aive_ffi.TaskFacts
import uniffi.aive_ffi.validateWorkflowGraph as validateWorkflowGraphNative

internal actual fun validateWorkflowGraph(definition: WorkflowDefinition): List<WorkflowValidationError> {
    NativeCore.require()
    return validateWorkflowGraphNative(definition.tasks.map { graphFacts(definition, it) }).map(::graphError)
}

/** What the validator reads of [task]: the policy rules it asks (approval evidence, repository mutation) are decided here. */
private fun graphFacts(definition: WorkflowDefinition, task: TaskDefinition): TaskFacts {
    val condition = task.condition
    val placed = task.executor.withoutPlacement()
    return TaskFacts(
        id = task.id.value,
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
        hasExecutorOrRole = task.executor != null || task.roleId != null,
        humanApproval = task.executor is TaskExecutor.HumanApproval,
        effectful = task.isEffectfulStep(),
        planGate = task.hasPlanGate(),
        placed = when {
            placed is TaskExecutor.RepositoryOperation && placed.isMutation() -> PlacedWork.REPOSITORY_MUTATION
            // The one post of a read-only habit replay needs no approval, so the rule is not told it is a post.
            (placed as? TaskExecutor.ExternalService)?.service == CHAT_POST_SERVICE &&
                !ChatPostStep.isReadReplayPost(definition, task) -> PlacedWork.CHAT_POST
            else -> PlacedWork.OTHER
        },
        inputs = task.contract?.inputs.orEmpty().map { (port, value) ->
            InputBindingRecord(port = port, fromTask = StepInstantiation.boundTask(value)?.value)
        },
    )
}

private fun graphError(finding: GraphFinding): WorkflowValidationError {
    val task = TaskDefinitionId(finding.task)
    return when (finding.kind) {
        GraphFindingKind.DUPLICATE_TASK_ID -> WorkflowValidationError.DuplicateTaskId(task)
        GraphFindingKind.MISSING_DEPENDENCY -> WorkflowValidationError.MissingDependency(task, TaskDefinitionId(finding.other))
        GraphFindingKind.MISSING_CONDITION_TARGET -> WorkflowValidationError.MissingConditionTarget(task, TaskDefinitionId(finding.other))
        GraphFindingKind.MISSING_EXECUTOR -> WorkflowValidationError.MissingExecutor(task)
        GraphFindingKind.MISSING_REPOSITORY_MUTATION_APPROVAL -> WorkflowValidationError.MissingRepositoryMutationApproval(task)
        GraphFindingKind.MISSING_STEP_APPROVAL -> WorkflowValidationError.MissingStepApproval(task)
        GraphFindingKind.UNBOUND_CONTRACT_INPUT -> WorkflowValidationError.UnboundContractInput(task, finding.other)
        GraphFindingKind.SELF_DEPENDENCY -> WorkflowValidationError.SelfDependency(task)
        GraphFindingKind.CYCLE -> WorkflowValidationError.Cycle(finding.cycle.mapTo(linkedSetOf()) { TaskDefinitionId(it) })
    }
}

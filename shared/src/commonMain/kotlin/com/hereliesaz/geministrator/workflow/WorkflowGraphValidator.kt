package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.PortType
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition

sealed interface WorkflowValidationError {
    data class DuplicateTaskId(val taskId: TaskDefinitionId) : WorkflowValidationError
    data class MissingDependency(
        val taskId: TaskDefinitionId,
        val missingDependencyId: TaskDefinitionId,
    ) : WorkflowValidationError
    data class MissingConditionTarget(
        val taskId: TaskDefinitionId,
        val missingTargetId: TaskDefinitionId,
    ) : WorkflowValidationError
    data class MissingExecutor(val taskId: TaskDefinitionId) : WorkflowValidationError
    data class MissingRepositoryMutationApproval(val taskId: TaskDefinitionId) : WorkflowValidationError
    data class MissingStepApproval(val taskId: TaskDefinitionId) : WorkflowValidationError
    data class UnboundContractInput(val taskId: TaskDefinitionId, val port: String) : WorkflowValidationError
    /** [port] of [taskId] is bound to [from], whose output is a kind the port does not take ([portTypeMismatches]). */
    data class MismatchedContractInput(
        val taskId: TaskDefinitionId,
        val port: String,
        val from: TaskDefinitionId,
        val expected: PortType,
        val produced: PortType,
    ) : WorkflowValidationError
    data class SelfDependency(val taskId: TaskDefinitionId) : WorkflowValidationError
    data class Cycle(val taskIds: Set<TaskDefinitionId>) : WorkflowValidationError
}

fun WorkflowValidationError.humanReadable(): String = when (this) {
    is WorkflowValidationError.DuplicateTaskId ->
        "Task '${taskId.value}' appears more than once. Each task must have a unique ID."
    is WorkflowValidationError.MissingDependency ->
        "Task '${taskId.value}' depends on '${missingDependencyId.value}', which doesn't exist in this workflow."
    is WorkflowValidationError.MissingConditionTarget ->
        "Task '${taskId.value}' has a condition referencing '${missingTargetId.value}', which doesn't exist in this workflow."
    is WorkflowValidationError.MissingExecutor ->
        "Task '${taskId.value}' has no executor or role assigned. Every task must specify who does the work."
    is WorkflowValidationError.MissingRepositoryMutationApproval ->
        "Repository mutation task '${taskId.value}' must depend on an unconditional human-approval task."
    is WorkflowValidationError.MissingStepApproval ->
        "Step '${taskId.value}' changes something outside its own output, so it needs your approval: turn its approval on, or put an approval step before it."
    is WorkflowValidationError.UnboundContractInput ->
        "Step '${taskId.value}' takes its '$port' input from a step it does not wait for."
    is WorkflowValidationError.MismatchedContractInput ->
        "Step '${taskId.value}' takes $expected in its '$port' input, and step '${from.value}' makes $produced."
    is WorkflowValidationError.SelfDependency ->
        "Task '${taskId.value}' lists itself as a dependency. A task cannot depend on itself."
    is WorkflowValidationError.Cycle ->
        "Circular dependency detected among tasks: ${taskIds.joinToString(" → ") { it.value }}. These tasks can never all complete."
}

/** Repository operations that only read; every other operation mutates and needs human approval. */
val READ_ONLY_REPOSITORY_OPERATIONS: Set<String> = setOf("status", "fetch", RepositoryFileProposal.READ_CONTEXT_OPERATION, RepositoryFileProposal.DISCOVER_OPERATION, RepositoryFileProposal.DISCOVER_READ_OPERATION)

fun TaskExecutor.RepositoryOperation.isMutation(): Boolean = operation.trim() !in READ_ONLY_REPOSITORY_OPERATIONS

/** The executor that actually does the work: a [TaskExecutor.Distributed] placement is unwrapped. */
fun TaskExecutor?.withoutPlacement(): TaskExecutor? = (this as? TaskExecutor.Distributed)?.delegate ?: this

/**
 * Every problem in [definition]'s graph: duplicate ids, then each task's own findings in the definition's order, then a cycle.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::graph` through `rust/crates/aive-ffi`):
 * the definition goes in as flat facts and the findings come back, in one crossing. If the native library cannot be loaded
 * it throws `NativeCoreUnavailable` and does not fall back.
 */
internal expect fun validateWorkflowGraph(definition: WorkflowDefinition): List<WorkflowValidationError>

object WorkflowGraphValidator {
    /** The graph's problems (Rust), then the inputs bound to a kind of output their port does not take ([portTypeMismatches]). */
    fun validate(definition: WorkflowDefinition): List<WorkflowValidationError> =
        validateWorkflowGraph(definition) + portTypeMismatches(definition)

    fun requireValid(definition: WorkflowDefinition) {
        val errors = validate(definition)
        require(errors.isEmpty()) {
            errors.joinToString(separator = "\n") { it.humanReadable() }
        }
    }
}

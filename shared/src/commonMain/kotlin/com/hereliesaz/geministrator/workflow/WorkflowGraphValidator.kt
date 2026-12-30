package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.PortType
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.policy.ApprovalEvidence
import com.hereliesaz.geministrator.template.StepInstantiation
import com.hereliesaz.geministrator.policy.InProcessPolicyDecisionPoint
import com.hereliesaz.geministrator.policy.PolicyAction
import com.hereliesaz.geministrator.policy.PolicyContext
import com.hereliesaz.geministrator.policy.PolicyRequest
import com.hereliesaz.geministrator.policy.PolicyResource
import com.hereliesaz.geministrator.policy.PolicySubject
import com.hereliesaz.geministrator.policy.isDenied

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
 * Every problem in [definition]'s graph, in the order [WorkflowGraphValidator.validateInKotlin] reports them.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::graph` through `rust/crates/aive-ffi`):
 * the definition goes in as flat facts and the findings come back, in one crossing. If the native library cannot be loaded
 * it throws `NativeCoreUnavailable` and does not fall back. `NativeCoreParityTest` pins the two together, and `jvm_graph_parity.rs` pins Rust to the Kotlin
 * rule through its fixture (`RustFixtureTest`).
 */
internal expect fun validateWorkflowGraph(definition: WorkflowDefinition): List<WorkflowValidationError>

object WorkflowGraphValidator {
    /** The graph's problems (Rust), then the inputs bound to a kind of output their port does not take ([portTypeMismatches]). */
    fun validate(definition: WorkflowDefinition): List<WorkflowValidationError> =
        validateWorkflowGraph(definition) + portTypeMismatches(definition)

    /** The Kotlin rule: the oracle the Rust port is tested against. */
    internal fun validateInKotlin(definition: WorkflowDefinition): List<WorkflowValidationError> {
        val errors = mutableListOf<WorkflowValidationError>()
        val grouped = definition.tasks.groupBy { it.id }
        grouped.filterValues { it.size > 1 }.keys.forEach {
            errors += WorkflowValidationError.DuplicateTaskId(it)
        }

        val knownIds = grouped.keys
        val tasksById = definition.tasks.associateBy { it.id }

        // A conditional approval can be skipped at runtime, so only an unconditional one gates.
        fun hasHumanApprovalAncestor(taskId: TaskDefinitionId): Boolean {
            val visited = mutableSetOf<TaskDefinitionId>()
            fun visit(id: TaskDefinitionId): Boolean {
                if (!visited.add(id)) return false
                val task = tasksById[id] ?: return false
                return task.dependsOn.any { dependencyId ->
                    val dependency = tasksById[dependencyId] ?: return@any false
                    (dependency.executor is TaskExecutor.HumanApproval && dependency.condition is TaskCondition.Always) ||
                        visit(dependencyId)
                }
            }
            return visit(taskId)
        }

        definition.tasks.forEach { task ->
            if (task.executor == null && task.roleId == null) {
                errors += WorkflowValidationError.MissingExecutor(task.id)
            }
            task.dependsOn.forEach { dependency ->
                when {
                    dependency == task.id -> errors += WorkflowValidationError.SelfDependency(task.id)
                    dependency !in knownIds -> errors += WorkflowValidationError.MissingDependency(task.id, dependency)
                }
            }
            val conditionTarget = when (val c = task.condition) {
                is TaskCondition.Always -> null
                is TaskCondition.OnAnyOutcome -> c.ofTask
                is TaskCondition.OnFailure -> c.ofTask
            }
            if (conditionTarget != null && conditionTarget !in knownIds) {
                errors += WorkflowValidationError.MissingConditionTarget(task.id, conditionTarget)
            }

            // Each input a step takes from another step waits for that step. A missing value is not an error here: a
            // step is added first and filled in after, and the run holds it (CONTRACT_INPUT_MISSING) until it is.
            task.contract?.let { contract ->
                contract.inputs.forEach { (port, value) ->
                    val from = StepInstantiation.boundTask(value)
                    if (from != null && from !in task.dependsOn) errors += WorkflowValidationError.UnboundContractInput(task.id, port)
                }
            }

            // A step that declares an effect is made only with an approval (invariant 15).
            if (task.isEffectfulStep()) {
                val decision = decideStepEffect(
                    task.id,
                    task,
                    stepApprovalEvidence(task, hasApprovalAncestor = hasHumanApprovalAncestor(task.id), granted = false),
                )
                if (decision.isDenied || decision is com.hereliesaz.geministrator.policy.PolicyDecision.RequireApproval) {
                    errors += WorkflowValidationError.MissingStepApproval(task.id)
                }
            }

            // "Post to my chat" sends text to the keeper's chat: it is made only behind an unconditional approval,
            // except the one post of a read-only habit replay (ChatPostStep.isReadReplayPost).
            val chatPost = task.executor.withoutPlacement() as? TaskExecutor.ExternalService
            if (chatPost?.service == com.hereliesaz.geministrator.chat.CHAT_POST_SERVICE && !hasHumanApprovalAncestor(task.id) &&
                !com.hereliesaz.geministrator.chat.ChatPostStep.isReadReplayPost(definition, task)
            ) {
                errors += WorkflowValidationError.MissingStepApproval(task.id)
            }

            // A repository operation placed on another device is still a repository operation.
            // Invariant 4 is decided by the policy decision point: statically, a declared approval
            // ancestor gates the mutation, and its absence denies it.
            val repositoryOperation = task.executor.withoutPlacement() as? TaskExecutor.RepositoryOperation
            if (repositoryOperation != null) {
                val decision = InProcessPolicyDecisionPoint.decide(
                    PolicyRequest(
                        subject = PolicySubject.System,
                        action = PolicyAction.RunRepositoryOperation(repositoryOperation.operation),
                        resource = PolicyResource.task(task.id),
                        context = PolicyContext(
                            taskDefinitionId = task.id,
                            approval = if (repositoryOperation.isMutation() && hasHumanApprovalAncestor(task.id)) {
                                ApprovalEvidence.Declared
                            } else {
                                ApprovalEvidence.None
                            },
                        ),
                    ),
                )
                if (decision.isDenied) {
                    errors += WorkflowValidationError.MissingRepositoryMutationApproval(task.id)
                }
            }
        }

        if (errors.any { it is WorkflowValidationError.DuplicateTaskId }) {
            return errors
        }

        val cycleNodes = detectCycleNodes(definition)
        if (cycleNodes.isNotEmpty()) {
            errors += WorkflowValidationError.Cycle(cycleNodes)
        }

        errors += portTypeMismatches(definition)
        return errors
    }

    fun requireValid(definition: WorkflowDefinition) {
        val errors = validate(definition)
        require(errors.isEmpty()) {
            errors.joinToString(separator = "\n") { it.humanReadable() }
        }
    }

    private fun detectCycleNodes(definition: WorkflowDefinition): Set<TaskDefinitionId> {
        val dependencies = definition.tasks.associate { task ->
            val conditionTarget = when (val c = task.condition) {
                is TaskCondition.Always -> null
                is TaskCondition.OnAnyOutcome -> c.ofTask
                is TaskCondition.OnFailure -> c.ofTask
            }
            task.id to (task.dependsOn + listOfNotNull(conditionTarget)).distinct()
        }
        val visiting = mutableSetOf<TaskDefinitionId>()
        val visited = mutableSetOf<TaskDefinitionId>()
        val cycleNodes = linkedSetOf<TaskDefinitionId>()

        fun visit(taskId: TaskDefinitionId, path: MutableList<TaskDefinitionId>) {
            if (taskId in visited) return
            if (taskId in visiting) {
                val cycleStart = path.indexOf(taskId)
                if (cycleStart >= 0) {
                    cycleNodes += path.subList(cycleStart, path.size)
                }
                cycleNodes += taskId
                return
            }

            visiting += taskId
            path += taskId
            dependencies[taskId].orEmpty()
                .filter { it in dependencies }
                .forEach { visit(it, path) }
            path.removeAt(path.lastIndex)
            visiting -= taskId
            visited += taskId
        }

        dependencies.keys.forEach { visit(it, mutableListOf()) }
        return cycleNodes
    }
}

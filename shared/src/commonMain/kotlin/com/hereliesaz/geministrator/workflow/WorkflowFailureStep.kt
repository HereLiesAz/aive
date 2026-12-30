package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.RetryReason
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/** One journal entry a failure appends; [WorkflowEngine.handleFailure] builds the `WorkflowEvent` and keeps every text. */
internal sealed interface FailureEntry {
    data class RetryScheduled(val nextAttempt: Int, val delayMillis: Long) : FailureEntry
    data object HumanDecisionRequired : FailureEntry
    data class TaskEscalated(val reassignedRoleId: RoleDefinitionId?) : FailureEntry
    data object TaskFailed : FailureEntry
    data object WorkflowFailed : FailureEntry
    data class TaskCancelled(val taskId: TaskDefinitionId) : FailureEntry
}

/**
 * What one task's failure does: the decision, the journal entries in order, and what changed on the task, the run and the
 * tasks that waited on it. [WorkflowEngine.handleFailure] applies it with `copy`.
 */
internal data class FailureStep(
    val decision: FailureDecision,
    val entries: List<FailureEntry>,
    val taskStatus: TaskRunStatus,
    val attempt: Int,
    val retryNotBefore: Long?,
    val keepFailureContext: Boolean,
    /** The run's status afterwards, or null when the run is left as it is (an optional task skipped). */
    val runStatus: WorkflowRunStatus?,
    /** The tasks that waited on the failure and had not started, now Cancelled, in the run's order. */
    val cancelled: List<TaskDefinitionId>,
)

/** Where a task that has just failed goes (`aive_core::workflow::failure::Route`). */
internal sealed interface FailureRoute {
    /** Slow twice: the keeper decides, whatever the step's escalation policy says. */
    data object TimedOut : FailureRoute

    /** Its policy with no retry and no other creature: another attempt would spend its allowance again, or repeat an effect. */
    data object NoSecondTry : FailureRoute

    /** Its policy, for an output turned back for what it is; the blocking message says what to fix. */
    data object OutputRejected : FailureRoute

    /** Its policy, for [reason]. A [RetryReason.ProviderFailure] may move to another provider first. */
    data class Policy(val reason: RetryReason) : FailureRoute
}

/**
 * Which way [taskRun], which has just failed, goes before its policy is applied ([failureStep]); [previousStatus] is its status
 * before it failed. One call into Rust, which owns the table; it throws `NativeCoreUnavailable` when the library is missing.
 */
internal expect fun failureRoute(taskRun: TaskRun, previousStatus: TaskRunStatus?, optional: Boolean): FailureRoute

/**
 * Decides one task failure (`FailurePolicyEvaluator.decide` and the optional-step and allowance rules of
 * [WorkflowEngine.handleFailure]), the retry wait, the journal entries and the cancel of what waited on a failed run.
 * Throws `IllegalArgumentException("Illegal task transition: ...")` when the task may not make the status change the
 * failure needs, as `TaskRunTransitions.requireAllowed` does.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::failure` through `rust/crates/aive-ffi`,
 * see docs/RUST-ENGINE-RUNLOOP.md); if the native library cannot be loaded it throws `NativeCoreUnavailable` and does
 * not fall back. [failureStepInKotlin] is the rule as Kotlin had it, kept as the oracle: `NativeCoreParityTest` pins the two
 * together, and `jvm_failure_parity.rs` pins Rust to it through its fixture (`RustFixtureTest`).
 */
internal expect fun failureStep(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    taskDefinitionId: TaskDefinitionId,
    retryReason: RetryReason,
    nowEpochMillis: Long,
    allowRetry: Boolean,
    allowReassign: Boolean,
): FailureStep

/** The Kotlin rule, unchanged: the oracle the Rust port is tested against. */
internal fun failureStepInKotlin(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    taskDefinitionId: TaskDefinitionId,
    retryReason: RetryReason,
    nowEpochMillis: Long,
    allowRetry: Boolean,
    allowReassign: Boolean,
): FailureStep {
    val task = requireNotNull(definition.tasks.firstOrNull { it.id == taskDefinitionId }) {
        "Task ${taskDefinitionId.value} is not defined"
    }
    val taskRun = requireNotNull(run.taskRuns[taskDefinitionId]) {
        "Task run ${taskDefinitionId.value} is missing"
    }
    val decided = FailurePolicyEvaluator.decide(
        taskRun = taskRun,
        retryPolicy = if (allowRetry) task.retryPolicy else task.retryPolicy.copy(retryOn = emptySet()),
        escalationPolicy = task.escalationPolicy,
        reason = retryReason,
    )
    // An optional creature is tried as often as its retry policy says, then skipped: it is never a reason to stop the run
    // or to ask the keeper (docs/Keepers-Room.md, optional creatures).
    val decision = when {
        task.optional && decided !is FailureDecision.Retry -> FailureDecision.FailWorkflow
        // A step stopped for want of allowance is not given to another creature either: that would spend it again.
        !allowReassign && decided is FailureDecision.Reassign -> FailureDecision.RequireHumanDecision
        else -> decided
    }
    return when (decision) {
        is FailureDecision.Retry -> {
            TaskRunTransitions.requireAllowed(taskRun.status, TaskRunStatus.Retrying)
            val waitMillis = if (retryReason == RetryReason.ProviderFailure) retryBackoffMillisInKotlin(taskRun.attempt, taskRun.id.value) else 0L
            FailureStep(
                decision = decision,
                entries = listOf(FailureEntry.RetryScheduled(decision.nextAttempt, waitMillis)),
                taskStatus = TaskRunStatus.Retrying,
                attempt = decision.nextAttempt,
                retryNotBefore = if (waitMillis > 0L) nowEpochMillis + waitMillis else null,
                keepFailureContext = retryReason == RetryReason.VerificationFailed && task.retryPolicy.includeFailureContext,
                runStatus = WorkflowRunStatus.Running,
                cancelled = emptyList(),
            )
        }

        FailureDecision.RequireHumanDecision -> {
            TaskRunTransitions.requireAllowed(taskRun.status, TaskRunStatus.Escalated)
            FailureStep(
                decision = decision,
                entries = listOf(FailureEntry.HumanDecisionRequired, FailureEntry.TaskEscalated(null)),
                taskStatus = TaskRunStatus.Escalated,
                attempt = taskRun.attempt,
                retryNotBefore = null,
                keepFailureContext = false,
                runStatus = WorkflowRunStatus.AwaitingHuman,
                cancelled = emptyList(),
            )
        }

        is FailureDecision.Reassign -> {
            TaskRunTransitions.requireAllowed(taskRun.status, TaskRunStatus.Retrying)
            FailureStep(
                decision = decision,
                entries = listOf(FailureEntry.TaskEscalated(decision.roleId)),
                taskStatus = TaskRunStatus.Retrying,
                attempt = taskRun.attempt + 1,
                retryNotBefore = null,
                keepFailureContext = false,
                runStatus = WorkflowRunStatus.Running,
                cancelled = emptyList(),
            )
        }

        FailureDecision.FailWorkflow -> {
            if (taskRun.status != TaskRunStatus.Failed) {
                TaskRunTransitions.requireAllowed(taskRun.status, TaskRunStatus.Failed)
            }
            if (task.optional) {
                return FailureStep(
                    decision = decision,
                    entries = listOf(FailureEntry.TaskFailed),
                    taskStatus = TaskRunStatus.Failed,
                    attempt = taskRun.attempt,
                    retryNotBefore = null,
                    keepFailureContext = false,
                    runStatus = null,
                    cancelled = emptyList(),
                )
            }
            // The run has ended: nothing more dispatches. What waited on the failed task (and had not started) can
            // never run, so it ends Cancelled with the reason instead of reading Blocked forever. Failure handlers
            // and any-outcome tasks keep their own conditions and are left as they are.
            val waiting = downstreamOfInKotlin(definition, taskDefinitionId)
            val cancelled = run.taskRuns.filter { (id, other) ->
                val dependent = definition.tasks.firstOrNull { it.id == id }
                val neverStarted = other.status == TaskRunStatus.Blocked || other.status == TaskRunStatus.Created ||
                    other.status == TaskRunStatus.Ready
                id != taskDefinitionId && id in waiting && neverStarted && dependent?.condition is TaskCondition.Always
            }.keys.toList()
            FailureStep(
                decision = decision,
                entries = listOf(FailureEntry.TaskFailed, FailureEntry.WorkflowFailed) + cancelled.map { FailureEntry.TaskCancelled(it) },
                taskStatus = TaskRunStatus.Failed,
                attempt = taskRun.attempt,
                retryNotBefore = null,
                keepFailureContext = false,
                runStatus = WorkflowRunStatus.Failed,
                cancelled = cancelled,
            )
        }
    }
}

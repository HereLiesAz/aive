package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.RetryReason
import com.hereliesaz.geministrator.domain.RoleDefinitionId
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
 * Decides one task failure (the task's retry and escalation policy and the optional-step and allowance rules of
 * [WorkflowEngine.handleFailure]), the retry wait, the journal entries and the cancel of what waited on a failed run.
 * Throws `IllegalArgumentException("Illegal task transition: ...")` when the task may not make the status change the
 * failure needs, as `TaskRunTransitions.requireAllowed` does.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::failure` through `rust/crates/aive-ffi`,
 * see docs/RUST-ENGINE-RUNLOOP.md); if the native library cannot be loaded it throws `NativeCoreUnavailable` and does
 * not fall back.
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

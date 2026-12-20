package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/**
 * What [run] is, given what its tasks are (`WorkflowEngine` asks after every state change of a live run): a run that ended
 * stays as it is; an optional creature set aside for good counts as cancelled; otherwise all cancelled, all completed or
 * cancelled, anyone waiting on a person, any failure, else running.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::status` through `rust/crates/aive-ffi`); if the
 * native library cannot be loaded it throws `NativeCoreUnavailable` and does not fall back. The browser has no native library
 * (docs/NATIVE-LIBRARIES.md), so there it is [deriveWorkflowStatusInKotlin]. `NativeCoreParityTest` pins the two together, and
 * `jvm_status_parity.rs` pins Rust to a Java transcription of the Kotlin rule.
 */
internal expect fun deriveWorkflowStatus(run: WorkflowRun): WorkflowRunStatus

/** The Kotlin rule, unchanged: the browser's derivation and the oracle the Rust port is tested against. */
internal fun deriveWorkflowStatusInKotlin(run: WorkflowRun): WorkflowRunStatus {
    if (run.status.isEnded()) return run.status
    // An optional creature set aside for good (handleFailure marked it) is neither a failure nor unfinished work;
    // one that has only just failed, with its retry decision still to come, is still a failure.
    val statuses = run.taskRuns.values.map {
        if (it.status == TaskRunStatus.Failed && it.blockingReason?.code == OPTIONAL_STEP_SKIPPED) TaskRunStatus.Cancelled else it.status
    }
    return when {
        statuses.isNotEmpty() && statuses.all { it == TaskRunStatus.Cancelled } -> WorkflowRunStatus.Cancelled
        statuses.isNotEmpty() && statuses.all { it == TaskRunStatus.Completed || it == TaskRunStatus.Cancelled } -> WorkflowRunStatus.Completed
        statuses.any { it == TaskRunStatus.AwaitingApproval || it == TaskRunStatus.Escalated } -> WorkflowRunStatus.AwaitingHuman
        statuses.any { it == TaskRunStatus.Failed } -> WorkflowRunStatus.Failed
        else -> WorkflowRunStatus.Running
    }
}

private fun WorkflowRunStatus.isEnded() = this == WorkflowRunStatus.Completed || this == WorkflowRunStatus.Failed || this == WorkflowRunStatus.Cancelled

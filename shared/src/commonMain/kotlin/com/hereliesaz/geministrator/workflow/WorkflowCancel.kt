package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/**
 * What [run] is once cancelled: every task that has not completed or failed is Cancelled. Pure;
 * [WorkflowEngine.cancelWorkflow] adds the journal entries. A caller that must know whether a
 * cancelled run could still be used (a rerun from it) asks this before it stops anything.
 *
 * On Android and the desktop the decision (which tasks, or that the run already ended) is one call into Rust
 * (`aive_core::workflow::cancel` through `rust/crates/aive-ffi`); if the native library cannot be loaded it throws
 * `NativeCoreUnavailable` and does not fall back. The browser has no native library (docs/NATIVE-LIBRARIES.md), so there it
 * is [cancelledRunViewInKotlin]. `NativeCoreParityTest` pins the two together, and `jvm_cancel_parity.rs` pins Rust to a Java
 * transcription of the Kotlin rule.
 */
internal expect fun cancelledRunView(run: WorkflowRun, nowEpochMillis: Long): WorkflowRun

/** The Kotlin rule, unchanged: the browser's view and the oracle the Rust port is tested against. */
internal fun cancelledRunViewInKotlin(run: WorkflowRun, nowEpochMillis: Long): WorkflowRun {
    if (run.status.isTerminal()) return run
    return run.copy(
        status = WorkflowRunStatus.Cancelled,
        taskRuns = run.taskRuns.mapValues { (_, taskRun) ->
            if (taskRun.status == TaskRunStatus.Completed || taskRun.status == TaskRunStatus.Failed) {
                taskRun
            } else {
                taskRun.copy(status = TaskRunStatus.Cancelled)
            }
        },
        updatedAtEpochMillis = nowEpochMillis,
    )
}

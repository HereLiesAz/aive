package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.WorkflowRun

/**
 * What [run] is once cancelled: every task that has not completed or failed is Cancelled. Pure;
 * [WorkflowEngine.cancelWorkflow] adds the journal entries. A caller that must know whether a
 * cancelled run could still be used (a rerun from it) asks this before it stops anything.
 *
 * On Android and the desktop the decision (which tasks, or that the run already ended) is one call into Rust
 * (`aive_core::workflow::cancel` through `rust/crates/aive-ffi`); if the native library cannot be loaded it throws
 * `NativeCoreUnavailable` and does not fall back.
 */
internal expect fun cancelledRunView(run: WorkflowRun, nowEpochMillis: Long): WorkflowRun

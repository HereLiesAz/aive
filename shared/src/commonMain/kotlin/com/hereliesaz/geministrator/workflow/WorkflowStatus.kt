package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/**
 * What [run] is, given what its tasks are (`WorkflowEngine` asks after every state change of a live run): a run that ended
 * stays as it is; an optional creature set aside for good counts as cancelled; otherwise all cancelled, all completed or
 * cancelled, anyone waiting on a person, any failure, else running.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::status` through `rust/crates/aive-ffi`); if the
 * native library cannot be loaded it throws `NativeCoreUnavailable` and does not fall back.
 */
internal expect fun deriveWorkflowStatus(run: WorkflowRun): WorkflowRunStatus

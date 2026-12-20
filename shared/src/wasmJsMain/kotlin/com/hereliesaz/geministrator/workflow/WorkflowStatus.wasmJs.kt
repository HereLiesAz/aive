package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun deriveWorkflowStatus(run: WorkflowRun): WorkflowRunStatus = deriveWorkflowStatusInKotlin(run)

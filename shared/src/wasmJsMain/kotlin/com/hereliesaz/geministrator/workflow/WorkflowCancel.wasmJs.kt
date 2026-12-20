package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.WorkflowRun

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun cancelledRunView(run: WorkflowRun, nowEpochMillis: Long): WorkflowRun = cancelledRunViewInKotlin(run, nowEpochMillis)

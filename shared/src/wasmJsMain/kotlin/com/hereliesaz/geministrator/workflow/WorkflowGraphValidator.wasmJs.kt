package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.WorkflowDefinition

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun validateWorkflowGraph(definition: WorkflowDefinition): List<WorkflowValidationError> =
    WorkflowGraphValidator.validateInKotlin(definition)

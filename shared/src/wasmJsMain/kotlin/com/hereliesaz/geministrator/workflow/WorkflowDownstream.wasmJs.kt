package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun downstreamOf(definition: WorkflowDefinition, failed: TaskDefinitionId): Set<TaskDefinitionId> =
    downstreamOfInKotlin(definition, failed)

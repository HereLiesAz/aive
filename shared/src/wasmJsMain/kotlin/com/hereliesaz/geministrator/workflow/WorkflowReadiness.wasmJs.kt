package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun settleDependencies(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    undecidedFailures: Set<TaskDefinitionId>,
): Map<TaskDefinitionId, DependencySettlement> = WorkflowRunFactory.settleInKotlin(definition, run, undecidedFailures)

package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition

/**
 * Every task that depends on [failed], directly or through other tasks, in the order they are found: wave by wave outwards,
 * and within a wave in the definition's order (a `LinkedHashSet`, so iteration order is the answer's order).
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::downstream` through `rust/crates/aive-ffi`);
 * if the native library cannot be loaded it throws `NativeCoreUnavailable` and does not fall back.
 */
internal expect fun downstreamOf(definition: WorkflowDefinition, failed: TaskDefinitionId): Set<TaskDefinitionId>

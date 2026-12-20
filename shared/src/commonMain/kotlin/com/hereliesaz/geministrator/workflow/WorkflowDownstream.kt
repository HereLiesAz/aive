package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition

/**
 * Every task that depends on [failed], directly or through other tasks, in the order they are found: wave by wave outwards,
 * and within a wave in the definition's order (a `LinkedHashSet`, so iteration order is the answer's order).
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::downstream` through `rust/crates/aive-ffi`);
 * if the native library cannot be loaded it throws `NativeCoreUnavailable` and does not fall back. The browser has no native
 * library (docs/NATIVE-LIBRARIES.md), so there it is [downstreamOfInKotlin]. `NativeCoreParityTest` pins the two together,
 * and `jvm_downstream_parity.rs` pins Rust to a Java transcription of the Kotlin rule.
 */
internal expect fun downstreamOf(definition: WorkflowDefinition, failed: TaskDefinitionId): Set<TaskDefinitionId>

/** The Kotlin rule, unchanged: the browser's search and the oracle the Rust port is tested against. */
internal fun downstreamOfInKotlin(definition: WorkflowDefinition, failed: TaskDefinitionId): Set<TaskDefinitionId> {
    val found = mutableSetOf<TaskDefinitionId>()
    var frontier = setOf(failed)
    while (frontier.isNotEmpty()) {
        val next = definition.tasks.filter { t -> t.id !in found && t.dependsOn.any { it in frontier } }.map { it.id }.toSet()
        found += next
        frontier = next
    }
    return found
}

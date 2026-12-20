package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun

/**
 * What a blocked task's dependencies say about it ([WorkflowRunFactory.refreshReadiness]): [met] it may run,
 * [unreachable] it can never run and is skipped, neither and it is still waiting. [grantedApprovalAncestor] is only
 * asked for a met task: a human-approval task upstream of it completed.
 */
internal data class DependencySettlement(
    val met: Boolean,
    val unreachable: Boolean,
    val grantedApprovalAncestor: Boolean,
)

/**
 * The settlement of every blocked task of [run] that its dependencies can still move; a task that is not blocked, is held
 * by an unavailable executor or a spend breaker, or has no definition has no entry (the caller leaves it as it is).
 * [undecidedFailures] are tasks just marked Failed whose failure policy has not run: for what waits on them they are still working.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::workflow::readiness` through `rust/crates/aive-ffi`): the
 * run and the definition go in as flat facts, once per dispatch cycle, and the settlements come back. If the native library
 * cannot be loaded it throws `NativeCoreUnavailable` and does not fall back. The browser has no native library
 * (docs/NATIVE-LIBRARIES.md), so there it is the Kotlin rule, [WorkflowRunFactory.settleInKotlin]. `NativeCoreParityTest` pins
 * the two together, and `jvm_readiness_parity.rs` pins Rust to a Java transcription of the Kotlin rule.
 */
internal expect fun settleDependencies(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    undecidedFailures: Set<TaskDefinitionId>,
): Map<TaskDefinitionId, DependencySettlement>

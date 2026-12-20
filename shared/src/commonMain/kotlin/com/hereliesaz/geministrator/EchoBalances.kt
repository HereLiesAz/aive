package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinitionId

/**
 * Applies a run's [steps] to the Echo [balances] and returns every balance afterwards (hundredths of a point).
 *
 * On Android and the desktop this is one call into Rust (`aive_core::hygiene::advance_echo` through `rust/crates/aive-ffi`);
 * if the native library cannot be loaded it throws [NativeCoreUnavailable] and does not fall back. The browser has no native
 * library (docs/NATIVE-LIBRARIES.md), so there it is [applyEchoStepsInKotlin]. Both are pinned to the same answers by
 * `NativeCoreParityTest`.
 */
internal expect fun applyEchoSteps(
    balances: Map<RoleDefinitionId, Int>, steps: List<EchoStep>,
): Map<RoleDefinitionId, Int>

/**
 * The Kotlin rule, as it stood in `EchoHistory.advance`: steps in `(time, a, b, kind)` order, a fevered creature stops
 * responding to criticism, a septic producer's output contaminates whoever reads it, balances stay within 0..10,000.
 * Kept for the web build and as the oracle the Rust port is tested against.
 */
internal fun applyEchoStepsInKotlin(
    balances: Map<RoleDefinitionId, Int>, steps: List<EchoStep>,
): Map<RoleDefinitionId, Int> {
    val next = balances.toMutableMap()
    for (step in steps.sortedWith(compareBy({ it.time }, { it.a }, { it.b }, { it.kind.ordinal }))) {
        // A fevered creature stops responding to criticism; only wiring to very different creatures still lowers it.
        val delta = if (step.kind == EchoStepKind.Criticism && step.delta < 0 &&
            (next[step.role] ?: 0) >= ECHO_FEVERED) 0 else step.delta
        var value = (next[step.role] ?: 0) + delta
        // A septic producer's output contaminates whoever reads it, however the read itself rates.
        if (step.kind == EchoStepKind.Read && step.source != null && step.source != step.role &&
            (next[step.source] ?: 0) >= ECHO_SEPTIC) value += ECHO_SEPTIC_CONTAGION
        next[step.role] = value.coerceIn(0, 10_000)
    }
    return next
}

/**
 * The native core (`aive_ffi`) could not be used: it did not load, or it is not the build this app expects. The message names
 * the reason and starts with "Aive native core", which [classifyError] reads as [ErrorKind.NativeCore].
 */
internal class NativeCoreUnavailable(reason: String, cause: Throwable? = null) :
    IllegalStateException("Aive native core unavailable: $reason", cause)

package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinitionId

/**
 * Applies a run's [steps] to the Echo [balances] and returns every balance afterwards (hundredths of a point).
 *
 * On Android and the desktop this is one call into Rust (`aive_core::hygiene::advance_echo` through `rust/crates/aive-ffi`);
 * if the native library cannot be loaded it throws [NativeCoreUnavailable] and does not fall back. Of [values] it takes
 * the Echo at which a creature is fevered and septic and what a septic producer adds.
 */
internal expect fun applyEchoSteps(
    balances: Map<RoleDefinitionId, Int>, steps: List<EchoStep>, values: EcologyValues = EcologyValues(),
): Map<RoleDefinitionId, Int>

/**
 * The native core (`aive_ffi`) could not be used: it did not load, or it is not the build this app expects. The message names
 * the reason and starts with "Aive native core", which [classifyError] reads as [ErrorKind.NativeCore].
 */
internal class NativeCoreUnavailable(reason: String, cause: Throwable? = null) :
    IllegalStateException("Aive native core unavailable: $reason", cause)

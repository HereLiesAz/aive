package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinitionId

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun applyEchoSteps(
    balances: Map<RoleDefinitionId, Int>, steps: List<EchoStep>,
): Map<RoleDefinitionId, Int> = applyEchoStepsInKotlin(balances, steps)

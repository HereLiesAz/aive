package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinitionId
import uniffi.aive_ffi.EchoKind
import uniffi.aive_ffi.EchoLimits
import uniffi.aive_ffi.EchoStepRecord
import uniffi.aive_ffi.RoleBalance
import uniffi.aive_ffi.advanceEchoBalances

internal actual fun applyEchoSteps(
    balances: Map<RoleDefinitionId, Int>, steps: List<EchoStep>, values: EcologyValues,
): Map<RoleDefinitionId, Int> {
    NativeCore.require()
    val result = try {
        advanceEchoBalances(
            balances.map { (role, hundredths) -> RoleBalance(role.value, hundredths) },
            steps.map { step ->
                EchoStepRecord(
                    time = step.time, a = step.a, b = step.b, role = step.role.value, delta = step.delta,
                    kind = when (step.kind) {
                        EchoStepKind.Read -> EchoKind.READ
                        EchoStepKind.Memory -> EchoKind.MEMORY
                        EchoStepKind.Criticism -> EchoKind.CRITICISM
                    },
                    source = step.source?.value,
                )
            },
            EchoLimits(fevered = values.echoFevered, septic = values.echoSeptic, contagion = values.echoContagion),
        )
    } catch (refused: uniffi.aive_ffi.FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
    return result.associate { RoleDefinitionId(it.role) to it.hundredths }
}

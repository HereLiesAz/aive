package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.ForkRoleBudget
import uniffi.aive_ffi.checkFork as checkForkNative

internal actual fun checkFork(
    journalLen: Long,
    tick: Long,
    roleBudgets: Map<String, Long>,
    stepAllowance: Long?,
    objective: String?,
) {
    NativeCore.require()
    try {
        checkForkNative(
            journalLen.toULong(),
            tick.toULong(),
            roleBudgets.map { ForkRoleBudget(it.key, it.value.toULong()) },
            stepAllowance?.toULong(),
            objective,
        )
    } catch (refused: FfiException.Run) {
        throw IllegalArgumentException(refused.reason, refused)
    }
}

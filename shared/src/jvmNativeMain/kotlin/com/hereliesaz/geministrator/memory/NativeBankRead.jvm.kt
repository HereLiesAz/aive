package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.BankRows
import uniffi.aive_ffi.bankRead

internal fun BankRows.toKotlin() = NativeBankRows(
    revision = revision,
    episodes = episodes,
    sections = sections,
    nodes = nodes,
    edges = edges,
    tagged = tagged,
    queue = queue,
)

/** One crossing: the native core must be present and answer, or [NativeCoreUnavailable]; there is no fallback. */
private inline fun <T> bankCrossing(call: () -> T): T {
    NativeCore.require()
    try {
        return call()
    } catch (refused: uniffi.aive_ffi.FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
}

internal actual fun readBankNatively(bankPath: String): NativeBankRows? = bankCrossing { bankRead(bankPath).toKotlin() }

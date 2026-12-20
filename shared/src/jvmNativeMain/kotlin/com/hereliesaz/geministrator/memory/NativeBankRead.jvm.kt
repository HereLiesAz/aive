package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.BankPosition
import uniffi.aive_ffi.BankRows
import uniffi.aive_ffi.bankRead
import uniffi.aive_ffi.bankReadSince

internal actual val nativeBankReadSupported: Boolean = true

internal fun BankRows.toKotlin() = NativeBankRows(
    revision = revision,
    whole = whole,
    unchanged = unchanged,
    episodes = episodes,
    sections = sections,
    nodes = nodes,
    edges = edges,
    queue = queue,
    declinedCondensations = declinedCondensations,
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

/** Where a snapshot Kotlin holds stopped, as Rust is told (the counts and last ids of the add-only tables). */
internal fun MemorySnapshot.toNativePosition() = BankPosition(
    revision = revision,
    episodes = episodes.size.toULong(),
    lastEpisode = episodes.lastOrNull()?.id?.value,
    sections = sections.size.toULong(),
    lastSection = sections.lastOrNull()?.id?.value,
    nodes = nodes.size.toULong(),
    lastNode = nodes.lastOrNull()?.id?.value,
    edges = edges.size.toULong(),
    lastEdge = edges.lastOrNull()?.id?.value,
)

internal actual fun readBankSinceNatively(bankPath: String, previous: MemorySnapshot): NativeBankRows? = bankCrossing {
    bankReadSince(bankPath, previous.toNativePosition()).toKotlin()
}

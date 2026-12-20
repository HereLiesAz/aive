package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.BankPosition
import uniffi.aive_ffi.BankRows
import uniffi.aive_ffi.bankRead
import uniffi.aive_ffi.bankReadSince

internal actual val nativeBankReadSupported: Boolean = true

private fun BankRows.toKotlin() = NativeBankRows(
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

internal actual fun readBankSinceNatively(bankPath: String, previous: MemorySnapshot): NativeBankRows? = bankCrossing {
    bankReadSince(
        bankPath,
        BankPosition(
            revision = previous.revision,
            episodes = previous.episodes.size.toULong(),
            lastEpisode = previous.episodes.lastOrNull()?.id?.value,
            sections = previous.sections.size.toULong(),
            lastSection = previous.sections.lastOrNull()?.id?.value,
            nodes = previous.nodes.size.toULong(),
            lastNode = previous.nodes.lastOrNull()?.id?.value,
            edges = previous.edges.size.toULong(),
            lastEdge = previous.edges.lastOrNull()?.id?.value,
        ),
    ).toKotlin()
}

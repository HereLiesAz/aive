package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.ProviderCatalog
import uniffi.aive_ffi.NativeSourcePacer
import uniffi.aive_ffi.SourceLimitRecord
import uniffi.aive_ffi.SourceTurn

private fun ProviderCatalog.KeylessRateLimit.record() = SourceLimitRecord(requests.toUInt(), windowMillis.toULong())

/** Rust counts from an origin at or before every time it is given. */
private fun Long.millis(): ULong = coerceAtLeast(0L).toULong()

private class NativeSourcePacerHandle(private val pacer: NativeSourcePacer) : SourcePacer {
    override fun hasRoom(providerId: String, limit: ProviderCatalog.KeylessRateLimit?, nowMillis: Long): Boolean =
        pacer.hasRoom(providerId, limit?.record(), nowMillis.millis())

    override fun record(providerId: String, limit: ProviderCatalog.KeylessRateLimit?, nowMillis: Long) =
        pacer.record(providerId, limit?.record(), nowMillis.millis())

    override fun takeTurn(providerId: String, limit: ProviderCatalog.KeylessRateLimit?, nowMillis: Long, remainingMillis: Long): PaceTurn =
        when (val turn = pacer.takeTurn(providerId, limit?.record(), nowMillis.millis(), remainingMillis.millis())) {
            is SourceTurn.Go -> PaceTurn.Go
            is SourceTurn.Wait -> PaceTurn.Wait(turn.millis.toLong())
            is SourceTurn.TooLong -> PaceTurn.TooLong
        }
}

internal actual fun openSourcePacer(): SourcePacer {
    NativeCore.require()
    return NativeSourcePacerHandle(NativeSourcePacer.open())
}

internal actual fun sourceRateLimit(id: String): ProviderCatalog.KeylessRateLimit? {
    NativeCore.require()
    return uniffi.aive_ffi.sourceRateLimit(id)?.let { ProviderCatalog.KeylessRateLimit(it.requests.toInt(), it.windowMillis.toLong()) }
}

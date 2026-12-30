package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.ProviderCatalog

/**
 * The counts and the rule behind [KeylessPacer], in Rust (`aive_rules::pacing` through `rust/crates/aive-ffi/src/pacing.rs`). The
 * clock and the waiting stay in Kotlin. A null limit is never paced.
 */
internal interface SourcePacer {
    fun hasRoom(providerId: String, limit: ProviderCatalog.KeylessRateLimit?, nowMillis: Long): Boolean

    fun record(providerId: String, limit: ProviderCatalog.KeylessRateLimit?, nowMillis: Long)

    fun takeTurn(providerId: String, limit: ProviderCatalog.KeylessRateLimit?, nowMillis: Long, remainingMillis: Long): PaceTurn
}

/** A pacer with nothing counted. Throws `NativeCoreUnavailable` when the library cannot be loaded. */
internal expect fun openSourcePacer(): SourcePacer

/** The limit the catalog text of the keyless Source [id] states, or null when it gives no number. */
internal expect fun sourceRateLimit(id: String): ProviderCatalog.KeylessRateLimit?

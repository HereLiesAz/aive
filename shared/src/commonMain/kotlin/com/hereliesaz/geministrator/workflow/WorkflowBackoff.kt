package com.hereliesaz.geministrator.workflow

/** The first retry waits about this long; each further attempt doubles it, up to [RETRY_BACKOFF_MAX_MILLIS]. */
internal const val RETRY_BACKOFF_BASE_MILLIS = 5_000L
internal const val RETRY_BACKOFF_MAX_MILLIS = 60_000L

/**
 * How long a creature waits before retrying a provider failure on [attempt] (the one that just failed): 5 s doubling to
 * 60 s, with up to 20% jitter taken from [seed] and the attempt, so creatures do not all retry in the same instant
 * and the result is the same every time it is asked (no clock or dice).
 *
 * On Android and the desktop this is a call into Rust (`aive_core::workflow::backoff` through `rust/crates/aive-ffi`); if the
 * native library cannot be loaded it throws `NativeCoreUnavailable` and does not fall back. The browser has no native library
 * (docs/NATIVE-LIBRARIES.md), so there it is [retryBackoffMillisInKotlin]. `NativeCoreParityTest` pins the two together, and
 * `jvm_backoff_parity.rs` pins Rust to a Java transcription of the Kotlin rule.
 */
internal expect fun retryBackoffMillis(attempt: Int, seed: String): Long

/** The Kotlin rule, unchanged: the browser's backoff and the oracle the Rust port is tested against. */
internal fun retryBackoffMillisInKotlin(attempt: Int, seed: String): Long {
    val doublings = (attempt - 1).coerceIn(0, 10)
    val raw = (RETRY_BACKOFF_BASE_MILLIS shl doublings).coerceAtMost(RETRY_BACKOFF_MAX_MILLIS)
    val hash = (seed.hashCode() * 31 + attempt) and 0x7fffffff
    val jitterPerMille = (hash % 401) - 200 // -200..200 = -20%..+20%
    return raw + raw * jitterPerMille / 1000
}

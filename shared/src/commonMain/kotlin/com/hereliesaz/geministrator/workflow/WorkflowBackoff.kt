package com.hereliesaz.geministrator.workflow

/**
 * How long a creature waits before retrying a provider failure on [attempt] (the one that just failed): 5 s doubling to
 * 60 s, with up to 20% jitter taken from [seed] and the attempt, so creatures do not all retry in the same instant
 * and the result is the same every time it is asked (no clock or dice).
 *
 * On Android and the desktop this is a call into Rust (`aive_core::workflow::backoff` through `rust/crates/aive-ffi`); if the
 * native library cannot be loaded it throws `NativeCoreUnavailable` and does not fall back.
 */
internal expect fun retryBackoffMillis(attempt: Int, seed: String): Long

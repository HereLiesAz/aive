package com.hereliesaz.geministrator

import uniffi.aive_ffi.FailureKind
import uniffi.aive_ffi.backoffDelayMillis
import uniffi.aive_ffi.failureCooldownMillis
import uniffi.aive_ffi.failureIsConclusive
import uniffi.aive_ffi.failureShouldFailOver
import uniffi.aive_ffi.retryAfterHeaderMillis

/** The Rust kind for [this]; [ErrorKind.NativeCore] has none (the callers decide it in Kotlin before the call). */
private fun ErrorKind.toFailureKind(): FailureKind = when (this) {
    ErrorKind.KeyRejected -> FailureKind.KEY_REJECTED
    ErrorKind.OutOfCredit -> FailureKind.OUT_OF_CREDIT
    ErrorKind.RateLimited -> FailureKind.RATE_LIMITED
    ErrorKind.Offline -> FailureKind.OFFLINE
    ErrorKind.TimedOut -> FailureKind.TIMED_OUT
    ErrorKind.ServerError -> FailureKind.SERVER_ERROR
    ErrorKind.NoAgent -> FailureKind.NO_AGENT
    ErrorKind.OutputTooLong -> FailureKind.OUTPUT_TOO_LONG
    ErrorKind.InputTooLong -> FailureKind.INPUT_TOO_LONG
    ErrorKind.BadRequest -> FailureKind.BAD_REQUEST
    ErrorKind.Blocked -> FailureKind.BLOCKED
    ErrorKind.Other -> FailureKind.OTHER
    ErrorKind.NativeCore -> throw IllegalArgumentException("NativeCore is decided in Kotlin and has no Rust kind")
}

internal actual fun failOverRule(kind: ErrorKind): Boolean {
    NativeCore.require()
    return failureShouldFailOver(kind.toFailureKind())
}

internal actual fun conclusiveRule(kind: ErrorKind): Boolean {
    NativeCore.require()
    return failureIsConclusive(kind.toFailureKind())
}

internal actual fun cooldownRule(kind: ErrorKind, raw: String?, jitter: Double): Long {
    NativeCore.require()
    return failureCooldownMillis(kind.toFailureKind(), raw, jitter).toLong()
}

/** The largest base Rust shifts without leaving a signed Long (a base of 2^40 shifted 20 places is 2^60). */
private const val MAX_NATIVE_BACKOFF_BASE = 1L shl 40

internal actual fun backoffRule(consecutiveFailures: Int, retryAfterMillis: Long?, baseMillis: Long, capMillis: Long): Long {
    NativeCore.require()
    // Rust holds unsigned durations: a negative count, base or cap is taken as zero, and a base large enough to overflow the shift as the largest that cannot.
    return backoffDelayMillis(
        consecutiveFailures.coerceAtLeast(0).toUInt(),
        retryAfterMillis?.coerceAtLeast(0L)?.toULong(),
        baseMillis.coerceIn(0L, MAX_NATIVE_BACKOFF_BASE).toULong(),
        capMillis.coerceAtLeast(0L).toULong(),
    ).toLong()
}

internal actual fun retryAfterHeaderRule(header: String?): Long? {
    NativeCore.require()
    // A header value is ASCII; anything else is not delta-seconds (Rust's `trim` would otherwise strip a non-breaking space).
    if (header != null && !header.all { it.code in 0x09..0x0d || it.code in 0x20..0x7e }) return null
    return retryAfterHeaderMillis(header)?.toLong()
}

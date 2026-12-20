package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.net.backoffMillisInKotlin
import com.hereliesaz.geministrator.net.parseRetryAfterMillisInKotlin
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

/** The largest base Rust shifts without leaving a signed Long, as Kotlin's `shl` does (a base of 2^40 shifted 20 places is 2^60). */
private const val MAX_NATIVE_BACKOFF_BASE = 1L shl 40

internal actual fun backoffRule(consecutiveFailures: Int, retryAfterMillis: Long?, baseMillis: Long, capMillis: Long): Long {
    NativeCore.require()
    // Rust holds unsigned durations. Inputs outside what a duration can be (a negative count, base or cap; a base so large the shift would
    // overflow a Long) keep the Kotlin rule, so the two cannot differ on a value nobody passes.
    if (consecutiveFailures < 0 || baseMillis !in 0L..MAX_NATIVE_BACKOFF_BASE || capMillis < 0L) {
        return backoffMillisInKotlin(consecutiveFailures, retryAfterMillis, baseMillis, capMillis)
    }
    val asked = retryAfterMillis?.coerceAtLeast(0L)?.toULong()
    return backoffDelayMillis(consecutiveFailures.toUInt(), asked, baseMillis.toULong(), capMillis.toULong()).toLong()
}

internal actual fun retryAfterHeaderRule(header: String?): Long? {
    NativeCore.require()
    // A header value is ASCII. Kotlin's `toLongOrNull` also reads other scripts' digits and `trim` strips some control characters that
    // Rust's does not; for text no server sends, the Kotlin rule stays the answer.
    if (header != null && !header.all { it.code in 0x09..0x0d || it.code in 0x20..0x7e }) return parseRetryAfterMillisInKotlin(header)
    return retryAfterHeaderMillis(header)?.toLong()
}

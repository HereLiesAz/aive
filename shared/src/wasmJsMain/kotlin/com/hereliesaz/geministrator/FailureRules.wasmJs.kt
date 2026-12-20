package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.net.backoffMillisInKotlin
import com.hereliesaz.geministrator.net.parseRetryAfterMillisInKotlin
import com.hereliesaz.geministrator.workflow.ProviderFailover

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun failOverRule(kind: ErrorKind): Boolean = ProviderFailover.shouldFailOverInKotlin(kind)

internal actual fun conclusiveRule(kind: ErrorKind): Boolean = ProviderFailover.isConclusiveInKotlin(kind)

internal actual fun cooldownRule(kind: ErrorKind, raw: String?, jitter: Double): Long = ProviderFailover.cooldownMillisInKotlin(kind, raw, jitter)

internal actual fun backoffRule(consecutiveFailures: Int, retryAfterMillis: Long?, baseMillis: Long, capMillis: Long): Long =
    backoffMillisInKotlin(consecutiveFailures, retryAfterMillis, baseMillis, capMillis)

internal actual fun retryAfterHeaderRule(header: String?): Long? = parseRetryAfterMillisInKotlin(header)

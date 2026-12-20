package com.hereliesaz.geministrator

/*
 * The pure failure rules that read an [ErrorKind] or a `Retry-After`, as one seam. On Android and the desktop each is a call into Rust
 * (`aive-rules` through `rust/crates/aive-ffi/src/runtime.rs`; the same crossing as `classifyRawError`), which throws
 * `NativeCoreUnavailable` if the library cannot be loaded and does not fall back. The browser has no native library
 * (docs/NATIVE-LIBRARIES.md), so there each is the Kotlin rule, which is also the oracle `NativeCoreParityTest` holds Rust to. The public
 * callers (`ProviderFailover`, `net/RetryAfter.kt`) keep their names and decide the app's own `NativeCore` kind in Kotlin first, as
 * `classifyError` does: it is not a provider's failure and Rust has no such kind.
 */

/** [com.hereliesaz.geministrator.workflow.ProviderFailover.shouldFailOver] for every kind but [ErrorKind.NativeCore]. */
internal expect fun failOverRule(kind: ErrorKind): Boolean

/** [com.hereliesaz.geministrator.workflow.ProviderFailover.isConclusive] for every kind but [ErrorKind.NativeCore]. */
internal expect fun conclusiveRule(kind: ErrorKind): Boolean

/** [com.hereliesaz.geministrator.workflow.ProviderFailover.cooldownMillis] (with the raw text and jitter) for every kind but [ErrorKind.NativeCore]. */
internal expect fun cooldownRule(kind: ErrorKind, raw: String?, jitter: Double): Long

/** [com.hereliesaz.geministrator.net.backoffMillis]. */
internal expect fun backoffRule(consecutiveFailures: Int, retryAfterMillis: Long?, baseMillis: Long, capMillis: Long): Long

/** [com.hereliesaz.geministrator.net.parseRetryAfterMillis]. */
internal expect fun retryAfterHeaderRule(header: String?): Long?

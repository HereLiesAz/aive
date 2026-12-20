package com.hereliesaz.geministrator.memory

/**
 * One memory the Rust recall returned (rust/crates/aive-ffi `RecallHit`): the fields a caller reads, by id. The rest of the node is read
 * from the store by [nodeId] while Kotlin still has one (docs/RUST-MEMORY-SWITCHOVER.md, "Data ownership").
 */
internal data class NativeRecallHit(
    val nodeId: String,
    val kind: MemoryNodeKind,
    val text: String,
    val score: Float,
    val conflictIds: List<String>,
    val deliberationIds: List<String>,
    val outlineIds: List<String>,
    val pairEdgeIds: List<String>,
    val validUntilEpochMillis: Long?,
)

/**
 * Slice 1 of docs/RUST-MEMORY-SWITCHOVER.md: free-text recall ([GraphMemoryTool.grip], no embedder) over the bank file at [bankPath], read-only,
 * in one call into Rust (`aive_memory::recall`, through rust/crates/aive-ffi). Kotlin keeps writing the file and passes its path; Rust opens its
 * own read-only connection for the call. On Android and the desktop a library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback; a bank Rust cannot read does too. The browser has no native library
 * and no bank file, so there this returns `null` and the caller uses [GraphMemoryTool], which is also the oracle (`NativeCoreParityTest`).
 */
internal expect fun recallBankNatively(bankPath: String, query: MemoryQuery): List<NativeRecallHit>?

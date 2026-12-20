package com.hereliesaz.geministrator.memory

/** A link delivered with a hit (rust/crates/aive-ffi `RecallPair`): [summaryId] is the pair summary node when the bank holds one. */
internal data class NativeRecallPair(
    val edgeId: String,
    val relation: String,
    val partnerId: String,
    val summaryId: String?,
)

/**
 * One memory the Rust recall returned (rust/crates/aive-ffi `RecallHit`): the fields a caller reads, by id. The rest of the node is read
 * from the store by id while Kotlin still has one (docs/RUST-MEMORY-SWITCHOVER.md, "Data ownership").
 */
internal data class NativeRecallHit(
    val nodeId: String,
    val kind: MemoryNodeKind,
    val text: String,
    val score: Float,
    val conflictIds: List<String>,
    val deliberationIds: List<String>,
    val outlineIds: List<String>,
    val pairs: List<NativeRecallPair>,
    val validUntilEpochMillis: Long?,
) {
    val pairEdgeIds: List<String> get() = pairs.map { it.edgeId }
}

/** The embedder a native recall uses (rust/crates/aive-ffi `RecallEmbedder`). */
internal sealed interface NativeRecallEmbedder {
    /** Lexical recall only. */
    data object None : NativeRecallEmbedder

    /** The built-in hashing embedder, made in Rust; [wordNetConcepts] is whether Kotlin's embedder resolved with WordNet. */
    data class Hashing(val dimension: Int, val wordNetConcepts: Boolean) : NativeRecallEmbedder

    /** A model's vector for the query, made in Kotlin; memories are matched through the vectors the banks saved in [space]. */
    class QueryVector(val space: String, val vector: FloatArray) : NativeRecallEmbedder
}

/** How a native recall embeds and reads words (rust/crates/aive-ffi `RecallOptions`). */
internal class NativeRecallOptions(
    val embedder: NativeRecallEmbedder = NativeRecallEmbedder.None,
    /** The second stage's space and query vector, when one is ready. */
    val second: Pair<String, FloatArray>? = null,
    /** Whether keyword matching tries base forms: only after [loadNativeWordNet]. */
    val wordNet: Boolean = false,
    /** [NativeVectorsEpoch.value] when the call was made. */
    val vectorsEpoch: Long = 0,
)

/**
 * Bumped whenever Kotlin saves vectors into any bank, so a native recall by query vector reads the saved vectors again (it cannot make them).
 * One count for the process: every tool's recall of a bank shares Rust's index of it.
 */
internal object NativeVectorsEpoch {
    var value: Long = 0L
        private set

    fun saved() {
        value += 1
    }
}

/**
 * Slice 2 of docs/RUST-MEMORY-SWITCHOVER.md: recall over a lineage of bank files, read-only, in one call into Rust (`aive_memory::recall`,
 * through rust/crates/aive-ffi). [bankPaths] are the banks' SQLite files, the workflow's own first. Kotlin keeps writing the files; Rust opens its
 * own read-only connection on each. On Android and the desktop a library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback; a bank Rust cannot read does too. The browser has no native
 * library and no bank file, so there these return `null` ([nativeRecallSupported] is false) and the caller uses [GraphMemoryTool], which is also
 * the oracle (`NativeCoreParityTest`).
 */
internal expect val nativeRecallSupported: Boolean

/** `GraphMemoryTool.grip(MemoryQuery)` over [bankPaths]. */
internal expect fun recallLineageNatively(bankPaths: List<String>, query: MemoryQuery, options: NativeRecallOptions): List<NativeRecallHit>?

/** `GraphMemoryTool.grip(MemoryTagQuery)` over [bankPaths]. */
internal expect fun recallLineageTagsNatively(bankPaths: List<String>, query: MemoryTagQuery, options: NativeRecallOptions): List<NativeRecallHit>?

/** `GraphMemoryTool.expand` over [bankPaths]. */
internal expect fun expandNatively(
    bankPaths: List<String>,
    nodeId: MemoryNodeId,
    resolution: MemoryResolution,
    maxResults: Int,
    includeConflicts: Boolean,
    options: NativeRecallOptions,
): List<NativeRecallHit>?

/** `GraphMemoryTool.termFrequency` over [bankPaths]. */
internal expect fun termFrequencyNatively(bankPaths: List<String>, term: String, options: NativeRecallOptions): MemoryTermFrequency?

/** Hands Rust the gzip'd WordNet resource (`aive-wordnet-v1.txt.gz`), once per process; a second call changes nothing. No-op in the browser. */
internal expect fun loadNativeWordNet(gz: ByteArray)

/** Slice 1's entry point, kept as the lineage of one bank with no embedder and no WordNet: `NativeCoreParityTest` compares it with [GraphMemoryTool]. */
internal fun recallBankNatively(bankPath: String, query: MemoryQuery): List<NativeRecallHit>? =
    recallLineageNatively(listOf(bankPath), query, NativeRecallOptions())

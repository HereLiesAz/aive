package com.hereliesaz.geministrator.memory

/*
 * Consolidation in the native core (rust/crates/aive-ffi/src/consolidate.rs): each is a pure function whose add-only result Kotlin commits
 * through the store it holds, under its own revision check; those that read a bank open a read-only connection for the call. The queue, the
 * packets and the model-backed clerks are Kotlin's.
 * A library that is missing or from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable], and so does a bank Rust
 * cannot read; there is no fallback. A store with no file is mirrored into one ([NativeBankMirror]).
 */

/** The built-in clerk for [role] over [packet]. The taggers and the category clerk need [MemoryLanguage] loaded. */
internal expect fun consolidateClerkNatively(role: MemoryMicroAgentRole, packet: MemoryWorkPacket, nowEpochMillis: Long): MemoryMutationBatch?

/** The contrast step for [episodeId]: divergence markers and the variant register (`consolidate_contrast`). */
internal expect fun consolidateContrastNatively(bankPath: String, episodeId: MemoryEpisodeId, nowEpochMillis: Long): MemoryMutationBatch?

/**
 * The contrast step for a merge (`consolidate_merge_contrast`), over the banks at [bankPaths] read as one: [sides] are the workflows of each
 * parent's lineage, and a memory is compared with those that came from another side only.
 */
internal expect fun consolidateMergeContrastNatively(bankPaths: List<String>, sides: List<List<String>>, nowEpochMillis: Long): MemoryMutationBatch?

/**
 * The summaries of the oldest [limit] links that lack one (`MemoryPairSummaries.step`), not yet written. [texts] and [vectors] are the
 * embeddings of the paragraphs the chain's centroid engine ranks ([pairSummaryTextsNatively] names them), index for index; both empty for a
 * chain with no embedder, which then answers with LexRank and Luhn.
 */
internal expect fun consolidatePairSummariesNatively(
    bankPath: String,
    nowEpochMillis: Long,
    limit: Int,
    texts: List<String>,
    vectors: List<List<Float>>,
): MemoryMutationBatch?

/** The paragraphs the centroid engine would embed for the oldest [limit] links that lack a summary, each once, in the order it asks. */
internal expect fun pairSummaryTextsNatively(bankPath: String, nowEpochMillis: Long, limit: Int): List<String>?

/** What a consolidation pass made, and the texts it lacks the vectors of: while there are any, [batch] is not final. */
internal class SimilarConsolidated(val batch: MemoryMutationBatch, val wanted: List<String>)

/**
 * Consolidation (`consolidate_similar`): memories the graphs and the vectors put together become one that says what they said, linked to
 * them. A memory of an episode in [protectedEpisodeIds] is left for later. [vectors] are the ones made so far, by text; null when there is
 * no embedder. Every member stays as it is.
 */
internal expect fun consolidateSimilarNatively(
    bankPath: String,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
    policy: MemoryConsolidationPolicy,
    nowEpochMillis: Long,
    vectors: Map<String, FloatArray>?,
): SimilarConsolidated?

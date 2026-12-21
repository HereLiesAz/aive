package com.hereliesaz.geministrator.memory

/** What kind of fold a [NativeFoldPlan] is (rust/crates/aive-ffi `FoldKind`). */
internal enum class NativeFoldKind { Bridge, Action, Cluster }

/**
 * One condensation the Rust cluster search offers, in the order Kotlin tries them: bridge folds, action folds, then ordinary clusters
 * (rust/crates/aive-ffi `FoldPlan`). [text] and [batch] are the engine's own for a bridge or action fold and empty for a cluster, whose wording a
 * clerk writes.
 */
internal data class NativeFoldPlan(
    val kind: NativeFoldKind,
    val memberIds: List<MemoryNodeId>,
    val clusterKey: String,
    val text: String,
    val batch: MemoryMutationBatch,
)

/*
 * Slice 5 of docs/RUST-MEMORY-SWITCHOVER.md: one entry point per consolidation pass family, each a pure function whose add-only result is a
 * [MemoryMutationBatch] Kotlin commits through the store it still holds, under its own revision check (Rust writes nothing before slice 4; the
 * bank-reading ones open their own read-only connection for the call). The model-backed clerks stay Kotlin: Kotlin builds the packet and
 * chooses the clerk, and what a clerk that needs a model wrote crosses back only as text, to be fitted ([consolidateFitCondensationNatively]).
 * On Android and the desktop a library that is missing or from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable],
 * and so does a bank Rust cannot read; there is no fallback. A store with no file is mirrored into one ([NativeBankMirror]).
 */

/**
 * The deterministic clerk for [role] over [packet] (the clerks of `ProgrammaticMemoryClerks`). The taggers and the salience filter run without the
 * language resources, as Kotlin's do when those are not loaded.
 */
internal expect fun consolidateClerkNatively(role: MemoryMicroAgentRole, packet: MemoryWorkPacket, nowEpochMillis: Long): MemoryMutationBatch?

/** The contrast step for [episodeId]: divergence markers and the variant register (`consolidate_contrast`). */
internal expect fun consolidateContrastNatively(bankPath: String, episodeId: MemoryEpisodeId, nowEpochMillis: Long): MemoryMutationBatch?

/**
 * The summaries of the oldest [limit] links that lack one (`MemoryPairSummaries.step`), not yet written. [texts] and [vectors] are the
 * embeddings of the paragraphs the chain's centroid engine ranks ([pairSummaryTextsNatively] names them), index for index; both empty for a
 * chain with no embedder, which then answers with LexRank and Luhn. [engine] is the summary model engine (the Summary Synthesizer, held by the
 * native core) the chain asks first; null for a chain with no model, whose first engine is then the centroid.
 */
internal expect fun consolidatePairSummariesNatively(
    bankPath: String,
    nowEpochMillis: Long,
    limit: Int,
    texts: List<String>,
    vectors: List<List<Float>>,
    engine: NativeSummaryEngine? = null,
): MemoryMutationBatch?

/** The paragraphs the centroid engine would embed for the oldest [limit] links that lack a summary, each once, in the order it asks. */
internal expect fun pairSummaryTextsNatively(bankPath: String, nowEpochMillis: Long, limit: Int): List<String>?

/** The condensations available for [episodeId]: bridge folds, action folds, then the ordinary clusters. */
internal expect fun consolidateCondensationPlansNatively(
    bankPath: String,
    episodeId: MemoryEpisodeId,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
    nowEpochMillis: Long,
): List<NativeFoldPlan>?

/**
 * The ordinary condensation clusters as member ids, largest first (`condensationClusters`); with [newestSettles] only those whose newest member
 * settles its older members' differences. Contrast is read through WordNet's lexicon when [MemoryLanguageResources] loaded it (the native core has
 * it too: `loadWordNet`), as [MemoryContrast] reads it here. [policy] sets when a group of similar memories is large enough to offer.
 */
internal expect fun consolidateCondensationClustersNatively(
    bankPath: String,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
    newestSettles: Boolean,
    policy: MemoryConsolidationPolicy,
): List<List<MemoryNodeId>>?

/**
 * [batch] (one version written for [sourceIds]) fitted to its sources' size budget, with the detail it drops as a linked memory and the edges
 * only the engine writes (`consolidate_fit_condensation`).
 */
internal expect fun consolidateFitCondensationNatively(bankPath: String, sourceIds: List<MemoryNodeId>, batch: MemoryMutationBatch): MemoryMutationBatch?

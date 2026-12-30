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

/**
 * [consolidateSimilarNatively] between memories of different banks (`consolidate_lineage`): [bankPaths] are the banks of a workflow's view, its
 * own first, and [views] the banks each of its ancestors sees. What one of those ancestors sees both of is left to it.
 */
internal expect fun consolidateLineageNatively(
    bankPaths: List<String>,
    views: List<List<String>>,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    policy: MemoryConsolidationPolicy,
    nowEpochMillis: Long,
    vectors: Map<String, FloatArray>?,
): SimilarConsolidated?

/** One paragraph-level block of a text, as the text writes it; [heading] is one with nothing under it. */
internal class MemoryBlock(val heading: Boolean, val text: String)

/** The blocks of [text], in order (`aive_memory::consolidate::section`): what the sectioner cuts between. */
internal expect fun textBlocksNatively(text: String): List<MemoryBlock>

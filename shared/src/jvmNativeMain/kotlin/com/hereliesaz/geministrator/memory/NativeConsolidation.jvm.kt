package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.ClerkItem
import uniffi.aive_ffi.ClerkPacket
import uniffi.aive_ffi.ClerkRole
import uniffi.aive_ffi.ConsolidationBatch
import uniffi.aive_ffi.ConsolidationPolicy
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.consolidateClerk
import uniffi.aive_ffi.consolidateContrast
import uniffi.aive_ffi.consolidateLineage
import uniffi.aive_ffi.consolidateMergeContrast
import uniffi.aive_ffi.consolidateSimilar
import uniffi.aive_ffi.textBlocks

/** The bank's own JSON codec: the one the SQLite rows are written in, which Rust's record bodies are proved equal to (`bank_parity.rs`). */
private val bodies get() = MemoryPersistence.defaultJson

internal fun <T> refusing(block: () -> T): T {
    NativeCore.require()
    return try {
        block()
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
}

private fun MemoryWorkItem.toNative() = ClerkItem(id = id, kind = kind, text = text, metadata = metadata)

private fun ConsolidationBatch.toKotlin() = MemoryMutationBatch(
    sectionsToAdd = sections.map { bodies.decodeFromString(MemorySection.serializer(), it) },
    nodesToAdd = nodes.map { bodies.decodeFromString(MemoryNode.serializer(), it) },
    edgesToAdd = edges.map { bodies.decodeFromString(MemoryEdge.serializer(), it) },
)

internal actual fun consolidateClerkNatively(role: MemoryMicroAgentRole, packet: MemoryWorkPacket, nowEpochMillis: Long): MemoryMutationBatch? = refusing {
    consolidateClerk(
        when (role) {
            MemoryMicroAgentRole.Sectioner -> ClerkRole.SECTIONER
            MemoryMicroAgentRole.SalienceFilter -> ClerkRole.SALIENCE_FILTER
            MemoryMicroAgentRole.NounTagger -> ClerkRole.NOUN_TAGGER
            MemoryMicroAgentRole.VerbTagger -> ClerkRole.VERB_TAGGER
            MemoryMicroAgentRole.PhraseSynthesizer -> ClerkRole.PHRASE_SYNTHESIZER
            MemoryMicroAgentRole.SummarySynthesizer -> ClerkRole.SUMMARY_SYNTHESIZER
            MemoryMicroAgentRole.CategoryClassifier -> ClerkRole.CATEGORY_CLASSIFIER
            MemoryMicroAgentRole.AssociationLinker -> error("The embedder has no packets")
        },
        ClerkPacket(
            queueId = packet.queueId.value,
            episodeId = packet.episodeId.value,
            stage = packet.stage.name,
            packetKey = packet.packetKey,
            items = packet.items.map { it.toNative() },
            neighborhood = packet.neighborhood.map { it.toNative() },
            instruction = packet.instruction,
        ),
        nowEpochMillis,
    ).toKotlin()
}

internal actual fun textBlocksNatively(text: String): List<MemoryBlock> = refusing {
    textBlocks(text).map { MemoryBlock(it.heading, it.text) }
}

internal actual fun consolidateContrastNatively(bankPath: String, episodeId: MemoryEpisodeId, nowEpochMillis: Long): MemoryMutationBatch? = refusing {
    consolidateContrast(bankPath, episodeId.value, nowEpochMillis).toKotlin()
}

internal actual fun consolidateMergeContrastNatively(bankPaths: List<String>, sides: List<List<String>>, nowEpochMillis: Long): MemoryMutationBatch? =
    refusing { consolidateMergeContrast(bankPaths, sides, nowEpochMillis).toKotlin() }

internal actual fun consolidateSimilarNatively(
    bankPath: String,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
    policy: MemoryConsolidationPolicy,
    nowEpochMillis: Long,
    vectors: Map<String, FloatArray>?,
): SimilarConsolidated? = refusing {
    val native = ConsolidationPolicy(
        policy.minimumSimilarityWeight,
    )
    val known = vectors.orEmpty().entries.toList()
    val made = consolidateSimilar(
        bankPath,
        protectedEpisodeIds.map { it.value },
        projectId,
        native,
        nowEpochMillis,
        vectors != null,
        known.map { it.key },
        known.map { it.value.asList() },
    )
    SimilarConsolidated(made.batch.toKotlin(), made.wanted)
}

internal actual fun consolidateLineageNatively(
    bankPaths: List<String>,
    views: List<List<String>>,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    policy: MemoryConsolidationPolicy,
    nowEpochMillis: Long,
    vectors: Map<String, FloatArray>?,
): SimilarConsolidated? = refusing {
    val known = vectors.orEmpty().entries.toList()
    val made = consolidateLineage(
        bankPaths,
        views,
        protectedEpisodeIds.map { it.value },
        ConsolidationPolicy(policy.minimumSimilarityWeight),
        nowEpochMillis,
        vectors != null,
        known.map { it.key },
        known.map { it.value.asList() },
    )
    SimilarConsolidated(made.batch.toKotlin(), made.wanted)
}

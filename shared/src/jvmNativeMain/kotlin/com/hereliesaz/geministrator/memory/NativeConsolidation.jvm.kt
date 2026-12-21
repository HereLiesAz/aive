package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.ClerkItem
import uniffi.aive_ffi.ClerkPacket
import uniffi.aive_ffi.ClerkRole
import uniffi.aive_ffi.ConsolidationBatch
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.FoldKind
import uniffi.aive_ffi.consolidateClerk
import uniffi.aive_ffi.consolidateCondensationClusters
import uniffi.aive_ffi.consolidateCondensationPlans
import uniffi.aive_ffi.consolidateContrast
import uniffi.aive_ffi.CondensationPolicy
import uniffi.aive_ffi.consolidateFitCondensation
import uniffi.aive_ffi.consolidatePairSummaries
import uniffi.aive_ffi.pairSummaryTexts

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

private fun MemoryMutationBatch.toNative() = ConsolidationBatch(
    sections = sectionsToAdd.map { bodies.encodeToString(MemorySection.serializer(), it) },
    nodes = nodesToAdd.map { bodies.encodeToString(MemoryNode.serializer(), it) },
    edges = edgesToAdd.map { bodies.encodeToString(MemoryEdge.serializer(), it) },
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
            MemoryMicroAgentRole.AssociationLinker -> ClerkRole.ASSOCIATION_LINKER
            MemoryMicroAgentRole.CondensationRewriter -> ClerkRole.CONDENSATION_REWRITER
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

internal actual fun consolidateContrastNatively(bankPath: String, episodeId: MemoryEpisodeId, nowEpochMillis: Long): MemoryMutationBatch? = refusing {
    consolidateContrast(bankPath, episodeId.value, nowEpochMillis).toKotlin()
}

internal actual fun consolidatePairSummariesNatively(
    bankPath: String,
    nowEpochMillis: Long,
    limit: Int,
    texts: List<String>,
    vectors: List<List<Float>>,
    engine: NativeSummaryEngine?,
): MemoryMutationBatch? = refusing {
    consolidatePairSummaries(
        bankPath,
        nowEpochMillis,
        limit.coerceAtLeast(0).toUInt(),
        texts,
        vectors,
        (engine as UniffiSummaryEngine?)?.engine,
    ).toKotlin()
}

internal actual fun pairSummaryTextsNatively(bankPath: String, nowEpochMillis: Long, limit: Int): List<String>? = refusing {
    pairSummaryTexts(bankPath, nowEpochMillis, limit.coerceAtLeast(0).toUInt())
}

internal actual fun consolidateCondensationPlansNatively(
    bankPath: String,
    episodeId: MemoryEpisodeId,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
    nowEpochMillis: Long,
): List<NativeFoldPlan>? = refusing {
    consolidateCondensationPlans(bankPath, episodeId.value, protectedEpisodeIds.map { it.value }, projectId, nowEpochMillis).map {
        NativeFoldPlan(
            kind = when (it.kind) {
                FoldKind.BRIDGE -> NativeFoldKind.Bridge
                FoldKind.ACTION -> NativeFoldKind.Action
                FoldKind.CLUSTER -> NativeFoldKind.Cluster
            },
            memberIds = it.memberIds.map(::MemoryNodeId),
            clusterKey = it.clusterKey,
            text = it.text,
            batch = it.batch.toKotlin(),
        )
    }
}

internal actual fun consolidateCondensationClustersNatively(
    bankPath: String,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
    newestSettles: Boolean,
    policy: MemoryConsolidationPolicy,
): List<List<MemoryNodeId>>? = refusing {
    val native = CondensationPolicy(
        policy.minimumSimilarityWeight,
        policy.condensationBatchSize.toUInt(),
        policy.maxSimilarPerKind.map { (kind, most) -> kind.name to most.toUInt() }.toMap(),
    )
    consolidateCondensationClusters(bankPath, protectedEpisodeIds.map { it.value }, projectId, newestSettles, native).map { ids -> ids.map(::MemoryNodeId) }
}

internal actual fun consolidateFitCondensationNatively(bankPath: String, sourceIds: List<MemoryNodeId>, batch: MemoryMutationBatch): MemoryMutationBatch? = refusing {
    consolidateFitCondensation(bankPath, sourceIds.map { it.value }, batch.toNative()).toKotlin()
}

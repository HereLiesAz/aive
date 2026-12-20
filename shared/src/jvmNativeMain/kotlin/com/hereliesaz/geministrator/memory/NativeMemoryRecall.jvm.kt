package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.RecallEmbedder
import uniffi.aive_ffi.RecallHit
import uniffi.aive_ffi.RecallOptions
import uniffi.aive_ffi.RecallQuery
import uniffi.aive_ffi.RecallResolution
import uniffi.aive_ffi.RecallScope
import uniffi.aive_ffi.RecallTagQuery
import uniffi.aive_ffi.SecondQueryVector
import uniffi.aive_ffi.expandLineageNode
import uniffi.aive_ffi.lineageTermFrequency
import uniffi.aive_ffi.loadWordNet
import uniffi.aive_ffi.recallLineage
import uniffi.aive_ffi.recallLineageTags

internal actual val nativeRecallSupported: Boolean = true

/** One crossing: the native core must be present and answer, or [NativeCoreUnavailable]; there is no fallback. */
private inline fun <T> crossing(call: () -> T): T {
    NativeCore.require()
    try {
        return call()
    } catch (refused: uniffi.aive_ffi.FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
}

private fun MemoryResolution.toNative(): RecallResolution = when (this) {
    MemoryResolution.Category -> RecallResolution.CATEGORY
    MemoryResolution.Summary -> RecallResolution.SUMMARY
    MemoryResolution.Phrase -> RecallResolution.PHRASE
    MemoryResolution.Tag -> RecallResolution.TAG
    MemoryResolution.Context -> RecallResolution.CONTEXT
}

private fun MemoryBankScope.toNative(): RecallScope = RecallScope(
    projectId = projectId,
    workflowRunId = workflowRunId,
    workflowDefinitionId = workflowDefinitionId,
    taskRunId = taskRunId,
    taskDefinitionId = taskDefinitionId,
    roleId = roleId,
)

private fun NativeRecallOptions.toNative(): RecallOptions = RecallOptions(
    embedder = when (val e = embedder) {
        NativeRecallEmbedder.None -> RecallEmbedder.None
        is NativeRecallEmbedder.Hashing -> RecallEmbedder.Hashing(e.dimension.toUInt(), e.wordNetConcepts)
        is NativeRecallEmbedder.QueryVector -> RecallEmbedder.QueryVector(e.space, e.vector.toList())
    },
    second = second?.let { (space, vector) -> SecondQueryVector(space, vector.toList()) },
    wordNet = wordNet,
    vectorsEpoch = vectorsEpoch.toULong(),
)

private fun RecallHit.toKotlin(): NativeRecallHit = NativeRecallHit(
    nodeId = nodeId,
    kind = MemoryNodeKind.valueOf(kind),
    text = text,
    score = score,
    conflictIds = conflictIds,
    deliberationIds = deliberationIds,
    outlineIds = outlineIds,
    pairs = pairs.map { NativeRecallPair(it.edgeId, it.relation, it.partnerId, it.summaryId) },
    validUntilEpochMillis = validUntilEpochMillis,
)

internal actual fun recallLineageNatively(bankPaths: List<String>, query: MemoryQuery, options: NativeRecallOptions): List<NativeRecallHit>? =
    crossing {
        recallLineage(
            bankPaths,
            RecallQuery(
                text = query.text,
                resolution = query.resolution.toNative(),
                maxResults = query.maxResults.coerceAtLeast(0).toUInt(),
                includeConflicts = query.includeConflicts,
                scope = MemoryBankScope(
                    projectId = query.projectId,
                    workflowRunId = query.workflowRunId,
                    workflowDefinitionId = query.workflowDefinitionId,
                    taskRunId = query.taskRunId,
                    taskDefinitionId = query.taskDefinitionId,
                    roleId = query.roleId,
                ).toNative(),
                expansionTerms = query.expansionTerms.toList(),
                validAtEpochMillis = query.validAtEpochMillis,
            ),
            options.toNative(),
        ).map { it.toKotlin() }
    }

internal actual fun recallLineageTagsNatively(bankPaths: List<String>, query: MemoryTagQuery, options: NativeRecallOptions): List<NativeRecallHit>? =
    crossing {
        recallLineageTags(
            bankPaths,
            RecallTagQuery(
                tags = query.tags,
                resolution = query.resolution.toNative(),
                maxResults = query.maxResults.coerceAtLeast(0).toUInt(),
                includeConflicts = query.includeConflicts,
                scope = query.scope.toNative(),
                validAtEpochMillis = query.validAtEpochMillis,
            ),
            options.toNative(),
        ).map { it.toKotlin() }
    }

internal actual fun expandNatively(
    bankPaths: List<String>,
    nodeId: MemoryNodeId,
    resolution: MemoryResolution,
    maxResults: Int,
    includeConflicts: Boolean,
    options: NativeRecallOptions,
): List<NativeRecallHit>? = crossing {
    expandLineageNode(bankPaths, nodeId.value, resolution.toNative(), maxResults.coerceAtLeast(0).toUInt(), includeConflicts, options.toNative())
        .map { it.toKotlin() }
}

internal actual fun termFrequencyNatively(bankPaths: List<String>, term: String, options: NativeRecallOptions): MemoryTermFrequency? = crossing {
    val found = lineageTermFrequency(bankPaths, term, options.toNative())
    MemoryTermFrequency(found.memories.toInt(), found.total.toInt())
}

internal actual fun loadNativeWordNet(gz: ByteArray) {
    crossing { loadWordNet(gz) }
}

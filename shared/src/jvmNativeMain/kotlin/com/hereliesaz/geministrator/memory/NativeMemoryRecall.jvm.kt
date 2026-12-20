package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.RecallQuery
import uniffi.aive_ffi.RecallResolution
import uniffi.aive_ffi.recallBank

internal actual fun recallBankNatively(bankPath: String, query: MemoryQuery): List<NativeRecallHit>? {
    NativeCore.require()
    val hits = try {
        recallBank(
            bankPath,
            RecallQuery(
                text = query.text,
                resolution = when (query.resolution) {
                    MemoryResolution.Category -> RecallResolution.CATEGORY
                    MemoryResolution.Summary -> RecallResolution.SUMMARY
                    MemoryResolution.Phrase -> RecallResolution.PHRASE
                    MemoryResolution.Tag -> RecallResolution.TAG
                    MemoryResolution.Context -> RecallResolution.CONTEXT
                },
                maxResults = query.maxResults.coerceAtLeast(0).toUInt(),
                includeConflicts = query.includeConflicts,
                projectId = query.projectId,
                workflowRunId = query.workflowRunId,
                workflowDefinitionId = query.workflowDefinitionId,
                taskRunId = query.taskRunId,
                taskDefinitionId = query.taskDefinitionId,
                roleId = query.roleId,
                expansionTerms = query.expansionTerms.toList(),
                validAtEpochMillis = query.validAtEpochMillis,
            ),
        )
    } catch (refused: uniffi.aive_ffi.FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
    return hits.map {
        NativeRecallHit(
            nodeId = it.nodeId,
            kind = MemoryNodeKind.valueOf(it.kind),
            text = it.text,
            score = it.score,
            conflictIds = it.conflictIds,
            deliberationIds = it.deliberationIds,
            outlineIds = it.outlineIds,
            pairEdgeIds = it.pairEdgeIds,
            validUntilEpochMillis = it.validUntilEpochMillis,
        )
    }
}

package com.hereliesaz.geministrator.memory

// The browser cannot load a native library and keeps no bank file; its consolidation is the Kotlin passes (docs/NATIVE-LIBRARIES.md).
internal actual fun consolidateClerkNatively(role: MemoryMicroAgentRole, packet: MemoryWorkPacket, nowEpochMillis: Long): MemoryMutationBatch? = null

internal actual fun consolidateContrastNatively(bankPath: String, episodeId: MemoryEpisodeId, nowEpochMillis: Long): MemoryMutationBatch? = null

internal actual fun consolidatePairSummariesNatively(bankPath: String, nowEpochMillis: Long, limit: Int): MemoryMutationBatch? = null

internal actual fun consolidateCondensationPlansNatively(
    bankPath: String,
    episodeId: MemoryEpisodeId,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
    nowEpochMillis: Long,
): List<NativeFoldPlan>? = null

internal actual fun consolidateFitCondensationNatively(bankPath: String, sourceIds: List<MemoryNodeId>, batch: MemoryMutationBatch): MemoryMutationBatch? = null

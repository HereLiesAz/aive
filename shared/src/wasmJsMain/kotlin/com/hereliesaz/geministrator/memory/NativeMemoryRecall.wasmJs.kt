package com.hereliesaz.geministrator.memory

// The browser cannot load a native library and keeps no bank file; its recall is GraphMemoryTool (docs/NATIVE-LIBRARIES.md).
internal actual val nativeRecallSupported: Boolean = false

internal actual fun recallLineageNatively(bankPaths: List<String>, query: MemoryQuery, options: NativeRecallOptions): List<NativeRecallHit>? = null

internal actual fun recallLineageTagsNatively(bankPaths: List<String>, query: MemoryTagQuery, options: NativeRecallOptions): List<NativeRecallHit>? = null

internal actual fun expandNatively(
    bankPaths: List<String>,
    nodeId: MemoryNodeId,
    resolution: MemoryResolution,
    maxResults: Int,
    includeConflicts: Boolean,
    options: NativeRecallOptions,
): List<NativeRecallHit>? = null

internal actual fun termFrequencyNatively(bankPaths: List<String>, term: String, options: NativeRecallOptions): MemoryTermFrequency? = null

internal actual fun loadNativeWordNet(gz: ByteArray) {}

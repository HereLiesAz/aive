package com.hereliesaz.geministrator.memory

/**
 * The contrast step of a store that has no file, run by the Rust core over a mirror of it ([NativeBankMirror]): what the tests that put a contrast
 * register into a bank by hand commit, now that the consolidator's contrast step is Rust's alone. The tests that drive [MemoryConsolidator] over an
 * in-memory store need nothing: the consolidator mirrors the store itself.
 */
internal suspend fun MemoryStore.nativeContrast(episodeId: MemoryEpisodeId, nowEpochMillis: Long): MemoryStoreMutation {
    val batch = checkNotNull(consolidateContrastNatively(NativeBankMirror(this).path(), episodeId, nowEpochMillis)) { "The native core has the contrast step" }
    return MemoryStoreMutation(sectionsToAdd = batch.sectionsToAdd, nodesToAdd = batch.nodesToAdd, edgesToAdd = batch.edgesToAdd)
}

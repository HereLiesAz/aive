package com.hereliesaz.geministrator.memory

/** [snapshot] behind the store's own default reads by key, for a test that needs no bank file. Read only. */
internal fun held(snapshot: MemorySnapshot): MemoryStore = object : MemoryStore {
    override suspend fun read(): MemorySnapshot = snapshot
    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean = error("Read only")
}

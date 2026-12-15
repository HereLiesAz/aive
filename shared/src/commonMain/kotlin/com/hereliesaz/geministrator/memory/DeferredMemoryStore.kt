package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.Deferred

/** Project memory banks that are still opening; every call waits for them. */
fun deferredMemoryBanks(banks: Deferred<MemoryBanks>): MemoryBanks = MemoryBanks(
    openBank = { projectId -> banks.await().store(projectId) },
    registry = object : MemoryBankRegistry {
        override suspend fun known(): Set<String> = banks.await().known().toSet()
        override suspend fun add(projectId: String) { banks.await().store(projectId) }
    },
)

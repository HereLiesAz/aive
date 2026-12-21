package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The native core reads a bank by its file: the file must reach it through the wrappers `MemoryBanks.store` builds (`LeasedBankStore`, `WorkflowBankStore`). */
class MemoryBankFilePathTest {
    private class FileStore(private val inner: MemoryStore = rustMemoryStore(allowExternalReferences = true)) : MemoryStore {
        override val bankFilePath: String = "/banks/w-1.db"
        override suspend fun read(): MemorySnapshot = inner.read()
        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean = inner.commit(expectedRevision, mutation)
    }

    @Test
    fun aWorkflowsBankHandsItsFileOnThroughTheWrappers() = runBlocking {
        val banks = MemoryBanks({ FileStore() })
        val own = banks.store("w-1").physicalBanks().firstOrNull()
        assertEquals("/banks/w-1.db", own?.store?.bankFilePath)
    }

    @Test
    fun aBankWithNoFileStaysWithoutOne() = runBlocking {
        val banks = MemoryBanks({ object : MemoryStore by rustMemoryStore(allowExternalReferences = true) { override val bankFilePath: String? = null } })
        assertEquals(null, banks.store("w-1").physicalBanks().first().store.bankFilePath)
    }

    @Test
    fun aBatchLargerThanTheEmbeddingCacheStillGetsEveryVector() = runBlocking {
        val chain = MemorySummarizerChain(embedder = MemoryTextEmbedder { texts -> texts.map { listOf(it.length.toFloat(), 1f) } })
        val texts = (0 until 5_000).map { "paragraph number $it" }
        val vectors = assertNotNull(chain.embeddings(texts))
        assertEquals(texts.size, vectors.size)
        assertEquals(texts.map { it.length.toFloat() }, vectors.map { it.first() })
    }
}

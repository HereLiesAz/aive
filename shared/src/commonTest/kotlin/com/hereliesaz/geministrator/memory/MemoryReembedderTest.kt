package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.space
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MemoryReembedderTest {
    private object Second : TextEmbedder {
        override val id = "second"
        override val version = 1
        override val dimension = 2
        override suspend fun embed(texts: List<String>): List<FloatArray> = texts.map { floatArrayOf(it.length.toFloat(), 1f) }
    }

    private fun node(id: String) = MemoryNode(MemoryNodeId(id), MemoryNodeKind.Summary, "text $id", createdAtEpochMillis = 1L)

    private fun fixture(count: Int): Triple<InMemoryVectorStore, suspend (String, Int) -> List<MemoryNode>, List<MemoryNode>> {
        val store = InMemoryVectorStore()
        val all = List(count) { node("n$it") }
        val missing: suspend (String, Int) -> List<MemoryNode> = { space, limit ->
            val have = store.fetch(space, all.map { it.id.value }).keys
            all.filter { it.id.value !in have }.take(limit)
        }
        return Triple(store, missing, all)
    }

    @Test
    fun everyMemoryGetsAVectorInTheSecondSpaceOnly() = runTest {
        val (store, missing, all) = fixture(70)
        val done = MemoryReembedder(Second, store, missing, batchSize = 32).run()
        assertEquals(70, done)
        assertEquals(70, store.count(Second.space))
        assertEquals(0, store.count("other"))
    }

    @Test
    fun yieldingStopsBetweenBatchesAndARerunResumes() = runTest {
        val (store, missing, _) = fixture(70)
        val reembedder = MemoryReembedder(Second, store, missing, batchSize = 32)
        assertEquals(32, reembedder.run(maxBatches = 1))
        assertEquals(38, reembedder.run())
    }
}

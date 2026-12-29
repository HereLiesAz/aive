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
    fun theModelIsHeldAcrossTheBatchesOfOneRun() = runTest {
        val (store, missing, _) = fixture(70)
        var held = 0
        val model = object : TextEmbedder by Second {
            override suspend fun whileLoaded(work: suspend () -> Unit) {
                held++
                work()
            }
        }
        assertEquals(70, MemoryReembedder(model, store, missing, batchSize = 32).run())
        assertEquals(1, held)
    }

    @Test
    fun yieldingStopsBetweenBatchesAndARerunResumes() = runTest {
        val (store, missing, _) = fixture(70)
        val reembedder = MemoryReembedder(Second, store, missing, batchSize = 32)
        assertEquals(32, reembedder.run(maxBatches = 1))
        assertEquals(38, reembedder.run())
    }

    @Test
    fun tagsAreEmbeddedAndLinkedOnceEveryMemoryHasItsVector() = runTest {
        val (store, missing, _) = fixture(1)
        val linked = LinkedHashMap<String, FloatArray>()
        val tagged = object : MemoryVectorStore by store {
            override suspend fun tagsWithoutVectors(space: String, limit: Int): List<String> = listOf("checkout", "register").filter { it !in linked }.take(limit)
            override suspend fun linkTags(space: String, tags: List<String>, vectors: List<FloatArray>) { tags.zip(vectors).toMap(linked) }
        }
        val reembedder = MemoryReembedder(Second, tagged, missing, batchSize = 32)
        assertEquals(1, reembedder.run(maxBatches = 1))
        assertEquals(0, linked.size, "the memories come first")
        assertEquals(2, reembedder.run())
        assertEquals(listOf("checkout", "register"), linked.keys.toList())
    }
}

class SecondModelEmbedderTest {
    @kotlin.test.Test
    fun opensWithTheModelsWidthAndNothingWithoutAModel() = kotlinx.coroutines.test.runTest {
        val open = SecondModelEmbedder.open("m") { texts -> texts.map { listOf(3f, 4f) } }
        kotlin.test.assertEquals(2, open?.dimension)
        kotlin.test.assertEquals("model:m", open?.id)
        kotlin.test.assertEquals(listOf(0.6f, 0.8f), open?.embed(listOf("x"))?.single()?.toList())
        kotlin.test.assertEquals(null, SecondModelEmbedder.open("m") { error("not installed") })
    }
}

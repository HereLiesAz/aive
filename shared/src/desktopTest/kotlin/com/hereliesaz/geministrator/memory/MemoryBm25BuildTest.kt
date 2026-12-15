package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** The chunked, yielding build makes the same index as the one-pass constructor. */
class MemoryBm25BuildTest {
    private val words = listOf("keystore", "release", "signing", "fern", "gradle", "build", "cache", "vector", "recall", "memory", "queue", "tag")

    private fun nodes() = (0 until 450).map { i ->
        MemoryNode(
            MemoryNodeId("n$i"), MemoryNodeKind.Phrase,
            "${words[i % words.size]} ${words[(i * 7 + 3) % words.size]} ${words[(i * 5 + 1) % words.size]} item$i",
            createdAtEpochMillis = i.toLong(), metadata = mapOf("k" to words[(i * 3) % words.size]),
        )
    }

    @Test
    fun theChunkedBuildScoresAndCountsLikeTheOnePassConstructor() = runBlocking {
        val nodes = nodes()
        val whole = MemoryBm25Index(nodes)
        val chunked = MemoryBm25Index.build(nodes)
        val weights = mapOf("keystore" to 1.0, "recall" to 0.7, "item9" to 0.4, "absent" to 1.0)
        assertEquals(whole.candidates(weights.keys, nodes.map { it.id }.toSet()), chunked.candidates(weights.keys, nodes.map { it.id }.toSet()))
        weights.keys.forEach { assertEquals(whole.frequency(it), chunked.frequency(it)); assertEquals(whole.idf(it), chunked.idf(it)) }
        nodes.forEach { assertEquals(whole.score(it.id, weights), chunked.score(it.id, weights), it.id.value) }
    }
}

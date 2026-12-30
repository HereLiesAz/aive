package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Kotlin reading a bank the Rust `aive-memory` crate wrote (rust/crates/aive-memory/tests/fixtures/rust-bank/memory.db): the other half of the
 * parity proof whose first half is the Rust test that reads a Kotlin-written bank. The file is copied first; opening it must not touch the original.
 */
class RustBankFixtureTest {
    private fun openCopy(): ClosableMemoryStore {
        val source = File("../rust/crates/aive-memory/tests/fixtures/rust-bank/memory.db")
        assertTrue(source.isFile, "Rust-written fixture bank missing at ${source.absolutePath}")
        val copy = File(createTempDirectory("aive-rust-bank").toFile(), "memory.db")
        source.copyTo(copy)
        return desktopMemoryBank(copy)
    }

    @Test
    fun readsEveryRowTheRustCrateWrote() = runBlocking {
        val store = openCopy()
        val snapshot = store.read()
        assertEquals(3L, snapshot.revision)
        assertEquals(2, snapshot.episodes.size)
        assertEquals(1, snapshot.sections.size)
        assertEquals(listOf("ctx-1", "tag:gradle", "tag:build", "sum-1", "sum-2", "ctx-2", "ctx-3", "ctx-4"), snapshot.nodes.map { it.id.value })
        // It was written in an older schema: what it linked a tag to is now the tag's list, and a link of likeness is gone.
        assertEquals(listOf(MemoryRelationKind.Summarizes), snapshot.edges.map { it.relation })
        assertEquals(
            mapOf("tag:gradle" to setOf("ctx-1"), "tag:build" to setOf("ctx-1")),
            snapshot.tagged.associate { it.tag.value to it.memories.keys },
        )
        assertEquals(MemoryQueueStatus.Failed, snapshot.queue.single().status)
        assertEquals("model said no", snapshot.queue.single().lastError)
        val tag = snapshot.nodes.first { it.id == memoryTagId("Gradle") }
        assertEquals("gradlew build-tool", tag.metadata["aliases"])
        assertEquals(0.7f, tag.salience)
        assertTrue(snapshot.episodes.first().chunks.any { it.text.contains("Café 😀") })
        store.close()
    }

    @Test
    fun keyedReadsAndVectorsWorkOnIt() = runBlocking {
        val store = openCopy()
        assertEquals(8, store.memoryCount())
        assertEquals("ctx-1", store.firstNodeId()?.value)
        assertTrue(store.candidatesByTerms(listOf("gradle", "daemon"), 5).map { it.value }.contains("ctx-1"))
        // The bank is of an older schema, whose text hashes were counted another way: its vectors are gone, to be made again.
        val vectors = assertNotNull(store.vectors)
        assertEquals(emptyMap(), vectors.fetch("hash:test:4", listOf("ctx-1")))
        vectors.save("hash:test:4", listOf(StoredVector("ctx-1", 7, floatArrayOf(1f, 0f, 0.5f, -0.25f))))
        val vector = assertNotNull(vectors.fetch("hash:test:4", listOf("ctx-1"))["ctx-1"])
        // Kept at length 1 and one byte a number, so it points where (1, 0, 0.5, -0.25) does, to a hundredth.
        assertEquals(4, vector.size)
        listOf(0.8729f, 0f, 0.4364f, -0.2182f).forEachIndexed { i, expected -> assertEquals(expected, vector[i], 0.01f, "${vector.toList()}") }
        // And it can be written to: the revision moves, the old rows stay.
        val episode = MemoryEpisode(MemoryEpisodeId("kotlin-added"), "s", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 9)
        assertTrue(store.commit(3, MemoryStoreMutation(episodesToAdd = listOf(episode))))
        assertEquals(4L, store.read().revision)
        store.close()
    }
}

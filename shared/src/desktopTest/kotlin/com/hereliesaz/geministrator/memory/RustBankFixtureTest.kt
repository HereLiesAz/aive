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
        assertEquals(listOf("ctx-1", "noun-gradle", "verb-build", "sum-1", "sum-2", "ctx-2", "ctx-3", "ctx-4"), snapshot.nodes.map { it.id.value })
        assertEquals(5, snapshot.edges.size)
        assertEquals(MemoryQueueStatus.Failed, snapshot.queue.single().status)
        assertEquals("model said no", snapshot.queue.single().lastError)
        assertEquals(listOf("noun-gradle|verb-build"), snapshot.declinedCondensations)
        val tag = snapshot.nodes.first { it.id.value == "noun-gradle" }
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
        assertEquals(setOf("sum-1"), store.supersededAmong(listOf(MemoryNodeId("sum-1"), MemoryNodeId("sum-2"))).map { it.value }.toSet())
        assertTrue(store.candidatesByTerms(listOf("gradle", "daemon"), 5).map { it.value }.contains("ctx-1"))
        val vector = assertNotNull(store.vectors!!.fetch("hash:test:4", listOf("ctx-1"))["ctx-1"])
        assertEquals(listOf(1f, 0f, 0.5f, -0.25f), vector.toList())
        // And it can be written to: the revision moves, the old rows stay.
        val episode = MemoryEpisode(MemoryEpisodeId("kotlin-added"), "s", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 9)
        assertTrue(store.commit(3, MemoryStoreMutation(episodesToAdd = listOf(episode))))
        assertEquals(4L, store.read().revision)
        store.close()
    }
}

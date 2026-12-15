package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import java.io.File
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** A keyed read that meets a record it cannot decode says the bank is corrupt, as a whole-bank read does, not a raw serialization error. */
class SqlMemoryStoreKeyedCorruptionTest {
    @Test
    fun anUndecodableNodeRowIsACorruptBank() {
        val file = File.createTempFile("aive-corrupt", ".db").apply { deleteOnExit() }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            val node = MemoryNode(MemoryNodeId("n"), MemoryNodeKind.Phrase, "keystore", createdAtEpochMillis = 1L)
            store.commit(store.read().revision, MemoryStoreMutation(nodesToAdd = listOf(node)))
            (store as? ClosableMemoryStore)?.close()
        }
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { it.createStatement().executeUpdate("UPDATE memory_node SET body = '{not json'") }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            assertFailsWith<MemoryStoreCorruptionException> { store.nodesByIds(listOf(MemoryNodeId("n"))) }
            (store as? ClosableMemoryStore)?.close()
        }
    }
}

class SqlMemoryStoreEpisodeIdsTest {
    @Test
    fun episodeIdsAreReadWithoutLoadingTheBank() {
        val file = File.createTempFile("aive-episodes", ".db").apply { deleteOnExit() }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            val episode = MemoryEpisode(id = MemoryEpisodeId("e1"), sourceSessionId = "s", userPrompt = "prompt", chunks = emptyList(), createdAtEpochMillis = 1L)
            store.commit(store.read().revision, MemoryStoreMutation(episodesToAdd = listOf(episode)))
            (store as? ClosableMemoryStore)?.close()
            val reopened = desktopSqlMemoryStore(file)
            kotlin.test.assertEquals(listOf("e1"), reopened.episodeIds().map { it.value })
            (reopened as? ClosableMemoryStore)?.close()
        }
    }
}

class SqlMemoryStoreRevisionTest {
    @Test
    fun theRevisionIsReadWithoutLoadingTheBank() {
        val file = File.createTempFile("aive-revision", ".db").apply { deleteOnExit() }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            val node = MemoryNode(MemoryNodeId("n"), MemoryNodeKind.Phrase, "keystore", createdAtEpochMillis = 1L)
            store.commit(store.read().revision, MemoryStoreMutation(nodesToAdd = listOf(node)))
            val expected = store.read().revision
            (store as? ClosableMemoryStore)?.close()
            val reopened = desktopSqlMemoryStore(file)
            kotlin.test.assertEquals(expected, reopened.revision())
            (reopened as? ClosableMemoryStore)?.close()
        }
    }
}

class SqlMemoryStoreEpisodeSourceTest {
    @Test
    fun aBankFromBeforeTheSourceColumnIsUpgradedAndFilledLazily() {
        val file = File.createTempFile("aive-source", ".db").apply { deleteOnExit() }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            val episode = MemoryEpisode(id = MemoryEpisodeId("e1"), sourceSessionId = "sess", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
            store.commit(store.read().revision, MemoryStoreMutation(episodesToAdd = listOf(episode)))
            (store as? ClosableMemoryStore)?.close()
        }
        // A row made before the column existed holds NULL there.
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { it.createStatement().executeUpdate("UPDATE memory_episode SET source_session_id = NULL") }
        runBlocking {
            val reopened = desktopSqlMemoryStore(file)
            kotlin.test.assertEquals(listOf("e1"), reopened.episodesBySource("sess").map { it.id.value })
            kotlin.test.assertEquals(emptyList(), reopened.episodesBySource("other"))
            (reopened as? ClosableMemoryStore)?.close()
        }
    }
}

class SqlMemoryStoreQueueByStatusTest {
    @Test
    fun sectionsAreReadByIdWithoutLoadingTheBank() {
        val file = File.createTempFile("aive-sections", ".db").apply { deleteOnExit() }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            val episode = MemoryEpisode(id = MemoryEpisodeId("e1"), sourceSessionId = "s", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
            val section = MemorySection(MemorySectionId("s1"), MemoryEpisodeId("e1"), emptySet(), 0, "text")
            store.commit(store.read().revision, MemoryStoreMutation(episodesToAdd = listOf(episode), sectionsToAdd = listOf(section)))
            kotlin.test.assertEquals(listOf("s1"), store.sectionsByIds(listOf(MemorySectionId("s1"), MemorySectionId("zz"))).map { it.id.value })
            (store as? ClosableMemoryStore)?.close()
        }
    }

    @Test
    fun queueEntriesAreReadByStatusWithoutLoadingTheBank() {
        val file = File.createTempFile("aive-queue", ".db").apply { deleteOnExit() }
        runBlocking {
            val store = desktopSqlMemoryStore(file)
            MemoryConsolidationQueue(store).enqueueSession(
                MemorySessionEnvelope("a", workflowRunId = "wf", userPrompt = "Something about keystores.", parts = emptyList(), closedAtEpochMillis = 1L),
            )
            val all = store.read().queue
            kotlin.test.assertEquals(all.filter { it.status == MemoryQueueStatus.Pending }.map { it.id }, store.queueEntries(MemoryQueueStatus.Pending).map { it.id })
            kotlin.test.assertEquals(emptyList(), store.queueEntries(MemoryQueueStatus.Failed))
            (store as? ClosableMemoryStore)?.close()
        }
    }
}

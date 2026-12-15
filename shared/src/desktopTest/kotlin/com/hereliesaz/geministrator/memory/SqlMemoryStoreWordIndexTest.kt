package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import java.io.File
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals

/** Recall starts from words: the bank answers "which memories hold these words" from its own index, filled as memories are written. */
class SqlMemoryStoreWordIndexTest {
    private fun file() = File.createTempFile("aive-words", ".db").apply { deleteOnExit() }

    private fun node(id: String, text: String, kind: MemoryNodeKind = MemoryNodeKind.Phrase) =
        MemoryNode(MemoryNodeId(id), kind, text, createdAtEpochMillis = 1L)

    private suspend fun SqlMemoryStore.write(vararg nodes: MemoryNode) {
        assertEquals(true, commit(read().revision, MemoryStoreMutation(nodesToAdd = nodes.toList())))
    }

    @Test
    fun theMemoryHoldingMostOfTheWordsComesFirst() = runBlocking {
        val store = desktopSqlMemoryStore(file())
        store.write(
            node("a", "rotate the signing keystore before release"),
            node("b", "water the fern on tuesdays"),
            node("c", "the release notes mention the keystore"),
        )
        assertEquals(listOf("a", "c"), store.candidatesByTerms(memoryQueryTerms("keystore release signing"), 5).map { it.value })
        assertEquals(listOf("b"), store.candidatesByTerms(memoryQueryTerms("fern"), 5).map { it.value })
        assertEquals(emptyList(), store.candidatesByTerms(memoryQueryTerms("nothing here matches"), 5))
    }

    @Test
    fun onlyClerkMadeMemoriesAreIndexed() = runBlocking {
        val store = desktopSqlMemoryStore(file())
        store.write(node("p", "keystore", MemoryNodeKind.PairSummary), node("q", "keystore"))
        assertEquals(listOf("q"), store.candidatesByTerms(memoryQueryTerms("keystore"), 5).map { it.value })
    }

    @Test
    fun theLimitCutsTheList() = runBlocking {
        val store = desktopSqlMemoryStore(file())
        store.write(*(0 until 10).map { node("n$it", "shared word number$it") }.toTypedArray())
        assertEquals(3, store.candidatesByTerms(memoryQueryTerms("shared"), 3).size)
    }

    @Test
    fun aBankMadeBeforeTheTableExistedIsFilledOnFirstUse() = runBlocking {
        val path = file()
        desktopSqlMemoryStore(path).run {
            write(node("a", "ancient keystore"), node("b", "another thing"))
            close()
        }
        DriverManager.getConnection("jdbc:sqlite:${path.absolutePath}").use { connection ->
            connection.createStatement().use { it.execute("DROP TABLE memory_term") }
            connection.createStatement().use { it.execute("DELETE FROM memory_meta WHERE key LIKE 'terms_%'") }
            // 3.sqm (the episode source column) is applied after 2.sqm.
            connection.createStatement().use { it.execute("DROP INDEX memory_episode_source") }
            connection.createStatement().use { it.execute("ALTER TABLE memory_episode DROP COLUMN source_session_id") }
            connection.createStatement().use { it.execute("PRAGMA user_version = 2") }
        }
        val store = desktopSqlMemoryStore(path)
        assertEquals(listOf("a"), store.candidatesByTerms(memoryQueryTerms("keystore"), 5).map { it.value })
    }

    @Test
    fun clearingTheBankClearsTheIndexAndAReplaceIndexesWhatItWrites() = runBlocking {
        val store = desktopSqlMemoryStore(file())
        store.write(node("a", "keystore"))
        store.replace(MemorySnapshot(nodes = listOf(node("z", "lantern"))))
        assertEquals(emptyList(), store.candidatesByTerms(memoryQueryTerms("keystore"), 5))
        assertEquals(listOf("z"), store.candidatesByTerms(memoryQueryTerms("lantern"), 5).map { it.value })
    }
}

package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import java.io.File
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The vectors a bank saves for recall: a round trip, pages, spaces, and a bank made before the table existed. */
class SqlMemoryStoreVectorsTest {
    private fun file() = File.createTempFile("aive-vectors", ".db").apply { deleteOnExit() }

    private fun vector(seed: Int) = FloatArray(8) { (seed + it).toFloat() / 100f }

    private suspend fun SqlMemoryStore.loaded(space: String): Map<String, Pair<Int, FloatArray>> {
        val seen = LinkedHashMap<String, Pair<Int, FloatArray>>()
        vectors.load(space) { id, hash, v -> seen[id] = hash to v }
        return seen
    }

    @Test
    fun vectorsComeBackAsSavedAndSurviveReopening() = runBlocking {
        val path = file()
        desktopSqlMemoryStore(path).run {
            vectors.save("space-a", listOf(StoredVector("n1", 11, vector(1)), StoredVector("n2", 22, vector(2))))
            close()
        }
        val back = desktopSqlMemoryStore(path).loaded("space-a")
        assertEquals(listOf("n1", "n2"), back.keys.toList())
        assertEquals(11, back.getValue("n1").first)
        assertTrue(vector(2).contentEquals(back.getValue("n2").second))
    }

    @Test
    fun savingAgainReplacesTheRowAndSpacesStayApart() = runBlocking {
        val store = desktopSqlMemoryStore(file())
        store.vectors.save("a", listOf(StoredVector("n1", 1, vector(1))))
        store.vectors.save("a", listOf(StoredVector("n1", 2, vector(9))))
        store.vectors.save("b", listOf(StoredVector("n1", 3, vector(5))))
        assertEquals(2, store.loaded("a").getValue("n1").first)
        assertEquals(3, store.loaded("b").getValue("n1").first)
        assertEquals(1, store.loaded("a").size)
    }

    @Test
    fun morethanOnePageIsStreamedWholeAndInOrder() = runBlocking {
        val store = desktopSqlMemoryStore(file())
        val rows = (0 until 2_500).map { StoredVector("n%05d".format(it), it, vector(it % 50)) }
        store.vectors.save("a", rows)
        val back = store.loaded("a")
        assertEquals(2_500, back.size)
        assertEquals(rows.map { it.nodeId }, back.keys.toList())
    }

    @Test
    fun committingToTheBankNeverDropsItsVectors() = runBlocking {
        val store = desktopSqlMemoryStore(file())
        store.vectors.save("a", listOf(StoredVector("n1", 1, vector(1))))
        val node = MemoryNode(MemoryNodeId("n2"), MemoryNodeKind.Phrase, "another", createdAtEpochMillis = 1L)
        assertTrue(store.commit(store.revision(), MemoryStoreMutation(nodesToAdd = listOf(node))))
        assertEquals(listOf("n1"), store.loaded("a").keys.toList())
    }

    @Test
    fun aBankMadeBeforeTheTableExistedIsUpgradedInPlace() = runBlocking {
        val path = file()
        desktopSqlMemoryStore(path).close()
        // Make it look like a bank from before: no vector table, the old schema version.
        DriverManager.getConnection("jdbc:sqlite:${path.absolutePath}").use { connection ->
            connection.createStatement().use { it.execute("DROP TABLE memory_vector") }
            // 2.sqm (the word index) is applied after 1.sqm, so a version-1 bank has no term table either.
            connection.createStatement().use { it.execute("DROP TABLE memory_term") }
            // 3.sqm (the episode source column) too.
            connection.createStatement().use { it.execute("DROP INDEX memory_episode_source") }
            connection.createStatement().use { it.execute("ALTER TABLE memory_episode DROP COLUMN source_session_id") }
            connection.createStatement().use { it.execute("PRAGMA user_version = 1") }
        }
        val store = desktopSqlMemoryStore(path)
        store.vectors.save("a", listOf(StoredVector("n1", 1, vector(1))))
        assertEquals(1, store.loaded("a").size)
    }
}

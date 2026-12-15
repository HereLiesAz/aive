package com.hereliesaz.geministrator.memory

import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.hereliesaz.geministrator.memory.db.MemoryDatabase
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A commit on a bank not held in memory reads the rows it names, not the bank (docs/architecture/BOUNDED_MEMORY.md). */
class SqlMemoryStoreKeyedCommitTest {
    /** Records every query's SQL, so a test can prove which tables a commit read. */
    private class CountingDriver(private val inner: SqlDriver) : SqlDriver by inner {
        val queries = mutableListOf<String>()
        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            queries += sql
            return inner.executeQuery(identifier, sql, mapper, parameters, binders)
        }
    }

    private fun path() = File.createTempFile("aive-keyed", ".db").apply { deleteOnExit() }

    private fun open(file: File, counting: Boolean = false): Pair<SqlMemoryStore, CountingDriver?> {
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties(), MemoryDatabase.Schema.synchronous())
        val counter = if (counting) CountingDriver(driver) else null
        return SqlMemoryStore(counter ?: driver) to counter
    }

    private fun node(id: String, text: String = id) =
        MemoryNode(MemoryNodeId(id), MemoryNodeKind.Phrase, text, createdAtEpochMillis = 1L)

    private fun edge(id: String, from: String, to: String, relation: MemoryRelationKind = MemoryRelationKind.AssociatedWith) =
        MemoryEdge(MemoryEdgeId(id), MemoryNodeId(from), MemoryNodeId(to), relation, createdAtEpochMillis = 1L)

    private fun bank(size: Int): File {
        val file = path()
        val (store, _) = open(file)
        runBlocking {
            assertTrue(store.commit(0, MemoryStoreMutation(nodesToAdd = (0 until size).map { node("n$it") })))
            store.close()
        }
        return file
    }

    @Test
    fun aCommitOnAnUnloadedBankReadsNoWholeTable() = runBlocking {
        val file = bank(300)
        val (store, counter) = open(file, counting = true)
        val added = store.commit(1, MemoryStoreMutation(nodesToAdd = listOf(node("fresh")), edgesToAdd = listOf(edge("e", "fresh", "n7"))))
        assertTrue(added)
        val reads = counter!!.queries
        assertTrue(reads.none { "ORDER BY rowid" in it && "FROM memory_node" in it }, "no whole-bank node read: $reads")
        assertTrue(reads.none { "FROM memory_edge ORDER BY rowid" in it }, "no whole-bank edge read: $reads")
        // The write landed and a fresh read sees it.
        val snapshot = store.read()
        assertEquals(2L, snapshot.revision)
        assertEquals(302 - 1, snapshot.nodes.size)
        assertEquals(1, snapshot.edges.size)
    }

    @Test
    fun theSameRulesStillHold() = runBlocking {
        val file = bank(5)
        val (store, _) = open(file)
        assertFalse(store.commit(9, MemoryStoreMutation(nodesToAdd = listOf(node("x")))), "a stale revision is refused")
        assertFailsWith<IllegalArgumentException> { store.commit(1, MemoryStoreMutation(nodesToAdd = listOf(node("n1")))) }
        assertFailsWith<IllegalArgumentException> { store.commit(1, MemoryStoreMutation(edgesToAdd = listOf(edge("e", "n1", "ghost")))) }
        store.commit(1, MemoryStoreMutation(edgesToAdd = listOf(edge("e", "n1", "n2"))))
        assertFailsWith<IllegalArgumentException> { store.commit(2, MemoryStoreMutation(edgesToAdd = listOf(edge("e", "n1", "n3")))) }
        // Nothing from the refused commits reached the bank.
        assertEquals(2L, store.read().revision)
    }

    @Test
    fun aRewriteLongerThanItsPredecessorIsRefusedWithoutLoadingTheBank() = runBlocking {
        val file = bank(5)
        val (store, counter) = open(file, counting = true)
        val long = node("v", "x".repeat(500))
        val grown = MemoryStoreMutation(
            nodesToAdd = listOf(long),
            edgesToAdd = listOf(edge("s", "v", "n1", MemoryRelationKind.Supersedes)),
        )
        assertFailsWith<IllegalArgumentException> { store.commit(1, grown) }
        assertTrue(counter!!.queries.none { "ORDER BY rowid" in it && "FROM memory_node" in it })
        assertEquals(1L, store.read().revision)
    }

    /** The verdicts of a fixed run of commits: accepted, refused as stale, or refused as invalid. */
    private suspend fun verdicts(store: SqlMemoryStore): List<String> {
        suspend fun ask(revision: Long, mutation: MemoryStoreMutation) =
            try { if (store.commit(revision, mutation)) "accepted" else "stale" } catch (_: IllegalArgumentException) { "invalid" }
        return listOf(
            ask(9, MemoryStoreMutation(nodesToAdd = listOf(node("x")))),
            ask(1, MemoryStoreMutation(nodesToAdd = listOf(node("n1")))),
            ask(1, MemoryStoreMutation(edgesToAdd = listOf(edge("e", "n1", "ghost")))),
            ask(1, MemoryStoreMutation(edgesToAdd = listOf(edge("e", "n1", "n2")))),
            ask(2, MemoryStoreMutation(edgesToAdd = listOf(edge("e", "n1", "n3")))),
            ask(2, MemoryStoreMutation(nodesToAdd = listOf(node("v", "x".repeat(500))), edgesToAdd = listOf(edge("s", "v", "n1", MemoryRelationKind.Supersedes)))),
            ask(2, MemoryStoreMutation(nodesToAdd = listOf(node("w")), edgesToAdd = listOf(edge("f", "w", "n2")))),
        )
    }

    @Test
    fun aBankHeldInMemoryAcceptsAndRefusesExactlyAsAnUnloadedOneDoes() = runBlocking {
        val unloaded = verdicts(open(bank(5)).first)
        val (held, _) = open(bank(5))
        held.read() // the bank is now held in memory
        assertEquals(unloaded, verdicts(held))
        // The held snapshot followed the accepted commits.
        val after = held.read()
        assertEquals(setOf("e", "f"), after.edges.map { it.id.value }.toSet())
        assertTrue(after.nodes.any { it.id.value == "w" })
    }
}

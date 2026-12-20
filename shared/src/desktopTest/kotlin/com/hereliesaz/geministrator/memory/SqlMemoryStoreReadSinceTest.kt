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
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The store holds no decoded copy of a bank (docs/architecture/BOUNDED_MEMORY.md): [SqlMemoryStore.read] decodes it every time, and
 * [SqlMemoryStore.readSince] advances an earlier read by the rows written since, which must always equal a whole read.
 */
class SqlMemoryStoreReadSinceTest {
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

    private fun open(file: File): Pair<SqlMemoryStore, CountingDriver> {
        val driver = CountingDriver(JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties(), MemoryDatabase.Schema.synchronous()))
        return SqlMemoryStore(driver, allowExternalReferences = true) to driver
    }

    private fun file() = File.createTempFile("aive-readsince", ".db").apply { deleteOnExit() }

    private fun CountingDriver.wholeReads(table: String) = queries.count { "FROM $table ORDER BY rowid" in it }

    /** A random commit that is valid against [snapshot]: new episodes with sections, memories citing them, links between held memories, queue entries and changes, declines. */
    private fun mutation(random: Random, step: Int, snapshot: MemorySnapshot): MemoryStoreMutation {
        val episodes = (0 until random.nextInt(3)).map {
            MemoryEpisode(MemoryEpisodeId("e$step-$it"), "s$step-$it", userPrompt = "p$step", chunks = emptyList(), createdAtEpochMillis = step.toLong())
        }
        val sections = episodes.flatMap { ep -> (0 until random.nextInt(3)).map { MemorySection(MemorySectionId("${ep.id.value}-s$it"), ep.id, emptySet(), it, "t$it") } }
        val heldEpisodes = snapshot.episodes.map { it.id } + episodes.map { it.id }
        val nodes = (0 until random.nextInt(5)).map { j ->
            MemoryNode(
                MemoryNodeId("n$step-$j"), MemoryNodeKind.Phrase, "memory $step $j",
                sourceEpisodeIds = if (heldEpisodes.isNotEmpty() && random.nextBoolean()) setOf(heldEpisodes.random(random)) else emptySet(),
                createdAtEpochMillis = step.toLong(),
            )
        }
        val heldNodes = snapshot.nodes.map { it.id } + nodes.map { it.id }
        val edges = if (heldNodes.size < 2) emptyList() else (0 until random.nextInt(4)).mapNotNull { k ->
            val from = heldNodes.random(random)
            val to = heldNodes.random(random)
            if (from == to) null else MemoryEdge(MemoryEdgeId("x$step-$k"), from, to, MemoryRelationKind.AssociatedWith, createdAtEpochMillis = step.toLong())
        }
        val queued = episodes.mapIndexed { i, ep -> MemoryQueueEntry(MemoryQueueId("q${ep.id.value}"), snapshot.queue.size + i + 1L, ep.id, createdAtEpochMillis = step.toLong()) }
        // A queue entry already held changes in place (INSERT OR REPLACE): its row is rewritten, and the tail read must still give the bank as it is.
        val changed = snapshot.queue.randomOrNull(random)?.takeIf { random.nextBoolean() }?.let { listOf(it.copy(status = MemoryQueueStatus.entries.random(random), attempt = it.attempt + 1)) }.orEmpty()
        val declined = if (random.nextInt(4) == 0) listOf("cluster-$step") else emptyList()
        return MemoryStoreMutation(episodes, sections, nodes, edges, queued + changed, declined)
    }

    @Test
    fun advancingAnEarlierReadEqualsReadingTheBankWholeOnRandomCommitSequences() = runBlocking {
        for (seed in 0 until 25) {
            val random = Random(seed)
            val (store, _) = open(file())
            var held = store.read()
            for (step in 0 until 12) {
                repeat(1 + random.nextInt(3)) { sub ->
                    val current = store.read()
                    assertTrue(store.commit(current.revision, mutation(random, step * 10 + sub, current)), "seed $seed step $step")
                }
                held = store.readSince(held)
                assertEquals(store.read(), held, "seed $seed step $step: the advanced read differs from a whole read")
            }
            store.close()
        }
    }

    @Test
    fun anUnchangedBankIsHandedBackAsItIsAndAChangedOneReadsOnlyTheNewRows() = runBlocking {
        val (store, driver) = open(file())
        assertTrue(store.commit(0, MemoryStoreMutation(nodesToAdd = (0 until 300).map { MemoryNode(MemoryNodeId("n$it"), MemoryNodeKind.Phrase, "m$it", createdAtEpochMillis = 1L) })))
        val first = store.read()
        assertSame(first, store.readSince(first), "nothing was written, so the read is the one held")
        driver.queries.clear()
        assertTrue(store.commit(first.revision, MemoryStoreMutation(nodesToAdd = listOf(MemoryNode(MemoryNodeId("fresh"), MemoryNodeKind.Phrase, "fresh", createdAtEpochMillis = 2L)))))
        val advanced = store.readSince(first)
        assertEquals(301, advanced.nodes.size)
        assertEquals(0, driver.wholeReads("memory_node"), "the memories were read whole to add one: ${driver.queries}")
        assertEquals(0, driver.wholeReads("memory_edge"))
        assertSame(first.nodes[7], advanced.nodes[7], "a record already held is shared, not decoded again")
        assertEquals(store.read(), advanced)
    }

    @Test
    fun theStoreKeepsNoDecodedCopyOfTheBank() = runBlocking {
        val (store, driver) = open(file())
        assertTrue(store.commit(0, MemoryStoreMutation(nodesToAdd = listOf(MemoryNode(MemoryNodeId("a"), MemoryNodeKind.Phrase, "a", createdAtEpochMillis = 1L)))))
        val before = driver.wholeReads("memory_node")
        val one = store.read()
        val two = store.read()
        assertEquals(before + 2, driver.wholeReads("memory_node"), "each read decodes the bank: the store holds none")
        assertEquals(one, two)
    }

    @Test
    fun aReadThatDoesNotStartAsTheBankDoesFallsBackToAWholeRead() = runBlocking {
        fun nodes(prefix: String, count: Int) = (0 until count).map { MemoryNode(MemoryNodeId("$prefix$it"), MemoryNodeKind.Phrase, "$prefix$it", createdAtEpochMillis = 1L) }
        val (store, _) = open(file())
        val (other, _) = open(file())
        assertTrue(store.commit(0, MemoryStoreMutation(nodesToAdd = nodes("n", 3))))
        assertTrue(store.commit(1, MemoryStoreMutation(nodesToAdd = nodes("m", 1))))
        assertTrue(other.commit(0, MemoryStoreMutation(nodesToAdd = nodes("o", 3))))
        // Behind in revision but its last memory is not where this bank's is: read whole, and equal to the bank.
        assertEquals(store.read(), store.readSince(other.read()))
        // Ahead in revision (the bank was replaced by an older one): the same.
        assertTrue(other.commit(1, MemoryStoreMutation(nodesToAdd = nodes("p", 1))))
        assertTrue(other.commit(2, MemoryStoreMutation(nodesToAdd = nodes("q", 1))))
        assertEquals(store.read(), store.readSince(other.read()))
    }
}

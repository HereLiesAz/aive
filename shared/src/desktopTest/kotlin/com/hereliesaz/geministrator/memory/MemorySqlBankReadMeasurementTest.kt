package com.hereliesaz.geministrator.memory

import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.hereliesaz.geministrator.memory.db.MemoryDatabase
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counts, on banks that really are SQLite databases, how many times each bank is decoded whole while a lineage is recalled and written to
 * (docs/architecture/BOUNDED_MEMORY.md): once, by the first read; a bank that changes afterwards is advanced by the rows added, never decoded
 * again; and the recall results equal those of the same banks held in memory.
 *
 * Set AIVE_MEASURE_OUT to a file to append the numbers to it.
 */
class MemorySqlBankReadMeasurementTest {
    private class CountingDriver(private val inner: SqlDriver) : SqlDriver by inner {
        val queries = java.util.concurrent.CopyOnWriteArrayList<String>()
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

        fun wholeNodeReads() = queries.count { "FROM memory_node ORDER BY rowid" in it }
        fun tailNodeReads() = queries.count { "FROM memory_node WHERE rowid >" in it }
    }

    private fun nodesOf(bank: String, from: Int, to: Int) = (from until to).map { j ->
        MemoryNode(
            MemoryNodeId("$bank-m$j"), MemoryNodeKind.Context,
            "topic $bank item$j alpha${j % 37} beta${(j * 7) % 53} gamma${(j * 13) % 101} shared${j % 11} note$bank$j",
            createdAtEpochMillis = 1_000L + j, metadata = mapOf(PRODUCED_BY_WORKFLOW to bank),
        )
    }

    private fun edgesOf(bank: String, from: Int, to: Int) = (from until to step 10).map { j ->
        MemoryEdge(MemoryEdgeId("$bank-e$j"), MemoryNodeId("$bank-m$j"), MemoryNodeId("$bank-m${j + 1}"), MemoryRelationKind.CondensedFrom, 1f, 1_000L + j)
    }

    private fun controller(stores: Map<String, MemoryStore>): MemoryLayerController = MemoryLayerController(
        banks = MemoryBanks.inMemory(stores), settingsStore = MemoryLayerSettingsStore(MapSettings()),
        engineProvider = object : MemoryEngineProvider {}, scope = CoroutineScope(Dispatchers.Unconfined),
        nowEpochMillis = { 1_000_000L }, pause = {}, secondStage = false,
        recallIndexBudget = RecallIndexBudget(Long.MAX_VALUE),
    )

    private fun checksum(hits: List<MemoryRecallHit>): List<Pair<String, Int>> = hits.map { it.node.id.value to it.score.toBits() }

    @Test
    fun eachSqlBankIsDecodedWholeOnceAndAdvancedByTheRowsAddedAfterwards() = runBlocking {
        val chain = (0 until CHAIN).map { "c$it" }
        val sql = chain.associateWith { id ->
            val file = File.createTempFile("aive-measure-$id", ".db").apply { deleteOnExit() }
            val driver = CountingDriver(JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties(), MemoryDatabase.Schema.synchronous()))
            SqlMemoryStore(driver, allowExternalReferences = true) to driver
        }
        val held = chain.associateWith { InMemoryMemoryStore(MemorySnapshot(nodes = nodesOf(it, 0, PER_BANK), edges = edgesOf(it, 0, PER_BANK)), allowExternalReferences = true) }
        chain.forEach { id -> assertTrue(sql.getValue(id).first.commit(0, MemoryStoreMutation(nodesToAdd = nodesOf(id, 0, PER_BANK), edgesToAdd = edgesOf(id, 0, PER_BANK)))) }

        val onDisk = controller(sql.mapValues { it.value.first })
        val inMemory = controller(held)
        listOf(onDisk, inMemory).forEach { c -> chain.forEachIndexed { i, id -> c.registerWorkflow(id, "p", if (i == 0) emptyList() else listOf(chain[i - 1])) } }

        var compared = 0
        repeat(2) {
            chain.forEach { workflow ->
                val expected = checksum(inMemory.recallFor(workflow, QUERY, MemoryResolution.Context, 10))
                assertEquals(expected, checksum(onDisk.recallFor(workflow, QUERY, MemoryResolution.Context, 10)), "recall over $workflow differs between disk and memory")
                compared += expected.size
            }
        }
        assertTrue(compared > 0, "the queries recalled nothing, so they prove nothing")
        val wholeAfterRecall = chain.associateWith { sql.getValue(it).second.wholeNodeReads() }
        chain.forEach { assertEquals(1, wholeAfterRecall.getValue(it), "$it was decoded whole ${wholeAfterRecall.getValue(it)} times by ${CHAIN * 2} recalls over its lineage") }

        // A write to the newest bank: the next recall advances its one decoded copy by the new rows.
        val last = chain.last()
        // Five memories that hold every word of the query, so the recall after the write has to find them.
        val fresh = (0 until 5).map { k ->
            MemoryNode(MemoryNodeId("$last-fresh$k"), MemoryNodeKind.Context, "topic alpha5 beta7 shared3 freshnote$k", createdAtEpochMillis = 5_000L + k, metadata = mapOf(PRODUCED_BY_WORKFLOW to last))
        }
        val revision = sql.getValue(last).first.revision()
        assertTrue(sql.getValue(last).first.commit(revision, MemoryStoreMutation(nodesToAdd = fresh)))
        assertTrue(held.getValue(last).commit(held.getValue(last).read().revision, MemoryStoreMutation(nodesToAdd = fresh)))
        val expected = checksum(inMemory.recallFor(last, QUERY, MemoryResolution.Context, 10))
        assertEquals(expected, checksum(onDisk.recallFor(last, QUERY, MemoryResolution.Context, 10)))
        assertTrue(expected.any { it.first.startsWith("$last-fresh") }, "the memories written after the first recall were not recalled")
        val driver = sql.getValue(last).second
        assertEquals(1, driver.wholeNodeReads(), "the newest bank was decoded whole again after one write")
        assertTrue(driver.tailNodeReads() >= 1, "the newest bank was not advanced by its new rows")
        // The older banks were not touched by that write.
        chain.dropLast(1).forEach { assertEquals(1, sql.getValue(it).second.wholeNodeReads(), "$it was decoded again by a write to a descendant") }
        // Every bank is held once, as one decoded copy.
        assertEquals((CHAIN * PER_BANK + 5).toLong(), onDisk.heldSnapshotMemories(), "the held snapshots are not one copy per bank")

        val text = buildString {
            appendLine("== sql banks: $CHAIN-bank chain, $PER_BANK memories each, ${CHAIN * 2} recalls, then 5 memories written to the newest bank")
            appendLine("(e) whole node reads per bank after the recalls: ${chain.map { wholeAfterRecall.getValue(it) }}; after the write: ${chain.map { sql.getValue(it).second.wholeNodeReads() }}; tail reads of the newest bank: ${driver.tailNodeReads()}")
            appendLine("    held bank snapshots: ${onDisk.heldSnapshotMemories()} memories (one copy per bank); recall results equal the same banks held in memory ($compared hits compared)")
        }
        println(text)
        System.getenv("AIVE_MEASURE_OUT")?.let { File(it).appendText(text + "\n") }
    }

    private companion object {
        const val CHAIN = 4
        const val PER_BANK = 200
        const val QUERY = "alpha5 beta7 shared3 topic"
    }
}

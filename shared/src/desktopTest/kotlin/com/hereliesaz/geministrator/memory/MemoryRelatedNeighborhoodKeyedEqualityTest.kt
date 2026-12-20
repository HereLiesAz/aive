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
import kotlin.test.assertTrue

/**
 * The neighbourhood of a packet is ranked over the memories that share one of its words (or are near it in meaning). Read by key, from the word index
 * (`memory_term`) and the superseding links, it must give exactly what the whole-bank pass gave ([relatedNeighborhood]): the same memories in the same
 * order, for random banks whose index words differ from their text words (tag aliases, metadata, stored keywords) and with and without similarity hits
 * (docs/architecture/BOUNDED_MEMORY.md).
 */
class MemoryRelatedNeighborhoodKeyedEqualityTest {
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

    private fun open(): Pair<SqlMemoryStore, CountingDriver> {
        val file = File.createTempFile("aive-related", ".db").apply { deleteOnExit() }
        val driver = CountingDriver(JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties(), MemoryDatabase.Schema.synchronous()))
        return SqlMemoryStore(driver, allowExternalReferences = true) to driver
    }

    private val vocabulary = listOf("kiln", "glaze", "bisque", "clay", "wheel", "firing", "cone", "shelf", "slip", "foot", "trim", "a", "x1", "well-known", "snake_case")
    private val kinds = MemoryNodeKind.entries.toList()

    private fun words(random: Random, count: Int) = (0 until count).joinToString(" ") { vocabulary[random.nextInt(vocabulary.size)] }

    private fun mutation(random: Random, step: Int, held: MemorySnapshot): MemoryStoreMutation {
        val episodes = (0 until 1 + random.nextInt(2)).map {
            MemoryEpisode(MemoryEpisodeId("e$step-$it"), "s$step-$it", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = step.toLong())
        }
        val heldEpisodes = held.episodes.map { it.id } + episodes.map { it.id }
        val nodes = (0 until 2 + random.nextInt(6)).map { j ->
            val kind = kinds[random.nextInt(kinds.size)]
            val metadata = buildMap {
                // Index words that are not text words: a tag's aliases and stored keywords, and other metadata.
                if (random.nextInt(3) == 0) put(TAG_ALIASES, words(random, 2))
                if (random.nextInt(3) == 0) put(TAG_KEYWORDS, MemoryTagKeywords.encode(listOf(vocabulary[random.nextInt(vocabulary.size)] to 0.6f)))
                if (random.nextInt(4) == 0) put("topic", words(random, 1))
            }
            MemoryNode(
                MemoryNodeId("n$step-$j"), kind, words(random, 1 + random.nextInt(5)) + " item$step$j",
                sourceEpisodeIds = (0 until random.nextInt(3)).map { heldEpisodes.random(random) }.toSet(),
                createdAtEpochMillis = random.nextLong(3), metadata = metadata,
            )
        }
        val older = held.nodes.filter { it.kind.isClerkMemory }
        val versions = if (older.isEmpty()) emptyList() else (0 until random.nextInt(3)).map { k ->
            MemoryNode(MemoryNodeId("v$step-$k"), MemoryNodeKind.Phrase, "v", createdAtEpochMillis = step.toLong())
        }
        val supersedes = versions.mapIndexed { k, version ->
            MemoryEdge(MemoryEdgeId("s$step-$k"), version.id, older.random(random).id, MemoryRelationKind.Supersedes, createdAtEpochMillis = step.toLong())
        }
        return MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = nodes + versions, edgesToAdd = supersedes)
    }

    @Test
    fun theKeyedNeighbourhoodEqualsTheWholeBankPassOnRandomBanksInTheDatabaseAndInMemory() = runBlocking {
        var nonEmpty = 0
        for (seed in 0 until 30) {
            val random = Random(seed)
            val (sql, _) = open()
            val memory = InMemoryMemoryStore(allowExternalReferences = true)
            for (step in 0 until 8) {
                val held = sql.read()
                val change = mutation(random, step, held)
                assertTrue(sql.commit(held.revision, change), "seed $seed step $step")
                assertTrue(memory.commit(memory.read().revision, change), "seed $seed step $step")
                val whole = sql.read()
                val clerk = whole.nodes.filter { it.kind.isClerkMemory }
                repeat(6) { round ->
                    val needleKinds = (0 until 1 + random.nextInt(2)).map { kinds[random.nextInt(kinds.size)] }
                    val needles = needleKinds.mapIndexed { i, kind -> MemoryWorkItem("needle$i", "node:${kind.name}", words(random, random.nextInt(5))) }
                    val episode = whole.episodes.random(random).id
                    val similarity = if (clerk.isEmpty() || random.nextBoolean()) emptyMap() else clerk.shuffled(random).take(random.nextInt(1, 4)).associate { it.id to random.nextInt(1, 10) / 10f }
                    val maxItems = 1 + random.nextInt(8)
                    val maxChars = if (random.nextInt(3) == 0) 40 else 4_000
                    val expected = whole.relatedNeighborhood(episode, needles, maxItems, maxChars, similarity = similarity)
                    assertEquals(expected, sql.relatedNeighborhoodKeyed(episode, needles, maxItems, maxChars, similarity = similarity), "seed $seed step $step round $round (database)")
                    assertEquals(expected, memory.relatedNeighborhoodKeyed(episode, needles, maxItems, maxChars, similarity = similarity), "seed $seed step $step round $round (memory)")
                    if (expected.isNotEmpty()) nonEmpty++
                }
            }
            sql.close()
        }
        assertTrue(nonEmpty > 200, "the generator produced too few neighbourhoods to prove anything ($nonEmpty)")
    }

    @Test
    fun aNeighbourhoodIsReadWithoutReadingTheBank() = runBlocking {
        val (store, driver) = open()
        val episode = MemoryEpisode(MemoryEpisodeId("only"), "s", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        val bulk = (0 until 400).map { MemoryNode(MemoryNodeId("bulk$it"), MemoryNodeKind.Phrase, "unrelated filler number$it", createdAtEpochMillis = 1L) }
        val related = (0 until 3).map { MemoryNode(MemoryNodeId("related$it"), MemoryNodeKind.Phrase, "the kiln glaze number$it", createdAtEpochMillis = 2L) }
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = listOf(episode), nodesToAdd = bulk + related)))
        driver.queries.clear()
        val found = store.relatedNeighborhoodKeyed(MemoryEpisodeId("elsewhere"), listOf(MemoryWorkItem("n", "node:Phrase", "kiln")), 8, 4_000)
        assertEquals(listOf("related0", "related1", "related2"), found.map { it.id })
        val whole = driver.queries.filter { "FROM memory_node ORDER BY rowid" in it || "FROM memory_edge ORDER BY rowid" in it }
        assertEquals(emptyList(), whole, "the bank was read whole for one packet's neighbourhood: ${driver.queries}")
        store.close()
    }
}

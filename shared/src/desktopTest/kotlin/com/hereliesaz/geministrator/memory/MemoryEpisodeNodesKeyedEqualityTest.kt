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
 * A stage that works on one episode reads that episode's memories by key (`memory_node_episode`) and the links that supersede them, never the
 * bank (docs/architecture/BOUNDED_MEMORY.md). The keyed read must give exactly what the whole-bank pass gave: [episodeNodesWhole].
 */
class MemoryEpisodeNodesKeyedEqualityTest {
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
        val file = File.createTempFile("aive-episodenodes", ".db").apply { deleteOnExit() }
        val driver = CountingDriver(JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties(), MemoryDatabase.Schema.synchronous()))
        return SqlMemoryStore(driver, allowExternalReferences = true) to driver
    }

    private val kindSets = listOf(
        setOf(MemoryNodeKind.Context),
        setOf(MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag),
        setOf(MemoryNodeKind.Phrase),
        setOf(MemoryNodeKind.Summary),
        MemoryNodeKind.CLERK_MEMORY_KINDS,
        MemoryNodeKind.entries.toSet(),
    )

    /**
     * A valid random commit: episodes, memories of every kind citing zero to three of the held episodes, and links among the held memories; a
     * `Supersedes` link comes from a new, short memory to an older one, so it is a legal rewrite.
     */
    private fun mutation(random: Random, step: Int, held: MemorySnapshot): MemoryStoreMutation {
        val episodes = (0 until 1 + random.nextInt(2)).map {
            MemoryEpisode(MemoryEpisodeId("e$step-$it"), "s$step-$it", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = step.toLong())
        }
        val heldEpisodes = (held.episodes.map { it.id } + episodes.map { it.id })
        val kinds = MemoryNodeKind.entries
        val nodes = (0 until 1 + random.nextInt(6)).map { j ->
            MemoryNode(
                MemoryNodeId("n$step-$j"), kinds.random(random), "memory $step $j " + "x".repeat(20),
                sourceEpisodeIds = (0 until random.nextInt(4)).map { heldEpisodes.random(random) }.toSet(),
                createdAtEpochMillis = random.nextLong(3),
            )
        }
        val older = held.nodes.filter { it.kind.isClerkMemory }
        val versions = if (older.isEmpty()) emptyList() else (0 until random.nextInt(3)).map { k ->
            MemoryNode(MemoryNodeId("v$step-$k"), MemoryNodeKind.Phrase, "v", createdAtEpochMillis = step.toLong())
        }
        val supersedes = versions.mapIndexed { k, version ->
            MemoryEdge(MemoryEdgeId("s$step-$k"), version.id, older.random(random).id, MemoryRelationKind.Supersedes, createdAtEpochMillis = step.toLong())
        }
        val heldNodes = held.nodes.map { it.id } + nodes.map { it.id }
        val others = if (heldNodes.size < 2) emptyList() else (0 until random.nextInt(3)).mapNotNull { k ->
            val from = heldNodes.random(random)
            val to = heldNodes.random(random)
            if (from == to) null else MemoryEdge(MemoryEdgeId("a$step-$k"), from, to, MemoryRelationKind.AssociatedWith, createdAtEpochMillis = step.toLong())
        }
        return MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = nodes + versions, edgesToAdd = supersedes + others)
    }

    @Test
    fun theKeyedReadEqualsTheWholeBankPassOnRandomBanksInTheDatabaseAndInMemory() = runBlocking {
        for (seed in 0 until 30) {
            val random = Random(seed)
            val (sql, _) = open()
            val memory = InMemoryMemoryStore(allowExternalReferences = true)
            for (step in 0 until 10) {
                val held = sql.read()
                val change = mutation(random, step, held)
                assertTrue(sql.commit(held.revision, change), "seed $seed step $step")
                assertTrue(memory.commit(memory.read().revision, change), "seed $seed step $step")
                val whole = sql.read()
                for (episode in whole.episodes) for (kinds in kindSets) {
                    val expected = whole.episodeNodesWhole(episode.id, kinds)
                    assertEquals(expected, sql.episodeNodes(episode.id, kinds), "seed $seed step $step ${episode.id.value} $kinds (database)")
                    assertEquals(expected, memory.episodeNodes(episode.id, kinds), "seed $seed step $step ${episode.id.value} $kinds (memory)")
                }
                assertEquals(emptyList(), sql.episodeNodes(MemoryEpisodeId("nobody"), kindSets.last()))
            }
            sql.close()
        }
    }

    @Test
    fun aMemoryOfSeveralEpisodesIsFoundFromEachAndASupersededOneFromNone() = runBlocking {
        val (store, _) = open()
        val episodes = listOf("a", "b").map { MemoryEpisode(MemoryEpisodeId(it), "s$it", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L) }
        val both = MemoryNode(MemoryNodeId("both"), MemoryNodeKind.Phrase, "both episodes said this long text", setOf(episodes[0].id, episodes[1].id), createdAtEpochMillis = 1L)
        val gone = MemoryNode(MemoryNodeId("gone"), MemoryNodeKind.Phrase, "this one is replaced by a shorter one", setOf(episodes[0].id), createdAtEpochMillis = 2L)
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = listOf(both, gone))))
        val shorter = MemoryNode(MemoryNodeId("shorter"), MemoryNodeKind.Phrase, "replaced", setOf(episodes[0].id), createdAtEpochMillis = 3L)
        val link = MemoryEdge(MemoryEdgeId("s"), shorter.id, gone.id, MemoryRelationKind.Supersedes, createdAtEpochMillis = 3L)
        assertTrue(store.commit(1, MemoryStoreMutation(nodesToAdd = listOf(shorter), edgesToAdd = listOf(link))))
        val phrases = setOf(MemoryNodeKind.Phrase)
        assertEquals(listOf("both", "shorter"), store.episodeNodes(episodes[0].id, phrases).map { it.id.value })
        assertEquals(listOf("both"), store.episodeNodes(episodes[1].id, phrases).map { it.id.value })
    }

    @Test
    fun aStageReadsTheEpisodesMemoriesWithoutReadingTheBank() = runBlocking {
        val (store, driver) = open()
        val episode = MemoryEpisode(MemoryEpisodeId("only"), "s", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        val bulk = (0 until 400).map { MemoryNode(MemoryNodeId("bulk$it"), MemoryNodeKind.Phrase, "bulk $it", createdAtEpochMillis = 1L) }
        val mine = (0 until 3).map { MemoryNode(MemoryNodeId("mine$it"), MemoryNodeKind.Phrase, "mine $it", setOf(episode.id), createdAtEpochMillis = 2L) }
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = listOf(episode), nodesToAdd = bulk + mine)))
        driver.queries.clear()
        assertEquals(listOf("mine0", "mine1", "mine2"), store.episodeNodes(episode.id, setOf(MemoryNodeKind.Phrase)).map { it.id.value })
        val whole = driver.queries.filter { "FROM memory_node ORDER BY rowid" in it || "FROM memory_edge ORDER BY rowid" in it }
        assertEquals(emptyList(), whole, "the bank was read whole for one episode's stage: ${driver.queries}")
    }

    @Test
    fun theShortTermViewAnswersFromTheOwnBankAloneAsItsSnapshotDoes() = runBlocking {
        val ancestor = InMemoryMemoryStore(allowExternalReferences = true)
        val ancestorEpisode = MemoryEpisode(MemoryEpisodeId("old"), "so", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L, workflowRunId = "parent")
        val parentNode = MemoryNode(MemoryNodeId("parentNode"), MemoryNodeKind.Phrase, "from the parent bank", setOf(ancestorEpisode.id), createdAtEpochMillis = 1L)
        assertTrue(ancestor.commit(0, MemoryStoreMutation(episodesToAdd = listOf(ancestorEpisode), nodesToAdd = listOf(parentNode))))
        val (own, _) = open()
        val lineage = LineageMemoryStore("child", own) { listOf(ancestor) }
        val view = ShortTermView(lineage)
        val episode = MemoryEpisode(MemoryEpisodeId("new"), "sn", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 2L)
        val child = MemoryNode(MemoryNodeId("childNode"), MemoryNodeKind.Phrase, "from the child bank", setOf(episode.id), createdAtEpochMillis = 2L)
        assertTrue(lineage.commit(0, MemoryStoreMutation(episodesToAdd = listOf(episode), nodesToAdd = listOf(child))))
        val phrases = setOf(MemoryNodeKind.Phrase)
        for (id in listOf(episode.id, ancestorEpisode.id)) {
            assertEquals(view.read().episodeNodesWhole(id, phrases), view.episodeNodes(id, phrases), id.value)
            assertEquals(lineage.read().episodeNodesWhole(id, phrases), lineage.episodeNodes(id, phrases), id.value)
        }
        assertEquals(emptyList(), view.episodeNodes(ancestorEpisode.id, phrases), "the short-term view never reads the ancestors")
    }
}

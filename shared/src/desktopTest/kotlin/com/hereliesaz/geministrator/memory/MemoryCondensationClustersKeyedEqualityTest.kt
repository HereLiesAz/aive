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
 * `condensationClusters` takes the largest similar component anywhere in the bank, so it is not windowed by episode; it is read by key instead
 * (the `SimilarTo`, `Supersedes`, `CondensedFrom` and `Diverges` link rows and the memories they touch). Its clusters must be exactly the
 * whole-bank pass's, in the same order (docs/architecture/BOUNDED_MEMORY.md).
 */
class MemoryCondensationClustersKeyedEqualityTest {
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
        val file = File.createTempFile("aive-clusters", ".db").apply { deleteOnExit() }
        val driver = CountingDriver(JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", Properties(), MemoryDatabase.Schema.synchronous()))
        return SqlMemoryStore(driver, allowExternalReferences = true) to driver
    }

    private val policy = MemoryConsolidationPolicy(
        minimumSimilarityWeight = 0.5f,
        maxSimilarPerKind = MemoryNodeKind.CLERK_MEMORY_KINDS.associateWith { 2 },
    )

    private val texts = listOf(
        "the build uses gradle 8 for the app module", "the build uses gradle 9 for the app module", "never skip the lint step before release",
        "the build uses gradle 8 for the shared module", "always run the lint step before release", "the keystore is rotated every quarter",
        "the keystore is not rotated every quarter", "deploy goes to the \"staging\" cluster first", "deploy goes to the \"prod\" cluster first",
    )

    /** One random bank: episodes of three projects, memories of three kinds from one to two episodes, similarity, folding and divergence links, then superseding ones. */
    private fun bank(random: Random): Pair<MemoryStoreMutation, MemoryStoreMutation> {
        val projects = listOf("p1", "p2", null)
        val episodes = (0 until 6).map {
            MemoryEpisode(MemoryEpisodeId("e$it"), "s$it", projectId = projects.random(random), userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = random.nextLong(5))
        }
        val kinds = listOf(MemoryNodeKind.Phrase, MemoryNodeKind.NounTag, MemoryNodeKind.Summary, MemoryNodeKind.Frame)
        val nodes = (0 until 36).map { i ->
            MemoryNode(
                MemoryNodeId("n$i"), kinds.random(random), texts.random(random) + " #$i",
                sourceEpisodeIds = if (random.nextInt(10) == 0) emptySet() else (0 until 1 + random.nextInt(2)).map { episodes.random(random).id }.toSet(),
                createdAtEpochMillis = random.nextLong(5),
            )
        }
        fun link(id: String, relation: MemoryRelationKind, weight: Float = 1f): MemoryEdge? {
            val from = nodes.random(random)
            val to = nodes.random(random)
            return if (from.id == to.id) null else MemoryEdge(MemoryEdgeId(id), from.id, to.id, relation, weight, createdAtEpochMillis = 1L)
        }
        // Similarity links join memories of one kind mostly, some across kinds (the pass drops those), with weights on both sides of the policy's minimum.
        val similar = (0 until 90).mapNotNull { k ->
            val first = nodes.random(random)
            val second = nodes.filter { it.kind == first.kind && it.id != first.id }.randomOrNull(random) ?: nodes.random(random)
            if (first.id == second.id) null
            else MemoryEdge(MemoryEdgeId("sim$k"), first.id, second.id, MemoryRelationKind.SimilarTo, random.nextFloat(), createdAtEpochMillis = 1L)
        }
        val folded = (0 until 4).mapNotNull { link("fold$it", MemoryRelationKind.CondensedFrom) }
        val diverging = (0 until 5).mapNotNull { link("div$it", MemoryRelationKind.Diverges) }
        val first = MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = nodes, edgesToAdd = similar + folded + diverging)
        // Superseding links are written in a second commit: their versions are already held, so no new-rewrite size rule applies.
        val replaced = (0 until 4).mapNotNull { link("sup$it", MemoryRelationKind.Supersedes) }
        return first to MemoryStoreMutation(edgesToAdd = replaced)
    }

    @Test
    fun theKeyedPassGivesTheWholeBankPassClustersInTheSameOrderOnRandomBanks() = runBlocking {
        var clusters = 0
        for (seed in 0 until 40) {
            val random = Random(seed)
            val (sql, _) = open()
            val memory = InMemoryMemoryStore(allowExternalReferences = true)
            val (first, second) = bank(random)
            for (store in listOf<MemoryStore>(sql, memory)) {
                assertTrue(store.commit(0, first), "seed $seed")
                assertTrue(store.commit(1, second), "seed $seed")
            }
            val whole = sql.read()
            val protectedSets = listOf(emptySet(), setOf(MemoryEpisodeId("e0"), MemoryEpisodeId("e3")))
            for (protectedIds in protectedSets) for (project in listOf("p1", "p2", null)) for (settles in listOf(false, true)) {
                val expected = whole.condensationClustersWhole(policy, protectedIds, project, settles).toList()
                clusters += expected.count { it.isNotEmpty() }
                val label = "seed $seed protected $protectedIds project $project settles $settles"
                assertEquals(expected, sql.condensationClusters(policy, protectedIds, project, settles).toList(), "$label (database)")
                assertEquals(expected, memory.condensationClusters(policy, protectedIds, project, settles).toList(), "$label (memory)")
            }
            sql.close()
        }
        assertTrue(clusters > 20, "the random banks must actually produce clusters to compare, got $clusters")
    }

    @Test
    fun theShortTermViewReadsOnlyTheOwnBanksLinks() = runBlocking {
        val random = Random(7)
        val (first, second) = bank(random)
        val (own, _) = open()
        val ancestor = InMemoryMemoryStore(allowExternalReferences = true)
        // The ancestor holds a similar group of its own that the own bank's pass must not see (its snapshot is the own bank alone).
        val foreign = (0 until 4).map { MemoryNode(MemoryNodeId("old$it"), MemoryNodeKind.Phrase, "old bank memory $it", setOf(MemoryEpisodeId("oldE")), createdAtEpochMillis = 1L) }
        val oldEpisode = MemoryEpisode(MemoryEpisodeId("oldE"), "so", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L, workflowRunId = "parent")
        val oldLinks = foreign.zipWithNext { a, b -> MemoryEdge(MemoryEdgeId("${a.id.value}-${b.id.value}"), a.id, b.id, MemoryRelationKind.SimilarTo, 0.9f, createdAtEpochMillis = 1L) }
        assertTrue(ancestor.commit(0, MemoryStoreMutation(episodesToAdd = listOf(oldEpisode), nodesToAdd = foreign, edgesToAdd = oldLinks)))
        val lineage = LineageMemoryStore("child", own) { listOf(ancestor) }
        val view = ShortTermView(lineage)
        assertTrue(lineage.commit(0, first.copy(episodesToAdd = first.episodesToAdd.map { it.copy(workflowRunId = "child") })))
        assertTrue(lineage.commit(1, second))
        for (project in listOf("p1", "p2", null)) {
            assertEquals(
                view.read().condensationClustersWhole(policy, emptySet(), project, false).toList(),
                view.condensationClusters(policy, emptySet(), project, false).toList(),
                "short-term view, project $project",
            )
            assertEquals(
                lineage.read().condensationClustersWhole(policy, emptySet(), project, false).toList(),
                lineage.condensationClusters(policy, emptySet(), project, false).toList(),
                "lineage view, project $project",
            )
        }
    }

    @Test
    fun thePassReadsLinkRowsAndTheMemoriesTheyJoinNotTheBank() = runBlocking {
        val (store, driver) = open()
        val episode = MemoryEpisode(MemoryEpisodeId("e"), "s", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        val bulk = (0 until 500).map { MemoryNode(MemoryNodeId("bulk$it"), MemoryNodeKind.Phrase, "bulk $it", setOf(episode.id), createdAtEpochMillis = 1L) }
        val group = (0 until 4).map { MemoryNode(MemoryNodeId("g$it"), MemoryNodeKind.Phrase, "group memory $it", setOf(episode.id), createdAtEpochMillis = 1L) }
        val links = group.zipWithNext { a, b -> MemoryEdge(MemoryEdgeId("l${a.id.value}"), a.id, b.id, MemoryRelationKind.SimilarTo, 0.9f, createdAtEpochMillis = 1L) }
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = listOf(episode), nodesToAdd = bulk + group, edgesToAdd = links)))
        driver.queries.clear()
        val clusters = store.condensationClusters(policy).toList()
        assertEquals(1, clusters.size, "one similar group of four, trimmed to the batch size")
        assertEquals(policy.condensationBatchSize, clusters.single().size)
        val reads = driver.queries.toList()
        assertEquals(store.read().condensationClustersWhole(policy).toList(), clusters)
        val whole = reads.filter { "FROM memory_node ORDER BY rowid" in it || "FROM memory_edge ORDER BY rowid" in it || "FROM memory_episode ORDER BY rowid" in it }
        assertEquals(emptyList(), whole, "the bank was read whole for the clusters: $reads")
    }
}

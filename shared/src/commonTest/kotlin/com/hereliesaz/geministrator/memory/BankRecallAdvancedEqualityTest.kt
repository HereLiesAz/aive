package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * A bank's recall index advanced by the rows added since ([BankRecall.advanced]) answers exactly as one built whole from the grown bank
 * (docs/architecture/BOUNDED_MEMORY.md): the maps, the supersession set and every BM25 statistic and posting, over randomised banks grown in
 * several steps. The earlier index is left unchanged for the views that still read it.
 */
class BankRecallAdvancedEqualityTest {
    private val vocabulary = listOf("kiln", "glaze", "bisque", "clay", "wheel", "firing", "cone", "shelf", "slip", "foot", "alpha", "beta")
    private val kinds = listOf(
        MemoryNodeKind.Context, MemoryNodeKind.Context, MemoryNodeKind.NounTag, MemoryNodeKind.Phrase, MemoryNodeKind.Summary, MemoryNodeKind.Frame,
    )

    private fun grown(random: Random, from: MemorySnapshot, step: Int): MemorySnapshot {
        val episode = MemoryEpisode(
            MemoryEpisodeId("ep$step"), "session$step", projectId = "p", workflowRunId = "w", roleId = null, userPrompt = "prompt $step",
            chunks = emptyList(), createdAtEpochMillis = 1_000L + step, occurredAtEpochMillis = null,
        )
        val added = (0 until 3 + random.nextInt(8)).map { j ->
            val words = (0 until 2 + random.nextInt(4)).joinToString(" ") { vocabulary[random.nextInt(vocabulary.size)] }
            val kind = kinds[random.nextInt(kinds.size)]
            MemoryNode(
                MemoryNodeId("n$step-$j"), kind, "$words w$step$j", sourceEpisodeIds = setOf(episode.id), createdAtEpochMillis = 100L * step + j,
                metadata = if (kind == MemoryNodeKind.NounTag) mapOf(TAG_ALIASES to vocabulary[random.nextInt(vocabulary.size)]) else emptyMap(),
            )
        }
        val all = from.nodes + added
        val edges = (0 until 2 + random.nextInt(4)).mapNotNull { e ->
            val a = all[random.nextInt(all.size)]
            val b = all[random.nextInt(all.size)]
            if (a.id == b.id) return@mapNotNull null
            val relation = if (random.nextBoolean()) MemoryRelationKind.Supersedes else MemoryRelationKind.SimilarTo
            MemoryEdge(MemoryEdgeId("e$step-$e"), a.id, b.id, relation, 0.5f, 100L * step + e)
        }
        return from.copy(
            revision = from.revision + 1, episodes = from.episodes + episode, nodes = all, edges = from.edges + edges,
        )
    }

    private fun assertSameIndex(expected: BankRecall, actual: BankRecall) {
        assertEquals(expected.nodesById, actual.nodesById)
        assertEquals(expected.episodesById, actual.episodesById)
        assertEquals(expected.supersededTo, actual.supersededTo)
        assertEquals(expected.revision, actual.revision)
        val e = expected.bm25
        val a = actual.bm25
        assertEquals(e.documentCount, a.documentCount)
        assertEquals(e.textTotal, a.textTotal)
        assertEquals(e.aliasTotal, a.aliasTotal)
        assertEquals(e.metaTotal, a.metaTotal)
        (vocabulary + listOf("w10", "absent")).forEach { term ->
            assertEquals(e.postingIds(term), a.postingIds(term), "postings of $term")
            assertEquals(e.idf(term), a.idf(term), "idf of $term")
        }
        val weights = vocabulary.take(5).associateWith { 1.0 }
        expected.nodesById.keys.forEach { id ->
            assertEquals(e.score(id, weights), a.score(id, weights), "score of ${id.value}")
            assertEquals(e.fields(id)?.text, a.fields(id)?.text)
        }
    }

    @Test
    fun advancedEqualsBuiltWholeAcrossManySteps() = runTest {
        repeat(25) { seed ->
            val random = Random(seed)
            var snapshot = grown(random, MemorySnapshot(), 0)
            var held = BankRecall.build(snapshot, "bank")
            repeat(6) { step ->
                val before = held
                val beforeCount = before.bm25.documentCount
                snapshot = grown(random, snapshot, step + 1)
                val advanced = assertNotNull(held.advanced(snapshot))
                assertSameIndex(BankRecall.build(snapshot, "bank"), advanced)
                // The index it grew from still describes the earlier revision.
                assertEquals(beforeCount, before.bm25.documentCount)
                held = advanced
            }
        }
    }

    @Test
    fun anUnchangedBankIsItsOwnIndexAndAReplacedOneIsNotAdvanced() = runTest {
        val random = Random(7)
        val snapshot = grown(random, grown(random, MemorySnapshot(), 0), 1)
        val held = BankRecall.build(snapshot, "bank")
        assertSame(held, held.advanced(snapshot))
        // A bank that no longer starts with the same memories (a restore) is built whole, never advanced over different rows.
        val restored = snapshot.copy(nodes = snapshot.nodes.reversed() + snapshot.nodes.first().copy(id = MemoryNodeId("extra")))
        assertNull(held.advanced(restored))
    }
}

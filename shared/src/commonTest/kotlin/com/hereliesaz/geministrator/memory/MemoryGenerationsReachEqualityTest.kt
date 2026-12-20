package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The generations reach bounds only what a tool holds in RAM (docs/architecture/BOUNDED_MEMORY.md). On random lineages of two to six banks (memories that
 * share words, links within a bank, supersession reaching into older banks), a tool that holds only the nearest N banks answers every recall exactly as a tool
 * that holds them all: free-text hits and scores (lexical and by meaning, the older banks' vectors read from the store and scored exactly), tag recall, expand
 * and word frequencies. And what it holds under the budget never covers a bank beyond the reach.
 */
class MemoryGenerationsReachEqualityTest {
    private val vocabulary = listOf(
        "kiln", "glaze", "bisque", "clay", "wheel", "firing", "temperature", "cone", "shelf", "slip", "foot", "trim", "ledger", "lantern", "harbor", "violin",
    )

    private fun bank(random: Random, index: Int, earlier: List<MemorySnapshot>): MemorySnapshot {
        val prefix = "b$index"
        val priorClerk = earlier.flatMap { it.nodes }.filter { it.kind.isClerkMemory }
        val nodes = (0 until 10 + random.nextInt(10)).map { j ->
            val words = (0 until 2 + random.nextInt(4)).joinToString(" ") { vocabulary[random.nextInt(vocabulary.size)] }
            MemoryNode(
                MemoryNodeId("$prefix-n$j"), MemoryNodeKind.Context, "$words item$prefix$j",
                salience = random.nextInt(1, 10) / 10f, confidence = random.nextInt(1, 10) / 10f,
                createdAtEpochMillis = 100L * index + j, validFromEpochMillis = 100L * index + j,
            )
        }
        val own = nodes.filter { it.kind.isClerkMemory }
        val edges = ArrayList<MemoryEdge>()
        fun edge(id: String, from: MemoryNode, to: MemoryNode, relation: MemoryRelationKind) {
            if (from.id != to.id) edges += MemoryEdge(MemoryEdgeId("$prefix-$id"), from.id, to.id, relation, random.nextInt(1, 11) / 10f, 100L * index + random.nextInt(40))
        }
        for (k in 0 until 12) edge("a$k", own.random(random), own.random(random), MemoryRelationKind.AssociatedWith)
        // Supersession: of the bank's own memories and of an older bank's, so a memory is superseded by a link in a nearer bank.
        for (k in 0 until 3) edge("s$k", own.random(random), own.random(random), MemoryRelationKind.Supersedes)
        if (priorClerk.isNotEmpty()) for (k in 0 until 2 + random.nextInt(3)) edge("sx$k", own.random(random), priorClerk.random(random), MemoryRelationKind.Supersedes)
        val pairs = edges.filter { it.relation == MemoryRelationKind.AssociatedWith }.map { e ->
            MemoryNode(MemoryPairSummaries.idFor(e.id), MemoryNodeKind.PairSummary, "pair ${e.id.value}", createdAtEpochMillis = e.createdAtEpochMillis, metadata = mapOf(PAIR_OF to e.id.value))
        }
        return MemorySnapshot(revision = 5L + index, nodes = nodes + pairs, edges = edges)
    }

    /** A lineage view of the chain's newest bank over its own stores: its own vectors are saved in its own bank, as the app's are. */
    private fun view(chain: List<MemorySnapshot>, budget: RecallIndexBudget?, reach: Int): GraphMemoryTool {
        val stores = chain.map { InMemoryMemoryStore(it, allowExternalReferences = true, vectors = InMemoryVectorStore()) }
        val last = chain.size - 1
        val lineage = LineageMemoryStore("w$last", stores[last]) { (last - 1 downTo 0).map { stores[it] } }
        return GraphMemoryTool(lineage, embedder = BuiltInTextEmbedder(), nowEpochMillis = { 9_000L }, indexBudget = budget, generationsReach = reach)
    }

    @Test
    fun aGenerationsReachChangesNothingRecallReturnsOnRandomLineages() = runTest {
        var hitsCompared = 0
        for (seed in 0 until 30) {
            val random = Random(seed)
            val depth = 2 + random.nextInt(5)
            val chain = ArrayList<MemorySnapshot>()
            repeat(depth) { chain += bank(random, it, chain.toList()) }
            val unlimited = view(chain, RecallIndexBudget(Long.MAX_VALUE), 0)
            for (reach in 1..depth) {
                val budget = RecallIndexBudget(Long.MAX_VALUE)
                val limited = view(chain, budget, reach)
                val queryRandom = Random(seed * 31 + reach)
                repeat(6) {
                    val text = (0 until 1 + queryRandom.nextInt(3)).joinToString(" ") { vocabulary[queryRandom.nextInt(vocabulary.size)] }
                    val query = MemoryQuery(text, MemoryResolution.entries[queryRandom.nextInt(MemoryResolution.entries.size)], maxResults = 3 + queryRandom.nextInt(8))
                    val expected = unlimited.grip(query)
                    // Twice: the second recall finds the nearest banks held and builds the farther ones again.
                    repeat(2) { assertEquals(expected.hits, limited.grip(query).hits, "seed $seed reach $reach query $query") }
                    hitsCompared += expected.hits.size
                }
                val tags = MemoryTagQuery(listOf(vocabulary[queryRandom.nextInt(vocabulary.size)], vocabulary[queryRandom.nextInt(vocabulary.size)]), MemoryResolution.Tag, 6)
                assertEquals(unlimited.grip(tags).hits, limited.grip(tags).hits, "seed $seed reach $reach tags")
                val start = chain.flatMap { it.nodes }.filter { it.kind.isClerkMemory }.random(queryRandom)
                assertEquals(unlimited.expand(start.id, MemoryResolution.Phrase, 8), limited.expand(start.id, MemoryResolution.Phrase, 8), "seed $seed reach $reach expand")
                vocabulary.forEach { word -> assertEquals(unlimited.termFrequency(word), limited.termFrequency(word), "seed $seed reach $reach frequency $word") }
                // What is held covers the nearest banks only (newest first), however many banks recall read.
                val nearest = chain.takeLast(reach).sumOf { it.nodes.size.toLong() }
                assertTrue(budget.heldMemories() <= nearest, "seed $seed reach $reach: held ${budget.heldMemories()} memories, the nearest $reach banks hold $nearest")
            }
        }
        assertTrue(hitsCompared > 300, "the generator produced too few hits to prove anything ($hitsCompared)")
    }

    @Test
    fun aNegativeReachIsRefused() {
        assertFailsWith<IllegalArgumentException> { GraphMemoryTool(InMemoryMemoryStore(), generationsReach = -1) }
    }
}

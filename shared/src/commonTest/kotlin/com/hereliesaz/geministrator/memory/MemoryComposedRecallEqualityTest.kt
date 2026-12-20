package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Recall over a lineage is composed at query time from one index per physical bank (docs/architecture/BOUNDED_MEMORY.md). This proves the
 * composition equals one index over the merged lineage: on randomised multi-bank lineages (memories of every kind, links of every relation,
 * supersession and divergence across banks, hub groups, deliberations, summary trees, pair summaries, copies of one record in two banks), every
 * view of the chain (a workflow at each depth) returns exactly the merged reference's hits, scores included, for free-text, tag and expand recall,
 * scoped and as-of queries (composed from the banks' own links, never a merged lineage), and word frequencies, while each bank is indexed once
 * however many views read it.
 */
class MemoryComposedRecallEqualityTest {
    private val vocabulary = listOf(
        "kiln", "glaze", "bisque", "clay", "wheel", "firing", "temperature", "cone", "shelf", "slip", "foot", "trim", "alpha", "beta", "gamma", "delta",
    )
    private val clerkKinds = listOf(
        MemoryNodeKind.Context, MemoryNodeKind.Context, MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag,
        MemoryNodeKind.Phrase, MemoryNodeKind.Summary, MemoryNodeKind.Category,
    )
    private val pairRelations = setOf(
        MemoryRelationKind.SimilarTo, MemoryRelationKind.AssociatedWith, MemoryRelationKind.Diverges, MemoryRelationKind.CondensedFrom,
    )

    /** One bank of a chain: [index] 0 is the oldest ancestor. Records may cite any earlier bank's. */
    private fun bank(random: Random, index: Int, earlier: List<MemorySnapshot>): MemorySnapshot {
        val prefix = "b$index"
        val episodes = (0 until 2).map { e ->
            MemoryEpisode(
                MemoryEpisodeId("$prefix-ep$e"), "session-$prefix-$e", projectId = if (random.nextBoolean()) "p1" else "p2",
                workflowRunId = "w$index", roleId = if (random.nextBoolean()) "r1" else null, userPrompt = "prompt $prefix $e",
                chunks = emptyList(), createdAtEpochMillis = 1_000L * index + e, occurredAtEpochMillis = if (random.nextInt(3) == 0) 500L * index else null,
            )
        }
        val sections = episodes.flatMap { ep -> (0 until 2).map { s -> MemorySection(MemorySectionId("${ep.id.value}-s$s"), ep.id, emptySet(), s, "section $s") } }
        val priorNodes = earlier.flatMap { it.nodes }
        val nodes = ArrayList<MemoryNode>()
        val count = 14 + random.nextInt(14)
        for (j in 0 until count) {
            val kind = clerkKinds[random.nextInt(clerkKinds.size)]
            val words = (0 until 2 + random.nextInt(4)).joinToString(" ") { vocabulary[random.nextInt(vocabulary.size)] }
            val metadata = buildMap {
                if (kind == MemoryNodeKind.NounTag || kind == MemoryNodeKind.VerbTag) {
                    if (random.nextBoolean()) put(TAG_ALIASES, "${vocabulary[random.nextInt(vocabulary.size)]} | ${vocabulary[random.nextInt(vocabulary.size)]}")
                    if (random.nextBoolean()) put(TAG_KEYWORDS, MemoryTagKeywords.encode(listOf(vocabulary[random.nextInt(vocabulary.size)] to 0.6f, "${vocabulary[random.nextInt(vocabulary.size)]} ${vocabulary[random.nextInt(vocabulary.size)]}" to 0.4f)))
                }
                if (random.nextInt(4) == 0) put("topic", vocabulary[random.nextInt(vocabulary.size)])
            }
            nodes += MemoryNode(
                MemoryNodeId("$prefix-n$j"), kind, "$words item$prefix$j",
                sourceEpisodeIds = if (random.nextInt(5) == 0) emptySet() else setOf(episodes[random.nextInt(episodes.size)].id),
                sourceSectionIds = if (random.nextInt(3) == 0) setOf(sections[random.nextInt(sections.size)].id) else emptySet(),
                salience = random.nextInt(1, 10) / 10f, confidence = random.nextInt(1, 10) / 10f,
                createdAtEpochMillis = 100L * index + j + random.nextInt(3), metadata = metadata,
                validFromEpochMillis = 100L * index + j,
            )
        }
        // A deliberation and a frame: records that are never recalled themselves.
        nodes += MemoryNode(MemoryNodeId("$prefix-delib"), MemoryNodeKind.Deliberation, "deliberation ${vocabulary[random.nextInt(vocabulary.size)]} $prefix", createdAtEpochMillis = 100L * index + 50)
        nodes += MemoryNode(MemoryNodeId("$prefix-frame"), MemoryNodeKind.Frame, "frame $prefix", createdAtEpochMillis = 100L * index + 51)
        // Summary trees: one root and two leaves per episode; a leaf covers a section (which may be cited by a memory of any bank).
        val outlineEdges = ArrayList<MemoryEdge>()
        episodes.forEach { ep ->
            val root = MemorySummaryTree.rootId(ep.id)
            nodes += MemoryNode(root, MemoryNodeKind.Outline, "root of ${ep.id.value}", sourceEpisodeIds = setOf(ep.id), createdAtEpochMillis = 100L * index + 60)
            (0 until 2).forEach { s ->
                val leafId = MemoryNodeId("${ep.id.value}-leaf$s")
                nodes += MemoryNode(
                    leafId, MemoryNodeKind.Outline, "leaf $s of ${ep.id.value}", sourceEpisodeIds = setOf(ep.id),
                    sourceSectionIds = setOf(MemorySectionId("${ep.id.value}-s$s")), createdAtEpochMillis = 100L * index + 61 + s, metadata = mapOf(OUTLINE_LEAF to "true"),
                )
                outlineEdges += MemoryEdge(MemoryEdgeId("$prefix-o-${ep.id.value}-$s"), root, leafId, MemoryRelationKind.Outlines, 1f, 100L * index + 62)
            }
        }
        // A record also held by an earlier bank (an import into a descendant): the first bank's copy is the one the lineage reads.
        if (priorNodes.isNotEmpty() && random.nextInt(3) == 0) nodes += priorNodes.filter { it.kind == MemoryNodeKind.Context }.randomOrNull(random)?.let { listOf(it) }.orEmpty()

        val reachable = (priorNodes + nodes).filter { it.kind != MemoryNodeKind.Outline && it.kind != MemoryNodeKind.PairSummary }
        val clerk = reachable.filter { it.kind.isClerkMemory }
        val edges = ArrayList<MemoryEdge>(outlineEdges)
        val traversable = listOf(
            MemoryRelationKind.AssociatedWith, MemoryRelationKind.AssociatedWith, MemoryRelationKind.SimilarTo, MemoryRelationKind.CondensedFrom,
            MemoryRelationKind.Indexes, MemoryRelationKind.Composes, MemoryRelationKind.Categorizes, MemoryRelationKind.Summarizes,
        )
        fun pick(list: List<MemoryNode>) = list[random.nextInt(list.size)]
        fun edge(id: String, from: MemoryNode, to: MemoryNode, relation: MemoryRelationKind, metadata: Map<String, String> = emptyMap()): MemoryEdge? =
            if (from.id == to.id) null else MemoryEdge(
                MemoryEdgeId("$prefix-$id"), from.id, to.id, relation, random.nextInt(1, 11) / 10f, 100L * index + random.nextInt(40), metadata,
            )
        for (k in 0 until 30 + random.nextInt(20)) {
            val relation = traversable[random.nextInt(traversable.size)]
            val meta = when (random.nextInt(8)) {
                0 -> mapOf("basis" to "lexical:VerbLemma", "featureKind" to "VerbLemma")
                1 -> mapOf("basis" to "scope:run", EDGE_GROUP to "g${random.nextInt(3)}")
                2 -> mapOf("basis" to "temporal:hour", EDGE_GROUP to "t${random.nextInt(3)}")
                3 -> mapOf("basis" to "lexical:NounLemma", EDGE_GROUP to "n${random.nextInt(2)}")
                else -> emptyMap()
            }
            edge("e$k", pick(clerk), pick(clerk), relation, meta)?.let(edges::add)
        }
        // Supersession, within the bank and into earlier banks; a divergence; deliberations; recalls.
        for (k in 0 until 3 + random.nextInt(4)) edge("sup$k", pick(clerk), pick(clerk), MemoryRelationKind.Supersedes, emptyMap())?.let(edges::add)
        for (k in 0 until 2 + random.nextInt(3)) edge("div$k", pick(clerk), pick(clerk), MemoryRelationKind.Diverges)?.let(edges::add)
        val deliberations = (priorNodes + nodes).filter { it.kind == MemoryNodeKind.Deliberation }
        for (k in 0 until 2 + random.nextInt(3)) edge("del$k", pick(deliberations), pick(clerk), MemoryRelationKind.Deliberates)?.let(edges::add)
        for (k in 0 until 3) edge("rec$k", pick(clerk), pick(clerk), MemoryRelationKind.Recalled)?.let(edges::add)
        // A link held by two banks: the first bank's copy counts, the second's does not.
        val priorEdges = earlier.flatMap { it.edges }.filter { it.relation == MemoryRelationKind.AssociatedWith }
        if (priorEdges.isNotEmpty() && random.nextInt(3) == 0) edges += priorEdges.random(random)
        // Every link that carries a pair summary has one, so recall writes nothing.
        val allNodes = (priorNodes + nodes).associateBy { it.id }
        val pairNodes = edges.filter { it.relation in pairRelations }.filter { allNodes[it.from]?.kind !in setOf(MemoryNodeKind.Outline, MemoryNodeKind.PairSummary) && allNodes[it.to]?.kind !in setOf(MemoryNodeKind.Outline, MemoryNodeKind.PairSummary) }
            .map { e -> MemoryNode(MemoryPairSummaries.idFor(e.id), MemoryNodeKind.PairSummary, "pair ${e.id.value}", createdAtEpochMillis = e.createdAtEpochMillis, metadata = mapOf(PAIR_OF to e.id.value)) }
        return MemorySnapshot(revision = 5L + index, episodes = episodes, sections = sections, nodes = nodes + pairNodes, edges = edges)
    }

    private fun merged(parts: List<MemorySnapshot>): MemorySnapshot = MemorySnapshot(
        revision = parts.first().revision,
        episodes = parts.flatMap { it.episodes }.distinctBy { it.id },
        sections = parts.flatMap { it.sections }.distinctBy { it.id },
        nodes = parts.flatMap { it.nodes }.distinctBy { it.id },
        edges = parts.flatMap { it.edges }.distinctBy { it.id },
    )

    private fun queries(random: Random): List<MemoryQuery> = (0 until 8).map {
        val text = (0 until 1 + random.nextInt(3)).joinToString(" ") { vocabulary[random.nextInt(vocabulary.size)] }
        val resolution = MemoryResolution.entries[random.nextInt(MemoryResolution.entries.size)]
        MemoryQuery(
            text, resolution, maxResults = 3 + random.nextInt(8),
            projectId = if (random.nextInt(4) == 0) "p1" else null,
            workflowRunId = if (random.nextInt(4) == 0) "w1" else null,
            roleId = if (random.nextInt(5) == 0) "r1" else null,
        )
    }

    @Test
    fun composedRecallEqualsOneIndexOverTheMergedLineageOnRandomLineages() = runTest {
        var hitsCompared = 0
        for (seed in 0 until 40) {
            val random = Random(seed)
            val depth = 1 + random.nextInt(5)
            val chain = ArrayList<MemorySnapshot>()
            repeat(depth) { chain += bank(random, it, chain.toList()) }
            val stores = chain.map { InMemoryMemoryStore(it, allowExternalReferences = true) }
            val budget = RecallIndexBudget(Long.MAX_VALUE)
            var builds = 0
            MemoryIndexProbe.onBuild = { snapshot, _ -> if (chain.any { it === snapshot }) builds++ }
            try {
                // One tool per workflow of the chain (workflow i reads banks i, i-1, ..., 0), all sharing the budget, as the app's layers do.
                for (view in 0 until depth) {
                    val lineageParts = chain.subList(0, view + 1).reversed()
                    val composed = GraphMemoryTool(
                        LineageMemoryStore("w$view", stores[view]) { (view - 1 downTo 0).map { stores[it] } },
                        nowEpochMillis = { 9_000L }, indexBudget = budget,
                    )
                    val reference = GraphMemoryTool(InMemoryMemoryStore(merged(lineageParts), allowExternalReferences = true), nowEpochMillis = { 9_000L })
                    val queryRandom = Random(seed * 31 + view)
                    for (query in queries(queryRandom)) {
                        val expected = reference.grip(query)
                        val actual = composed.grip(query)
                        assertEquals(expected.hits, actual.hits, "seed $seed view $view query $query")
                        hitsCompared += expected.hits.size
                    }
                    // Tag recall, as the cue cloud asks for it.
                    val tags = MemoryTagQuery(listOf(vocabulary[queryRandom.nextInt(vocabulary.size)], vocabulary[queryRandom.nextInt(vocabulary.size)]), MemoryResolution.Tag, 6)
                    assertEquals(reference.grip(tags).hits, composed.grip(tags).hits, "seed $seed view $view tags")
                    // As of a time, composed from the banks' own indexes and links (no merged copy of the lineage): before everything, while the chain was
                    // being written, after supersession, and after it all.
                    listOf(0L, 100L * view + 10, 100L * view + 60, 100_000L).forEach { at ->
                        val asOf = MemoryQuery(vocabulary[queryRandom.nextInt(vocabulary.size)], MemoryResolution.Context, 8, validAtEpochMillis = at)
                        assertEquals(reference.grip(asOf).hits, composed.grip(asOf).hits, "seed $seed view $view as of $at")
                    }
                    // Expand from a memory.
                    val start = lineageParts.flatMap { it.nodes }.filter { it.kind.isClerkMemory }.random(queryRandom)
                    MemoryResolution.entries.forEach { resolution ->
                        assertEquals(reference.expand(start.id, resolution, 8), composed.expand(start.id, resolution, 8), "seed $seed view $view expand $resolution")
                    }
                    // Word frequencies, as the common-word filter reads them.
                    vocabulary.forEach { word -> assertEquals(reference.termFrequency(word), composed.termFrequency(word), "seed $seed view $view frequency $word") }
                }
                assertEquals(depth, builds, "seed $seed: each physical bank is indexed once however many views read it")
            } finally {
                MemoryIndexProbe.onBuild = null
            }
        }
        assertTrue(hitsCompared > 500, "the generator produced too few hits to prove anything ($hitsCompared)")
    }
}

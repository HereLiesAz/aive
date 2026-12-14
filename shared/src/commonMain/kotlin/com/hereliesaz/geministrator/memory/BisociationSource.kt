package com.hereliesaz.geministrator.memory

import com.hereliesaz.otherwise.BisociativeGraph
import com.hereliesaz.otherwise.ConceptNode
import com.hereliesaz.otherwise.NodeRole

/*
 * Bisociation over the memory layer (docs/Bisociation.md): pairs of memories that have never been linked, yet share a hub.
 *
 * The memory graph is read, never written. A Summary or Phrase is a concept; a Category (the broader subject tag) is the
 * mechanism it hangs from, so two concepts under one Category with no link between them are a structural gap. The episode a
 * memory came from is its domain: a pair is "remote" when its two memories come from different episodes. Vectors are used only when the caller supplies
 * genuine ones; without them the ranking is structure alone. No pair is a claim that an analogy is valid: it is a prompt to
 * look for one.
 */

/** One unlinked pair: the memory the search started from, a remote memory, the hubs they share, and why it ranked. */
data class BisociationPair(
    val anchor: MemoryNode,
    val remote: MemoryNode,
    val bridges: List<MemoryNode>,
    val novelty: Double,
    /** Cosine distance when the caller supplied compatible vectors; null otherwise (never invented). */
    val semanticDistance: Double?,
)

object BisociationSource {
    /** The most memories read into one graph (highest salience first), so a large memory cannot make planning slow. */
    const val MAX_CONCEPTS = 400
    const val DEFAULT_PAIRS = 3
    private const val LINE_CHARS = 110

    private val conceptKinds = setOf(MemoryNodeKind.Summary, MemoryNodeKind.Phrase)

    private class Built(val graph: BisociativeGraph, val nodes: Map<String, MemoryNode>)

    private fun build(snapshot: MemorySnapshot, embed: ((String) -> List<Double>?)?): Built {
        val covered = snapshot.edges.filter { it.relation == MemoryRelationKind.Supersedes }.map { it.to.value }.toSet()
        val concepts = snapshot.nodes
            .filter { it.kind in conceptKinds && it.id.value !in covered }
            .sortedWith(compareByDescending<MemoryNode> { it.salience }.thenBy { it.id.value })
            .take(MAX_CONCEPTS)
        val byId = snapshot.nodes.associateBy { it.id.value }
        val graph = BisociativeGraph()
        val kept = LinkedHashMap<String, MemoryNode>()
        for (node in concepts) {
            val domain = node.sourceEpisodeIds.minOfOrNull { it.value }
            val vector = embed?.invoke(node.text)?.takeIf { v -> v.isNotEmpty() && v.all { it.isFinite() } }
            graph.addNode(ConceptNode(node.id.value, NodeRole.CONCEPT, domain, vector))
            kept[node.id.value] = node
        }
        val categoryOf = mutableMapOf<String, MutableSet<String>>()
        for (edge in snapshot.edges) {
            if (edge.relation == MemoryRelationKind.Categorizes && byId[edge.from.value]?.kind == MemoryNodeKind.Category && edge.to.value in kept) {
                categoryOf.getOrPut(edge.to.value) { linkedSetOf() }.add(edge.from.value)
            }
        }
        // A phrase hangs from the categories of the summaries that summarise it.
        for (edge in snapshot.edges) {
            if (edge.relation == MemoryRelationKind.Summarizes && edge.from.value in kept && edge.to.value in kept) {
                categoryOf[edge.from.value]?.let { categoryOf.getOrPut(edge.to.value) { linkedSetOf() }.addAll(it) }
            }
        }
        for ((conceptId, categories) in categoryOf) for (categoryId in categories) {
            val category = byId.getValue(categoryId)
            graph.addNode(ConceptNode(categoryId, NodeRole.MECHANISM_BRIDGE))
            if (categoryId !in kept) kept[categoryId] = category
            graph.linkMechanism(conceptId, categoryId)
        }
        // Anything the memory already links is observed, so it is never offered as a gap.
        val observed = setOf(MemoryRelationKind.SimilarTo, MemoryRelationKind.AssociatedWith, MemoryRelationKind.Summarizes)
        for (edge in snapshot.edges) {
            if (edge.relation in observed && edge.weight > 0f && edge.from.value in kept && edge.to.value in kept &&
                kept.getValue(edge.from.value).kind in conceptKinds && kept.getValue(edge.to.value).kind in conceptKinds
            ) graph.addEdge(edge.from.value, edge.to.value, edge.weight.toDouble())
        }
        return Built(graph, kept)
    }

    /**
     * The unlinked pairs that start at [seed], most surprising first. Empty when the seed is not a concept in the memory
     * or nothing shares a hub with it. [embed] may return a vector for a memory's text, or null; leave it out for structure alone.
     */
    fun pairsFor(
        snapshot: MemorySnapshot,
        seed: MemoryNodeId,
        topK: Int = DEFAULT_PAIRS,
        embed: ((String) -> List<Double>?)? = null,
    ): List<BisociationPair> {
        val built = build(snapshot, embed)
        val anchor = built.nodes[seed.value]?.takeIf { it.kind in conceptKinds } ?: return emptyList()
        return built.graph.findStructuralGaps(seed.value, topK = topK).mapNotNull { gap ->
            val remote = built.nodes[gap.nodeB.id] ?: return@mapNotNull null
            BisociationPair(anchor, remote, gap.sharedBridges.mapNotNull(built.nodes::get), gap.noveltyScore, gap.semanticDistance)
        }
    }

    /** The memory that shares the most words with [goal] (ties: more salient, then by id), or null when none shares any. */
    fun seedFor(snapshot: MemorySnapshot, goal: String): MemoryNode? {
        val wanted = words(goal)
        if (wanted.isEmpty()) return null
        return snapshot.nodes.asSequence().filter { it.kind in conceptKinds }
            .map { it to words(it.text).count { w -> w in wanted } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<MemoryNode, Int>> { it.second }.thenByDescending { it.first.salience }.thenBy { it.first.id.value })
            .firstOrNull()?.first
    }

    /**
     * Pairs for [goal], as one plain line each for a planner: `anchor × remote via hub`. Memory text is data, so it is stripped of
     * markup and control characters and cut short. Empty when the goal matches no memory or no pair exists.
     */
    fun candidatesFor(snapshot: MemorySnapshot, goal: String, topK: Int = DEFAULT_PAIRS, embed: ((String) -> List<Double>?)? = null): List<String> {
        val seed = seedFor(snapshot, goal) ?: return emptyList()
        return pairsFor(snapshot, seed.id, topK, embed).map { pair ->
            val via = pair.bridges.firstOrNull()?.let { " via " + clean(it.text) }.orEmpty()
            clean(pair.anchor.text) + " × " + clean(pair.remote.text) + via
        }
    }

    private fun words(text: String): Set<String> =
        text.lowercase().split(BISOCIATION_WORD_BREAK).filter { it.length > 3 }.toSet()

    private fun clean(text: String): String =
        text.filter { !it.isISOControl() && it !in "`*_#<>[]|" }.replace(BISOCIATION_WHITESPACE, " ").trim().take(LINE_CHARS)
}

/** Compiled once: these are called for every memory and every word of a large bank, and a regex built per call was most of the time. */
private val BISOCIATION_WORD_BREAK = Regex("[^a-z0-9']+")
private val BISOCIATION_WHITESPACE = Regex("\\s+")

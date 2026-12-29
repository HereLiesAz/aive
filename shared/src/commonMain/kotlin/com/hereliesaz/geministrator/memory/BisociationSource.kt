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
    const val DEFAULT_PAIRS = 3

    private val conceptKinds = setOf(MemoryNodeKind.Summary, MemoryNodeKind.Phrase)

    private class Built(val graph: BisociativeGraph, val nodes: Map<String, MemoryNode>)

    /** The graph around [seed]: it and every memory that shares a hub with it. Nothing else can pair with it, so nothing else is read in. */
    private fun build(snapshot: MemorySnapshot, seed: String, embed: ((String) -> List<Double>?)?): Built {
        val concepts = snapshot.nodes.filter { it.kind in conceptKinds }.associateBy { it.id.value }
        val categories = snapshot.nodes.filter { it.kind == MemoryNodeKind.Category }.associateBy { it.id.value }
        val categoryOf = mutableMapOf<String, MutableSet<String>>()
        for (edge in snapshot.edges) {
            if (edge.relation == MemoryRelationKind.Categorizes && edge.from.value in categories && edge.to.value in concepts) {
                categoryOf.getOrPut(edge.to.value) { linkedSetOf() }.add(edge.from.value)
            }
        }
        // A phrase hangs from the categories of the summaries made of the same part of the chat.
        val categoriesOfSection = mutableMapOf<MemorySectionId, MutableSet<String>>()
        for (summary in concepts.values) {
            if (summary.kind != MemoryNodeKind.Summary) continue
            val own = categoryOf[summary.id.value] ?: continue
            summary.sourceSectionIds.forEach { categoriesOfSection.getOrPut(it) { linkedSetOf() }.addAll(own) }
        }
        for (phrase in concepts.values) {
            if (phrase.kind != MemoryNodeKind.Phrase) continue
            val shared = phrase.sourceSectionIds.flatMap { categoriesOfSection[it].orEmpty() }
            if (shared.isNotEmpty()) categoryOf.getOrPut(phrase.id.value) { linkedSetOf() }.addAll(shared)
        }
        val hubs = categoryOf[seed].orEmpty()
        val graph = BisociativeGraph()
        val kept = LinkedHashMap<String, MemoryNode>()
        for ((id, node) in concepts) {
            if (id != seed && categoryOf[id].orEmpty().none { it in hubs }) continue
            val domain = node.sourceEpisodeIds.minOfOrNull { it.value }
            val vector = embed?.invoke(node.text)?.takeIf { v -> v.isNotEmpty() && v.all { it.isFinite() } }
            graph.addNode(ConceptNode(id, NodeRole.CONCEPT, domain, vector))
            kept[id] = node
        }
        for (conceptId in kept.keys.toList()) for (categoryId in categoryOf[conceptId].orEmpty()) {
            graph.addNode(ConceptNode(categoryId, NodeRole.MECHANISM_BRIDGE))
            kept[categoryId] = categories.getValue(categoryId)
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
        val built = build(snapshot, seed.value, embed)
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
     * Pairs for [goal], as one line each for a planner: `anchor × remote via hub`, each memory in its own whole words with its line
     * breaks as spaces. Empty when the goal matches no memory or no pair exists.
     */
    fun candidatesFor(snapshot: MemorySnapshot, goal: String, topK: Int = DEFAULT_PAIRS, embed: ((String) -> List<Double>?)? = null): List<String> {
        val seed = seedFor(snapshot, goal) ?: return emptyList()
        return pairsFor(snapshot, seed.id, topK, embed).map { pair ->
            val via = pair.bridges.firstOrNull()?.let { " via " + oneLine(it.text) }.orEmpty()
            oneLine(pair.anchor.text) + " × " + oneLine(pair.remote.text) + via
        }
    }

    private fun words(text: String): Set<String> =
        text.lowercase().split(BISOCIATION_WORD_BREAK).filter { it.length > 3 }.toSet()

    private fun oneLine(text: String): String =
        text.map { if (it.isISOControl()) ' ' else it }.joinToString("").replace(BISOCIATION_WHITESPACE, " ").trim()
}

/** Compiled once: these are called for every memory and every word of a large bank, and a regex built per call was most of the time. */
private val BISOCIATION_WORD_BREAK = Regex("[^a-z0-9']+")
private val BISOCIATION_WHITESPACE = Regex("\\s+")

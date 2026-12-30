package com.hereliesaz.geministrator.memory

import com.hereliesaz.otherwise.BisociativeGraph
import com.hereliesaz.otherwise.ConceptNode
import com.hereliesaz.otherwise.NodeRole

/*
 * Bisociation over the memory layer (docs/Bisociation.md): pairs of memories that have never been linked, yet share a hub.
 *
 * The memory graph is read, never written, and by key: a bank stays on disk and only the memories around the seed are read. A Summary or Phrase is a concept; a Category (the broader subject tag) is the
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

    /** Anything the memory already links by one of these is observed, so it is never offered as a gap. */
    private val observed = setOf(MemoryRelationKind.SimilarTo, MemoryRelationKind.AssociatedWith, MemoryRelationKind.Summarizes)

    private class Built(val graph: BisociativeGraph, val nodes: Map<String, MemoryNode>)

    /**
     * What [build] needs of [store]: [seed], the categories it hangs from, every memory under those, and the links among them. Nothing else can
     * pair with it, so nothing else is read.
     */
    private suspend fun around(store: MemoryStore, seed: MemoryNode): MemorySnapshot {
        val beside = if (seed.kind != MemoryNodeKind.Phrase) emptyList() else seed.sourceEpisodeIds.flatMap { episode ->
            store.nodesInEpisode(episode, setOf(MemoryNodeKind.Summary)).filter { it sharesAPartWith seed.sourceSectionIds }
        }
        val above = (beside.map { it.id } + seed.id).distinct()
        val hubs = store.edgesOfRelationTouching(MemoryRelationKind.Categorizes, above).filter { it.to in above }.map { it.from }.distinct()
        if (hubs.isEmpty()) return MemorySnapshot(nodes = listOf(seed))
        val categorized = store.edgesOfRelationTouching(MemoryRelationKind.Categorizes, hubs).filter { it.from in hubs }
        val kept = LinkedHashMap<MemoryNodeId, MemoryNode>()
        fun keep(nodes: List<MemoryNode>) = nodes.forEach { kept.putIfAbsent(it.id, it) }
        keep(listOf(seed))
        keep(store.nodesByIds(categorized.map { it.to }.distinct()))
        val under = kept.values.filter { it.kind == MemoryNodeKind.Summary }
        val parts = under.flatMapTo(hashSetOf()) { it.sourceSectionIds }
        for (episode in under.flatMap { it.sourceEpisodeIds }.distinct()) {
            keep(store.nodesInEpisode(episode, setOf(MemoryNodeKind.Phrase)).filter { it sharesAPartWith parts })
        }
        val links = observed.flatMap { store.edgesOfRelationTouching(it, kept.keys) }.filter { it.from in kept && it.to in kept }
        // In a set order, so pairs that rank the same come out the same way every time.
        return MemorySnapshot(nodes = store.nodesByIds(hubs) + kept.values.sortedBy { it.id.value }, edges = categorized + links)
    }

    private infix fun MemoryNode.sharesAPartWith(sections: Set<MemorySectionId>): Boolean = sourceSectionIds.any { it in sections }

    /** The graph of [snapshot] around [seed]: it and every memory that shares a hub with it. */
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
    suspend fun pairsFor(
        store: MemoryStore,
        seed: MemoryNodeId,
        topK: Int = DEFAULT_PAIRS,
        embed: ((String) -> List<Double>?)? = null,
    ): List<BisociationPair> {
        val anchor = store.nodesByIds(listOf(seed)).singleOrNull()?.takeIf { it.kind in conceptKinds } ?: return emptyList()
        val built = build(around(store, anchor), seed.value, embed)
        return built.graph.findStructuralGaps(seed.value, topK = topK).mapNotNull { gap ->
            val remote = built.nodes[gap.nodeB.id] ?: return@mapNotNull null
            BisociationPair(anchor, remote, gap.sharedBridges.mapNotNull(built.nodes::get), gap.noveltyScore, gap.semanticDistance)
        }
    }

    /** The memory that shares the most words with [goal] (ties: more salient, then by id), or null when none shares any. */
    suspend fun seedFor(store: MemoryStore, goal: String): MemoryNode? {
        val wanted = words(goal)
        if (wanted.isEmpty()) return null
        // Every memory that holds one of the words, from the bank's word index, which cuts words where [memoryQueryTerms] does.
        val held = store.relatedCandidates(wanted.flatMapTo(linkedSetOf()) { memoryQueryTerms(it) }, emptyList())
        // That index has no words for a script written without spaces and parts words at vowel signs: there the memories are read, a page at a time.
        val candidates = if (!MemoryWords.mayMissIndex(goal)) held else held + readByPage(store, wanted)
        return candidates.asSequence().distinctBy { it.id }.filter { it.kind in conceptKinds }
            .map { it to words(it.text).count { w -> w in wanted } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<MemoryNode, Int>> { it.second }.thenByDescending { it.first.salience }.thenBy { it.first.id.value })
            .firstOrNull()?.first
    }

    /**
     * Pairs for [goal], as one line each for a planner: `anchor × remote via hub`, each memory in its own whole words with its line
     * breaks as spaces. Empty when the goal matches no memory or no pair exists.
     */
    suspend fun candidatesFor(store: MemoryStore, goal: String, topK: Int = DEFAULT_PAIRS, embed: ((String) -> List<Double>?)? = null): List<String> {
        val seed = seedFor(store, goal) ?: return emptyList()
        return pairsFor(store, seed.id, topK, embed).map { pair ->
            val via = pair.bridges.firstOrNull()?.let { " via " + oneLine(it.text) }.orEmpty()
            oneLine(pair.anchor.text) + " × " + oneLine(pair.remote.text) + via
        }
    }

    /** The memories that hold a word of [wanted]; no more than a page is held besides them. */
    private suspend fun readByPage(store: MemoryStore, wanted: Set<String>): List<MemoryNode> {
        val out = mutableListOf<MemoryNode>()
        var offset = 0
        while (true) {
            val page = store.recentClerkNodes(BISOCIATION_PAGE, offset)
            page.filterTo(out) { it.kind in conceptKinds && words(it.text).any { word -> word in wanted } }
            if (page.size < BISOCIATION_PAGE) return out
            offset += page.size
        }
    }

    private fun words(text: String): Set<String> =
        MemoryWords.of(text.lowercase(), BISOCIATION_WORD).filter { it.piece || it.text.length > 3 }.mapTo(linkedSetOf()) { it.text }

    private fun oneLine(text: String): String =
        text.map { if (it.isISOControl()) ' ' else it }.joinToString("").replace(BISOCIATION_WHITESPACE, " ").trim()
}

/** Compiled once: these are called for every memory and every word of a large bank, and a regex built per call was most of the time. */
private val BISOCIATION_WORD = Regex("[\\p{L}\\p{M}\\p{N}']+")
private const val BISOCIATION_PAGE = 1_000
private val BISOCIATION_WHITESPACE = Regex("\\s+")

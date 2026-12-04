package com.hereliesaz.creativity

import kotlin.math.sqrt

/** Functional roles constrain associations independently of lexical similarity. */
enum class NodeRole { DOMAIN_VEHICLE, PROBLEM_TENSION, RHETORICAL_DEVICE, MECHANISM_BRIDGE, CONCEPT }

/** Optional vectors must come from the same genuine embedding model and dimension. */
data class ConceptNode(
    val id: String,
    val role: NodeRole = NodeRole.CONCEPT,
    val domain: String? = null,
    val embedding: List<Double>? = null
)

/** A candidate with independently inspectable novelty and coherence evidence.
 * A missing semantic distance is unknown, never a fabricated embedding or similarity.
 */
data class StructuralGap(
    val nodeA: ConceptNode,
    val nodeB: ConceptNode,
    val noveltyScore: Double,
    val observedCooccurrence: Double,
    val sharedBridges: List<String>,
    val semanticDistance: Double?,
    val crossDomain: Boolean
)

/** Undirected typed concept graph. Observed co-occurrence and curated mechanism edges
 * remain separate; frequency does not itself establish a semantic relation.
 * Instances are mutable and intended to be owned by a single caller/thread.
 */
class BisociativeGraph {
    private val nodes = linkedMapOf<String, ConceptNode>()
    private val observed = mutableMapOf<Pair<String, String>, Double>()
    private val mechanisms = mutableMapOf<String, MutableSet<String>>()

    /** Insert or replace metadata without discarding existing edges. */
    fun addNode(node: ConceptNode) {
        require(node.id.isNotBlank()) { "Blank concept" }
        require(node.embedding == null || (node.embedding.isNotEmpty() && node.embedding.all { it.isFinite() })) {
            "Embedding must contain finite values"
        }
        nodes[node.id] = node.copy(embedding = node.embedding?.toList())
    }

    private fun key(a: String, b: String) = if (a <= b) a to b else b to a

    /** Increment evidence of a pair's observed use. A self-pair is ignored. */
    fun addEdge(source: String, target: String, weightDelta: Double = 1.0) {
        require(source.isNotBlank() && target.isNotBlank() && weightDelta.isFinite() && weightDelta > 0)
        if (source == target) return
        if (source !in nodes) addNode(ConceptNode(source))
        if (target !in nodes) addNode(ConceptNode(target))
        val pair = key(source, target)
        val weight = (observed[pair] ?: 0.0) + weightDelta
        require(weight.isFinite())
        observed[pair] = weight
    }

    /** Explicitly assert a concept's relationship to a typed structural mechanism. */
    fun linkMechanism(concept: String, bridge: String) {
        require(concept != bridge && concept in nodes && nodes[bridge]?.role == NodeRole.MECHANISM_BRIDGE)
        mechanisms.getOrPut(concept) { linkedSetOf() }.add(bridge)
    }

    /** Ingest local prose using an injectable tokenizer and a bounded sliding window.
     * This records co-occurrence only, not a causal claim or an embedding.
     */
    fun ingestText(
        text: String,
        windowSize: Int = 4,
        tokenize: (String) -> List<String> = { value ->
            value.lowercase().split(Regex("[^a-z0-9']+")).filter { it.length > 2 && it !in STOP }
        }
    ) {
        require(windowSize in 2..64)
        val tokens = tokenize(text).filter { it.isNotBlank() }
        for (token in tokens) if (token !in nodes) addNode(ConceptNode(token))
        if (tokens.isEmpty()) return
        val width = minOf(windowSize, tokens.size)
        for (start in 0..tokens.size - width) {
            val window = tokens.subList(start, start + width).distinct()
            for (i in window.indices) for (j in i + 1 until window.size) addEdge(window[i], window[j])
        }
    }

    /** Return current immutable node values. */
    fun concepts(): List<ConceptNode> = nodes.values.toList()

    /** Deterministic weighted label propagation over observed edges.
     * Isolated nodes retain distinct labels; this is not Louvain optimization.
     */
    fun detectCommunities(iterations: Int = 15): Map<String, String> {
        require(iterations >= 0)
        val labels = nodes.keys.associateWith { it }.toMutableMap()
        val adjacency = nodes.keys.associateWith { mutableListOf<Pair<String, Double>>() }
        for ((pair, weight) in observed) {
            adjacency.getValue(pair.first).add(pair.second to weight)
            adjacency.getValue(pair.second).add(pair.first to weight)
        }
        repeat(iterations) {
            var changed = false
            for (id in nodes.keys.sorted()) {
                val scores = mutableMapOf<String, Double>()
                for ((neighbor, weight) in adjacency.getValue(id)) {
                    val label = labels.getValue(neighbor)
                    scores[label] = (scores[label] ?: 0.0) + weight
                }
                if (scores.isEmpty()) continue
                val best = scores.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key }).first().key
                if (labels[id] != best) { labels[id] = best; changed = true }
            }
            if (!changed) return labels.toMap()
        }
        return labels.toMap()
    }

    /** Rank constrained structural gaps from a specified anchor.
     * Default excludes directly observed pairs and requires a shared typed mechanism.
     * Set maxCooccurrence to allow rare observed pairs; set requireBridge=false for
     * exploratory corpus gaps (shared neighbors alone are not causal evidence).
     * Cross-domain filtering applies when both domains are known.
     */
    fun findStructuralGaps(
        sourceId: String,
        targetRole: NodeRole? = null,
        topK: Int = 10,
        maxCooccurrence: Double = 0.0,
        requireBridge: Boolean = true,
        requireCrossDomain: Boolean = true
    ): List<StructuralGap> {
        require(topK >= 0 && maxCooccurrence >= 0 && !maxCooccurrence.isNaN())
        val source = nodes[sourceId] ?: return emptyList()
        val sourceBridges = mechanisms[sourceId].orEmpty()
        val communities = detectCommunities()
        return nodes.values.asSequence().filter { candidate ->
            candidate.id != sourceId && candidate.role != NodeRole.MECHANISM_BRIDGE &&
                (targetRole == null || candidate.role == targetRole)
        }.mapNotNull { candidate ->
            val knownDomains = source.domain != null && candidate.domain != null
            val crossDomain = knownDomains && source.domain != candidate.domain
            if (requireCrossDomain && knownDomains && !crossDomain) return@mapNotNull null
            val frequency = observed[key(sourceId, candidate.id)] ?: 0.0
            if (frequency > maxCooccurrence) return@mapNotNull null
            val shared = sourceBridges.intersect(mechanisms[candidate.id].orEmpty()).sorted()
            if (requireBridge && shared.isEmpty()) return@mapNotNull null
            val distance = cosineDistance(source.embedding, candidate.embedding)
            val separate = if (knownDomains) crossDomain else communities[sourceId] != communities[candidate.id]
            // Rarity is observed evidence, not a calibrated probability. Structural support
            // is bounded so generic mechanisms cannot overwhelm the novelty objective.
            val novelty = 1.0 / (1.0 + frequency) + (if (separate) 0.5 else 0.0) +
                (distance ?: 0.0) * 0.5 + minOf(shared.size, 3) * 0.1
            StructuralGap(source, candidate, novelty, frequency, shared, distance, crossDomain)
        }.sortedWith(compareByDescending<StructuralGap> { it.noveltyScore }.thenBy { it.nodeB.id }).take(topK).toList()
    }

    /** Export the current graph for Gephi/Cytoscape, including both edge kinds. */
    fun exportToGexf(): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><gexf xmlns=\"http://www.gexf.net/1.2draft\" version=\"1.2\"><graph mode=\"static\" defaultedgetype=\"undirected\"><nodes>")
        for ((id, node) in nodes) append("<node id=\""+xml(id)+"\" label=\""+xml(id+" ["+node.role.name+"]")+"\"/>")
        append("</nodes><edges>")
        var index = 0
        for ((pair, weight) in observed) append("<edge id=\""+index+++"\" source=\""+xml(pair.first)+"\" target=\""+xml(pair.second)+"\" label=\"cooccurrence\" weight=\""+weight+"\"/>")
        for ((concept, bridges) in mechanisms) for (bridge in bridges) append("<edge id=\""+index+++"\" source=\""+xml(concept)+"\" target=\""+xml(bridge)+"\" label=\"mechanism\" weight=\"1\"/>")
        append("</edges></graph></gexf>")
    }

    private fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    private companion object {
        val STOP = "the and for from with that this those these was were are been being have had has but not all any what when where why how which who would could should can may might will than then once after before while only there".split(" ").toSet()
    }
}

/** Cosine distance in [0,2] for real compatible vectors; null for absent, mismatched or zero vectors.
 * Scaling before accumulation avoids overflow from large but finite coordinates.
 */
fun cosineDistance(a: List<Double>?, b: List<Double>?): Double? {
    if (a == null || b == null || a.isEmpty() || a.size != b.size || a.any { !it.isFinite() } || b.any { !it.isFinite() }) return null
    val scaleA = a.maxOf { kotlin.math.abs(it) }
    val scaleB = b.maxOf { kotlin.math.abs(it) }
    if (scaleA == 0.0 || scaleB == 0.0) return null
    var dot = 0.0; var aa = 0.0; var bb = 0.0
    for (i in a.indices) {
        val x = a[i] / scaleA; val y = b[i] / scaleB
        dot += x * y; aa += x * x; bb += y * y
    }
    return 1.0 - (dot / sqrt(aa * bb)).coerceIn(-1.0, 1.0)
}

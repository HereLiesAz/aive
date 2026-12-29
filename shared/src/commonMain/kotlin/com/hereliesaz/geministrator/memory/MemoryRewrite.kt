package com.hereliesaz.geministrator.memory

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor

/**
 * How long a summary may be: the outline tree's summaries ([MemorySummaryTree]) and pair summaries ([MemoryPairSummaries]).
 * What consolidation writes is no longer than its longest member; that is the native core's.
 *
 * A text records its original size and its life position n, how many summaries deep it is. Its room is a logistic curve from the original
 * size down to a floor:
 *
 *     f(n)      = (σ((n − m)/s) − σ(−m/s)) / (1 − σ(−m/s))      so f(0) = 0
 *     floor     = φ × original
 *     budget(n) = floor + (original − floor) × (1 − f(n))
 *
 * with σ the logistic function, L = [MEMORY_LIFESPAN_PASSES], m = [MEMORY_MIDPOINT_FRACTION] × L,
 * s = [MEMORY_STEEPNESS_PASSES] and φ = [MEMORY_FLOOR_FRACTION].
 *
 * Several texts summarized together are folded pairwise in order of arrival, each by its weight w:
 *
 *     original' = (w_a × size_a + w_b × size_b) / (w_a + w_b)
 *     n'        = (w_a × n_a + w_b × n_b) / (w_a + w_b)
 *     limit     = max(floor', min(budget'(n' + 1), size_largest − 1))
 *
 * A text's weight is `w = confidence × (1 − (1 − salience) × (1 − strength))`, `strength` being its associative strength
 * (accumulateAssociationEvidence over its SimilarTo and AssociatedWith edges). It sets how large a text's share is, never whether it has one.
 */
const val MEMORY_LIFESPAN_PASSES: Int = 10

/** Where the steepest loss falls, as a fraction of the lifespan (beyond the midpoint). */
const val MEMORY_MIDPOINT_FRACTION: Double = 0.6

/** Logistic scale, in passes: smaller is a steeper drop. */
const val MEMORY_STEEPNESS_PASSES: Double = 1.0

/** The floor (recognisable gist) as a fraction of the original size. */
const val MEMORY_FLOOR_FRACTION: Double = 0.2

/** Metadata of a summary: its (effective) original size in characters. */
const val MEMORY_ORIGINAL_SIZE: String = "originalSize"

/** Metadata of a summary: its life position (0: the text itself). */
const val MEMORY_REWRITE_PASS: String = "rewritePass"

/** A memory's place on its curve: current size, original size, life position. */
data class MemorySizeState(val size: Int, val original: Int, val pass: Double, val weight: Double = 1.0)

fun memoryFloor(original: Int): Int = ceil(MEMORY_FLOOR_FRACTION * original).toInt()

/** The size budget at life position [pass] for a memory of [original] characters. */
fun memorySizeBudget(original: Int, pass: Double): Int {
    val floorSize = memoryFloor(original)
    val m = MEMORY_MIDPOINT_FRACTION * MEMORY_LIFESPAN_PASSES
    fun sigma(x: Double) = 1.0 / (1.0 + exp(-x))
    val s0 = sigma(-m / MEMORY_STEEPNESS_PASSES)
    val f = ((sigma((pass - m) / MEMORY_STEEPNESS_PASSES) - s0) / (1 - s0)).coerceIn(0.0, 1.0)
    return floorSize + floor((original - floorSize) * (1 - f)).toInt()
}

/** The curve state of a rewrite of [contributors]: its (effective) original size and life position. */
fun memoryRewriteState(contributors: Collection<MemorySizeState>): Pair<Int, Double> {
    require(contributors.isNotEmpty())
    if (contributors.size == 1) return contributors.single().let { it.original to it.pass + 1 }
    var size = contributors.first().size.toDouble()
    var pass = contributors.first().pass
    var weight = contributors.first().weight
    contributors.drop(1).forEach { next ->
        val total = weight + next.weight
        size = (weight * size + next.weight * next.size) / total
        pass = (weight * pass + next.weight * next.pass) / total
        weight = total
    }
    return floor(size).toInt() to pass + 1
}

/**
 * The longest a rewrite of [contributors] (in order of arrival; the first is the current summary)
 * may be (see [MEMORY_LIFESPAN_PASSES]).
 */
fun memoryRewriteLimit(contributors: List<MemorySizeState>): Int {
    if (contributors.isEmpty()) return Int.MAX_VALUE
    val (original, pass) = memoryRewriteState(contributors)
    val floorSize = memoryFloor(original)
    val previous = contributors.maxOf { it.size }
    if (previous <= floorSize) return previous
    return maxOf(floorSize, minOf(memorySizeBudget(original, pass), previous - 1))
}

/** Keeps a contributor with zero salience, strength or confidence from vanishing from the average. */
private const val MIN_CONTRIBUTOR_WEIGHT = 1e-3

internal fun MemoryNode.sizeState(weight: Double = 1.0): MemorySizeState = MemorySizeState(
    text.length,
    metadata[MEMORY_ORIGINAL_SIZE]?.toIntOrNull() ?: text.length,
    metadata[MEMORY_REWRITE_PASS]?.toDoubleOrNull() ?: 0.0,
    weight,
)

/**
 * Existing measures joined by the complementary rule: salience with associative strength, scaled by
 * confidence (see [MEMORY_LIFESPAN_PASSES]). Floored so no contributor vanishes from an average.
 */
internal fun memoryContributorWeight(salience: Double, confidence: Double, strength: Double): Double =
    (confidence * memoryJoin(salience, strength)).coerceAtLeast(MIN_CONTRIBUTOR_WEIGHT)

/** The complementary rule used to join two 0..1 measures: 1 − (1 − a)(1 − b). */
internal fun memoryJoin(a: Double, b: Double): Double = 1 - (1 - a.coerceIn(0.0, 1.0)) * (1 - b.coerceIn(0.0, 1.0))

/**
 * The associative-evidence edges touching each memory, in edge order. Worked out once for a snapshot, it replaces a scan of every edge per
 * memory: a pass that writes many pair summaries did that scan twice per summary over a bank of hundreds of thousands of edges.
 */
internal fun MemorySnapshot.evidenceByNode(): Map<MemoryNodeId, List<MemoryEdge>> {
    val byNode = HashMap<MemoryNodeId, MutableList<MemoryEdge>>()
    for (edge in edges) {
        if (!edge.relation.isAssociativeEvidence()) continue
        byNode.getOrPut(edge.from) { ArrayList(2) }.add(edge)
        if (edge.to != edge.from) byNode.getOrPut(edge.to) { ArrayList(2) }.add(edge)
    }
    return byNode
}

/** The contributors' curve states in order of arrival, each with its memory-level weight. */
internal fun MemorySnapshot.contributorStates(
    ids: Collection<MemoryNodeId>,
    nodesById: Map<MemoryNodeId, MemoryNode> = nodes.associateBy(MemoryNode::id),
    /** From [evidenceByNode], when many calls share one snapshot; null scans the edges for just these memories. */
    evidenceByNode: Map<MemoryNodeId, List<MemoryEdge>>? = null,
): List<MemorySizeState> {
    val contributors = ids.distinct().mapNotNull(nodesById::get).sortedWith(compareBy<MemoryNode> { it.createdAtEpochMillis }.thenBy { it.id.value })
    if (contributors.isEmpty()) return emptyList()
    val evidence = if (evidenceByNode == null) edges.filter { it.relation.isAssociativeEvidence() } else emptyList()
    return contributors.map { node ->
        // Existing measures only: associative strength (accumulateAssociationEvidence, which
        // includes Hebbian co-recall links), combined with the stored salience by the same
        // complementary rule, scaled by confidence (derivation fidelity).
        val strength = accumulateAssociationEvidence(
            if (evidenceByNode != null) evidenceByNode[node.id].orEmpty() else evidence.filter { it.from == node.id || it.to == node.id },
        ).toDouble()
        node.sizeState(memoryContributorWeight(node.salience.toDouble(), node.confidence.toDouble(), strength))
    }
}

/** A rewrite fitted to its limit: what was kept and the sentences dropped (in original order). */
data class MemoryCompression(val text: String, val dropped: List<String>)

internal object MemoryRewrite {
    /** [text] in [limit] characters with something of every sentence in it ([MemoryBlend]), and the sentences there was no room for. */
    fun compress(text: String, limit: Int, weight: (String) -> Double): MemoryCompression {
        if (text.length <= limit) return MemoryCompression(text, emptyList())
        val (said, dropped) = MemoryBlend.shorten(text, limit, weight)
        return MemoryCompression(said, dropped)
    }
}

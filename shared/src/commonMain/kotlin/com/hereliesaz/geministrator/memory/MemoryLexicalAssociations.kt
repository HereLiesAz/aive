package com.hereliesaz.geministrator.memory

/**
 * Adds reproducible lexical/structural association evidence without invoking an inference model.
 *
 * This is intentionally separate from [MemoryProgrammaticAssociator]. The latter records facts
 * that can be proven from bookkeeping alone; this class records deterministic *heuristics* such as
 * a shared normalized action, code entity, or weak S/V/O signature. Metadata preserves that
 * distinction so downstream scoring and diagnostics never mistake reproducibility for certainty.
 */
class MemoryLexicalAssociator(
    private val store: MemoryStore,
    private val lexicon: MemoryLexicon = RuleBasedMemoryLexicon,
    private val maxEdgesPerRefresh: Int = 256,
) {
    /** Node text never changes, so each node is analyzed once per associator. */
    private val analyses = hashMapOf<MemoryNodeId, MemoryLexicalAnalysis>()

    init {
        require(maxEdgesPerRefresh > 0)
    }

    /** Store revision right after this associator's own last commit; unchanged means nothing to derive. */
    private var settledRevision: Long? = null

    /**
     * Adds every currently derivable edge, committed [maxEdgesPerRefresh] at a time. Lexical rules read
     * no association edges, so one pass reaches the fixed point.
     */
    suspend fun refresh(nowEpochMillis: Long, shouldYield: () -> Boolean = { false }): Int {
        if (store.revision() == settledRevision) return 0
        if (analyses.size > MAX_CACHED_ANALYSES) analyses.clear()
        // A bank with a file is associated in Rust, which has the rule-based lexicon only (rust/crates/aive-ffi assoc_web.rs); a store with no file
        // (tests) or another lexicon runs the Kotlin rule, the oracle.
        val path = store.physicalBanks().firstOrNull()?.store?.bankFilePath.takeIf { lexicon === RuleBasedMemoryLexicon }
        val added = if (path != null) {
            store.commitNativeEdgesInChunks(maxEdgesPerRefresh, shouldYield) {
                associateLexicallyNatively(path, nowEpochMillis, Int.MAX_VALUE)
            }
        } else {
            store.commitEdgesInChunks(maxEdgesPerRefresh, shouldYield) { snapshot ->
                snapshot.lexicalAssociationCandidates(
                    nowEpochMillis = nowEpochMillis,
                    lexicon = lexicon,
                    limit = Int.MAX_VALUE,
                    analysisCache = analyses,
                )
            }
        }
        if (!shouldYield()) settledRevision = store.revision()
        return added
    }

    private companion object {
        const val MAX_CACHED_ANALYSES = 200_000
    }
}

internal fun MemorySnapshot.lexicalAssociationCandidates(
    nowEpochMillis: Long,
    lexicon: MemoryLexicon = RuleBasedMemoryLexicon,
    limit: Int,
    analysisCache: MutableMap<MemoryNodeId, MemoryLexicalAnalysis>? = null,
): List<MemoryEdge> {
    if (limit <= 0 || nodes.size < 2) return emptyList()

    val superseded = edges
        .asSequence()
        .filter { it.relation == MemoryRelationKind.Supersedes }
        .mapTo(hashSetOf()) { it.to }
    val active = nodes.filter { it.kind.isClerkMemory && it.id !in superseded }
    if (active.size < 2) return emptyList()

    val existingIds = edges.mapTo(hashSetOf(), MemoryEdge::id)
    val analyses = active.associate { node ->
        node.id to (
            analysisCache?.getOrPut(node.id) { memoryLexicalFeatures(node.text, lexicon) }
                ?: memoryLexicalFeatures(node.text, lexicon)
            )
    }
    val candidates = linkedMapOf<MemoryEdgeId, MemoryEdge>()

    data class Signal(
        val basis: String,
        val feature: MemoryLexicalFeature,
        val weight: Float,
    )

    fun signals(node: MemoryNode): Sequence<Signal> = analyses.getValue(node.id).features.asSequence().mapNotNull { feature ->
        val weight = (feature.kind.semanticAssociationBaseWeight() * feature.confidence).coerceIn(0f, 1f)
        if (weight < MIN_LEXICAL_EDGE_WEIGHT) null else Signal(
            basis = "lexical:${feature.kind.name}",
            feature = feature,
            weight = weight,
        )
    }

    val groups = linkedMapOf<String, MutableList<Pair<MemoryNode, Signal>>>()
    active.forEach { node ->
        signals(node).forEach { signal ->
            val key = "${signal.feature.kind.name}:${signal.feature.value}"
            groups.getOrPut(key) { mutableListOf() } += node to signal
        }
    }

    // A feature shared by most of memory says little: skip stop-features, and discount the rest by
    // how common they are (rarer shared features make stronger edges).
    val stopFeatureCount = maxOf(STOP_FEATURE_MIN, (active.size * STOP_FEATURE_SHARE).toInt())
    val logNodes = kotlin.math.ln(active.size.toDouble().coerceAtLeast(2.0))
    fun rarity(sharing: Int): Float = (1.0 - 0.5 * kotlin.math.ln(sharing.toDouble()) / logNodes).toFloat().coerceIn(0.5f, 1f)

    groups.entries
        .asSequence()
        .filter { it.value.size > 1 && it.value.distinctBy { pair -> pair.first.id }.size <= stopFeatureCount }
        .sortedWith(
            compareByDescending<Map.Entry<String, MutableList<Pair<MemoryNode, Signal>>>> { entry ->
                entry.value.maxOf { it.second.weight }
            }.thenBy { it.key },
        )
        .forEach { (_, group) ->
            if (candidates.size >= limit) return@forEach
            val ordered = group
                .distinctBy { it.first.id }
                .sortedWith(compareBy<Pair<MemoryNode, Signal>> { it.first.createdAtEpochMillis }.thenBy { it.first.id.value })
            ordered.zipWithNext().forEach { (leftPair, rightPair) ->
                if (candidates.size >= limit) return@forEach
                val (left, leftSignal) = leftPair
                val (right, rightSignal) = rightPair
                if (left.id == right.id) return@forEach

                val firstIsLeft = left.id.value <= right.id.value
                val first = if (firstIsLeft) left else right
                val second = if (firstIsLeft) right else left
                val feature = leftSignal.feature
                val evidenceKey = "${feature.kind.name}:${feature.value}".memoryLexicalIdPart()
                val edgeId = MemoryEdgeId("lexical:$evidenceKey:${first.id.value}|${second.id.value}")
                if (edgeId in existingIds || edgeId in candidates) return@forEach

                candidates[edgeId] = MemoryEdge(
                    id = edgeId,
                    from = first.id,
                    to = second.id,
                    relation = MemoryRelationKind.AssociatedWith,
                    weight = (minOf(leftSignal.weight, rightSignal.weight) * rarity(ordered.size)).coerceIn(0f, 1f),
                    createdAtEpochMillis = nowEpochMillis,
                    metadata = mapOf(
                        "deterministic" to "true",
                        "heuristic" to "true",
                        "evidenceClass" to "lexical-structural",
                        "basis" to leftSignal.basis,
                        "featureKind" to feature.kind.name,
                        "featureValue" to feature.value.take(256),
                    ),
                )
            }
        }

    return candidates.values.take(limit)
}

private fun String.memoryLexicalIdPart(): String = buildString {
    this@memoryLexicalIdPart.forEach { char ->
        when {
            char.isLetterOrDigit() -> append(char.lowercaseChar())
            char == '-' || char == '_' || char == ':' -> append(char)
            else -> append('-')
        }
    }
}.trim('-').take(96).ifBlank { "feature" }

private const val MIN_LEXICAL_EDGE_WEIGHT = 0.50f
private const val STOP_FEATURE_MIN = 50
private const val STOP_FEATURE_SHARE = 0.05

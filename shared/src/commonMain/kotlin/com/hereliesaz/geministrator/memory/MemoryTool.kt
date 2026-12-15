package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.putIfAbsent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.vector.BinaryVectorIndex
import com.hereliesaz.geministrator.vector.FlatVectorIndex
import com.hereliesaz.geministrator.vector.HnswVectorIndex
import com.hereliesaz.geministrator.vector.QuantizedVectorIndex
import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.VectorHit
import com.hereliesaz.geministrator.vector.VectorIndex
import com.hereliesaz.geministrator.vector.normalized
import com.hereliesaz.geministrator.vector.space
import kotlin.math.max
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Agent-facing memory surface. Agents bank experience and query this service; they do not read
 * persistence directly.
 *
 * GRIP means Global Regular IMpression Print: Aive's memory-specific direct-recall operation.
 * Normal associative recall is cue-first. An agent that already carries semantic tags in its CoTR
 * can pass those tags directly to [grip] and request a deeper resolution only when the tags
 * themselves are not enough to recollect what it needs. Semantic cue tags include noun/entity,
 * verb/action, and category/subject tags.
 */
interface MemoryTool {
    /**
     * Deliberately bank a note, small plan, checkpoint, procedure, resource, or other context now.
     * The deposit enters the same clerical pipeline as lifecycle banking but jumps to next in line
     * for consolidation. Once consolidated, it has no special reminder retrieval semantics.
     */
    suspend fun bank(request: MemoryBankRequest): MemoryQueueEntry

    /** Free-text GRIP. Defaults to tag-level cues. */
    suspend fun grip(query: MemoryQuery): MemoryRecallBundle

    /** Tag-addressed GRIP for semantic tags already present in an agent's CoTR. */
    suspend fun grip(query: MemoryTagQuery): MemoryRecallBundle

    /**
     * How many active memories contain [term], out of how many. Recall triggers use it to keep words
     * that appear everywhere ("build", "test") from firing on their own.
     */
    suspend fun termFrequency(term: String): MemoryTermFrequency = MemoryTermFrequency(0, 0)

    /** Explicitly descend or ascend from a known memory node when tag cues are insufficient. */
    suspend fun expand(
        nodeId: MemoryNodeId,
        resolution: MemoryResolution,
        maxResults: Int = 12,
        includeConflicts: Boolean = true,
    ): List<MemoryRecallHit>

    /**
     * Records the agent's conscious conclusion about a divergence: a [MemoryNodeKind.Deliberation]
     * citing the memories it considered. It never condenses or supersedes anything; the divergence
     * marker and both sides stay, and recall returns the deliberation with them.
     */
    suspend fun deliberate(request: MemoryDeliberationRequest): MemoryNode =
        throw UnsupportedOperationException("This memory tool does not record deliberations")
}

/** [memories] of [total] active memories contain a term. */
data class MemoryTermFrequency(val memories: Int, val total: Int)

@OptIn(ExperimentalTime::class)
class GraphMemoryTool(
    private val store: MemoryStore,
    private val queue: MemoryConsolidationQueue = MemoryConsolidationQueue(store),
    /** Writes a link's pair summary at recall if consolidation has not yet (a counted violation). */
    private val summarizer: MemorySummarizerChain = MemorySummarizerChain(),
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /**
     * Adds meaning to recall (docs/architecture/VECTOR_STORES.md): memories similar to the query
     * become candidates even without a shared word, and similarity is one more fused signal.
     * `null` keeps recall purely lexical.
     */
    private val embedder: TextEmbedder? = null,
    /**
     * Recall starts from entry points (similar vectors, shared words) and reads their neighbourhood by key, then scores that small subgraph with
     * the same code, instead of indexing every memory (docs/architecture/BOUNDED_MEMORY.md). Takes effect only on a store that answers keyed
     * reads ([MemoryStore.supportsKeyedRecall]) and for a current-memory query; tag and expand recall still use the whole-snapshot index.
     */
    private val subgraphRecall: Boolean = false,
    /**
     * The second stage's embedder, when one is ready. Recall re-ranks its top seeds with the vectors it saved for them (docs/architecture/SLEEP.md):
     * a seed with a second vector gains [SECOND_RERANK_WEIGHT] times its similarity to the query; one without keeps its score, so a half-finished
     * stage never lowers anything.
     */
    private val secondEmbedder: suspend () -> TextEmbedder? = { null },
) : MemoryTool {
    private val keyed: Boolean get() = subgraphRecall && store.supportsKeyedRecall
    /** Rebuilt only when the store hands out a different snapshot; recall between commits reuses it. */
    private var cachedIndex: MemoryRecallIndex? = null

    /**
     * The similarity index, kept across snapshots and updated in place: the bank only grows, so a commit adds its new memories and drops the
     * ones it superseded, and nothing else is embedded or inserted again. (It used to be built afresh from a cache of every vector on each
     * snapshot, which held each vector twice and redid the whole insert after every commit.)
     */
    private var semantic: VectorIndex? = null

    /** The text each indexed memory was embedded from (as a hash): a bank replaced whole (an import, a restore) can reuse an id for new text. */
    private val indexedText = HashMap<MemoryNodeId, Int>()

    /** The embedding space [semantic] belongs to; when the embedder's space changes it is dropped. */
    private var vectorSpace: String? = null

    /** Guards [cachedIndex], [semantic], [indexedText] and [vectorSpace]: the index is mutated in place and none of them is thread-safe. */
    private val indexLock = Mutex()

    /**
     * Where a recall index is built. It reads and tokenizes every memory in the bank (seconds, for a large one), so it is never built on the
     * caller's thread: a phone's log showed the main thread held for 18 seconds inside it. Tests set it to see where the work goes.
     */
    internal var indexDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default

    private suspend fun index(validAtEpochMillis: Long? = null): MemoryRecallIndex {
        val snapshot = store.read()
        // As of a time: memories valid then, superseded ones included. Built per call and lexical only
        // (the vector cache follows current memories).
        if (validAtEpochMillis != null) return kotlinx.coroutines.withContext(indexDispatcher) { MemoryRecallIndex(snapshot, validAtEpochMillis) }
        return indexLock.withLock {
            cachedIndex?.takeIf { it.snapshot === snapshot }?.let { return@withLock it }
            kotlinx.coroutines.withContext(indexDispatcher) { MemoryRecallIndex(snapshot).also { it.prepare() } }.also { index ->
                index.semantic = embedder?.let { semanticIndex(it, index.active, index.activeIds) }
                cachedIndex = index
            }
        }
    }

    // ---- subgraph recall -------------------------------------------------------------------------

    /** Which size class [semantic] was made for in subgraph mode (see [newSemanticIndex]): a bank that crosses a class gets a new index. */
    private var subgraphSizeClass = -1

    private fun sizeClassOf(count: Int): Int = when {
        count <= HNSW_THRESHOLD -> 0
        count <= QUANTIZED_LIMIT -> 1
        else -> 2
    }

    /**
     * The similarity index for subgraph recall: made from the vectors the bank saved (no snapshot), and topped up with the memories that have
     * none yet, a batch per recall. Null when the tool has no embedder.
     */
    private suspend fun subgraphSemantic(): VectorIndex? {
        val embedder = embedder ?: return null
        return indexLock.withLock {
            val total = store.memoryCount()
            val sizeClass = sizeClassOf(total)
            if (vectorSpace != embedder.space || semantic?.dimension != embedder.dimension || (semantic != null && sizeClass != subgraphSizeClass)) {
                semantic = null
                indexedText.clear()
                vectorSpace = embedder.space
            }
            val index = semantic ?: newSemanticIndex(embedder.dimension, total).also { created ->
                semantic = created
                subgraphSizeClass = sizeClass
                store.vectors?.let { saved ->
                    runCatchingCancellable {
                        saved.load(embedder.space) { id, hash, vector ->
                            if (vector.size == embedder.dimension) {
                                created.upsert(id, vector)
                                indexedText[MemoryNodeId(id)] = hash
                            }
                        }
                    }
                }
            }
            val fresh = runCatchingCancellable { store.clerkNodesWithoutVectors(embedder.space, if (com.hereliesaz.geministrator.DeviceResources.auto) com.hereliesaz.geministrator.DeviceResources.levers.embedBatch else SUBGRAPH_EMBED_BATCH) }.getOrDefault(emptyList())
            if (fresh.isNotEmpty()) {
                val embedded = embedder.embed(fresh.map { it.text })
                if (vectorSpace == embedder.space && embedded.size == fresh.size) {
                    fresh.forEachIndexed { i, node ->
                        index.upsert(node.id.value, embedded[i])
                        indexedText[node.id] = node.text.hashCode()
                    }
                    saveVectors(embedder.space, fresh.mapIndexed { i, node -> StoredVector(node.id.value, node.text.hashCode(), embedded[i]) })
                }
            }
            index
        }
    }

    /**
     * What a recall scores, without every memory: the memories that hold the query's words or are near it in meaning, the links around them,
     * the memories those links reach, and the episodes and pair summaries they cite, all read by key. The result is an ordinary
     * [MemoryRecallIndex] over that small snapshot, so scoring, links, conflicts and outlines are the code the whole-bank path runs.
     * Scores that depend on the whole bank (BM25's rarity of a word) are measured against this subgraph instead.
     */
    private suspend fun subgraphIndex(query: MemoryQuery): MemoryRecallIndex {
        val limit = max(query.maxResults * 8, SUBGRAPH_ENTRY_MINIMUM)
        val entry = LinkedHashSet<MemoryNodeId>()
        store.candidatesByTerms(memoryQueryTerms(query.text), limit).forEach(entry::add)
        val similar = subgraphSemantic()
        val embedder = embedder
        if (similar != null && embedder != null && query.text.isNotBlank()) {
            val queryVector = embedder.embed(listOf(query.text)).single()
            if (queryVector.size == similar.dimension && vectorSpace == embedder.space) {
                indexLock.withLock { similar.search(queryVector, limit) }
                    .filter { it.score >= SEMANTIC_MIN_SIMILARITY }
                    .forEach { entry += MemoryNodeId(it.id) }
            }
        }
        val seeds = store.nodesByIds(entry)
        val edges = LinkedHashMap<MemoryEdgeId, MemoryEdge>()
        seeds.take(SUBGRAPH_NEIGHBOUR_SEEDS).forEach { seed ->
            store.edgesTouching(seed.id, SUBGRAPH_EDGES_PER_SEED).forEach { edges.putIfAbsent(it.id, it) }
        }
        val have = seeds.mapTo(HashSet()) { it.id }
        // The ends of supersession and divergence links come first: a seed must know it is superseded, and a marked pair is one unit.
        val ordered = edges.values.sortedBy { if (it.relation == MemoryRelationKind.Supersedes || it.relation == MemoryRelationKind.Diverges) 0 else 1 }
        val neighbourIds = ordered.flatMap { listOf(it.from, it.to) }.filter { it !in have }.distinct().take(SUBGRAPH_NEIGHBOURS)
        val neighbours = store.nodesByIds(neighbourIds)
        val pairNodes = store.nodesByIds(edges.values.map { MemoryPairSummaries.idFor(it.id) })
        val nodes = (seeds + neighbours + pairNodes).distinctBy { it.id }
        val nodeIds = nodes.mapTo(HashSet()) { it.id }
        val episodes = store.episodesByIds(nodes.flatMap { it.sourceEpisodeIds }.distinct())
        val snapshot = MemorySnapshot(
            episodes = episodes,
            nodes = nodes,
            edges = edges.values.filter { it.from in nodeIds && it.to in nodeIds },
        )
        return MemoryRecallIndex(snapshot).also { it.semantic = similar }
    }

    private suspend fun semanticIndex(embedder: TextEmbedder, active: List<MemoryNode>, activeIds: Set<MemoryNodeId>, retried: Boolean = false): VectorIndex {
        if (vectorSpace != embedder.space || semantic?.dimension != embedder.dimension) {
            semantic = null
            indexedText.clear()
            vectorSpace = embedder.space
        }
        var created = false
        val index = semantic ?: newSemanticIndex(embedder.dimension, active.size).also { semantic = it; created = true }
        // A fresh index starts from the vectors the bank saved last time, so a restart embeds only what is new.
        if (created) loadSavedVectors(embedder, index, active)
        // Superseded memories leave the index; only current ones are searched.
        val gone = indexedText.keys.filter { it !in activeIds }
        gone.forEach { id -> index.remove(id.value); indexedText.remove(id) }
        val stale = active.filter { indexedText[it.id] != it.text.hashCode() }
        if (stale.isNotEmpty()) {
            val embedded = embedder.embed(stale.map { it.text })
            if (vectorSpace != embedder.space && !retried) {
                // The model fell back while embedding: start over in the fallback space (the switch is permanent).
                semantic = null
                indexedText.clear()
                vectorSpace = embedder.space
                return semanticIndex(embedder, active, activeIds, retried = true)
            }
            stale.forEachIndexed { i, node ->
                index.upsert(node.id.value, embedded[i])
                indexedText[node.id] = node.text.hashCode()
            }
            saveVectors(embedder.space, stale.mapIndexed { i, node -> StoredVector(node.id.value, node.text.hashCode(), embedded[i]) })
        }
        // Exact search is fast enough for an ordinary bank; a graph index takes over beyond that, and sheds what it dropped when much of it is gone.
        val sized = when {
            // Past a few thousand, int8 codes (a quarter of the size, nearly the same answers); the float copy is not kept.
            index is FlatVectorIndex && active.size > HNSW_THRESHOLD && active.size <= QUANTIZED_LIMIT ->
                QuantizedVectorIndex(embedder.dimension, keepFloats = false).also { codes -> index.forEachVector { id, vector -> codes.upsert(id, vector) } }
            index is FlatVectorIndex && active.size > QUANTIZED_LIMIT ->
                largeIndex(embedder.dimension).also { big -> index.forEachVector { id, vector -> big.upsert(id, vector) } }
            // The codes cannot give back the exact vectors a graph wants: start over, from the vectors the bank saved (or by embedding).
            index is QuantizedVectorIndex && active.size > QUANTIZED_LIMIT -> {
                semantic = null
                indexedText.clear()
                return semanticIndex(embedder, active, activeIds, retried)
            }
            index is HnswVectorIndex && index.deletedCount > maxOf(HNSW_COMPACT_MINIMUM, index.size / 4) -> index.compact()
            else -> index
        }
        semantic = sized
        return sized
    }

    /** Loads what the bank saved for [embedder]'s space into [index]: only vectors made from the memory's text as it is now. A failure is a cache miss. */
    private suspend fun loadSavedVectors(embedder: TextEmbedder, index: VectorIndex, active: List<MemoryNode>) {
        val saved = store.vectors ?: return
        val wanted = HashMap<String, Int>(active.size * 2)
        active.forEach { wanted[it.id.value] = it.text.hashCode() }
        runCatchingCancellable {
            saved.load(embedder.space) { id, hash, vector ->
                if (wanted[id] == hash && vector.size == embedder.dimension) {
                    index.upsert(id, vector)
                    indexedText[MemoryNodeId(id)] = hash
                }
            }
        }
    }

    /** Saves vectors just made, so the next start does not make them again. A failure only costs that. */
    private suspend fun saveVectors(space: String, vectors: List<StoredVector>) {
        val target = store.vectors ?: return
        runCatchingCancellable { target.save(space, vectors) }
    }

    private fun newSemanticIndex(dimension: Int, expected: Int): VectorIndex = when {
        expected <= HNSW_THRESHOLD -> FlatVectorIndex(dimension)
        expected <= QUANTIZED_LIMIT -> QuantizedVectorIndex(dimension, keepFloats = false)
        else -> largeIndex(dimension)
    }

    /**
     * Past [QUANTIZED_LIMIT]: sign bits only in memory (a thirty-second of the float size) when the bank saves its vectors, so the exact ones can be
     * fetched for a shortlist ([semanticHits]); otherwise a graph index that holds its own floats.
     */
    private fun largeIndex(dimension: Int): VectorIndex =
        if (store.vectors != null) BinaryVectorIndex(dimension, keepFloats = false) else HnswVectorIndex(dimension)

    /** Which kind of similarity index recall holds now (tests and diagnostics); null before the first recall. */
    internal fun semanticIndexKind(): String? = semantic?.let { it::class.simpleName }

    /**
     * The [k] nearest memories. A sign-bit index only shortlists: its candidates' exact vectors are fetched from the bank's saved vectors and
     * re-scored here, so the shortlist's order is the exact cosine one. A candidate whose vector cannot be fetched keeps its place by the
     * index's own score.
     */
    private suspend fun semanticHits(
        index: VectorIndex, space: String, queryVector: FloatArray, k: Int, filter: (String) -> Boolean,
    ): List<VectorHit> {
        if (index !is BinaryVectorIndex) return indexLock.withLock { index.search(queryVector, k, filter) }
        val shortlist = indexLock.withLock { index.shortlist(queryVector, k * BINARY_RERANK_FACTOR, filter) }
        val exact = runCatchingCancellable { store.vectors?.fetch(space, shortlist) }.getOrNull().orEmpty()
        val unit = normalized(queryVector)
        return shortlist.mapNotNull { id ->
            exact[id]?.takeIf { it.size == unit.size }?.let { vector ->
                var dot = 0f
                val v = normalized(vector)
                for (i in unit.indices) dot += unit[i] * v[i]
                VectorHit(id, dot)
            }
        }.sortedByDescending { it.score }.take(k)
    }

    /** [seeds] re-ordered by the second stage's vectors, where it has made any for them; unchanged without a second embedder or vectors. */
    private suspend fun reranked(seeds: List<Pair<MemoryNode, Float>>, text: String): List<Pair<MemoryNode, Float>> {
        if (seeds.isEmpty() || text.isBlank()) return seeds
        val second = runCatchingCancellable { secondEmbedder() }.getOrNull() ?: return seeds
        val saved = runCatchingCancellable { store.vectors?.fetch(second.space, seeds.map { it.first.id.value }) }.getOrNull().orEmpty()
        if (saved.isEmpty()) return seeds
        val query = runCatchingCancellable { second.embed(listOf(text)).single() }.getOrNull()?.let(::normalized) ?: return seeds
        return seeds.map { (node, score) ->
            val vector = saved[node.id.value]?.takeIf { it.size == query.size }?.let(::normalized)
            if (vector == null) node to score else {
                var dot = 0f
                for (i in query.indices) dot += query[i] * vector[i]
                node to score + SECOND_RERANK_WEIGHT * dot.coerceAtLeast(0f)
            }
        }.sortedWith(memorySeedComparator())
    }

    /** Active memories at least [SEMANTIC_MIN_SIMILARITY] similar to the query, by similarity. */
    private suspend fun semanticMatches(index: MemoryRecallIndex, query: MemoryQuery, active: List<MemoryNode>): Map<MemoryNodeId, Float> {
        val semantic = index.semantic ?: return emptyMap()
        val embedder = embedder ?: return emptyMap()
        if (query.text.isBlank()) return emptyMap()
        val queryVector = embedder.embed(listOf(query.text)).single()
        if (queryVector.size != semantic.dimension || vectorSpace != embedder.space) {
            // The embedder changed space since the index was built: rebuild on the next recall.
            cachedIndex = null
            return emptyMap()
        }
        val allowed = if (active === index.active) index.activeIds else active.mapTo(hashSetOf()) { it.id }
        // The index is updated in place by the next snapshot's build, so a search waits for any build in progress.
        return semanticHits(semantic, embedder.space, queryVector, max(query.maxResults * 4, 24)) { MemoryNodeId(it) in allowed }
            .filter { it.score >= SEMANTIC_MIN_SIMILARITY }
            .associate { MemoryNodeId(it.id) to it.score }
    }

    override suspend fun bank(request: MemoryBankRequest): MemoryQueueEntry = queue.enqueueBank(request)

    override suspend fun deliberate(request: MemoryDeliberationRequest): MemoryNode {
        while (true) {
            val snapshot = store.read()
            val known = snapshot.nodes.mapTo(hashSetOf(), MemoryNode::id)
            val missing = request.citedNodeIds.filter { it !in known }
            require(missing.isEmpty()) { "Deliberation cites unknown memories: ${missing.joinToString { it.value }}" }
            val episodeId = MemoryEpisodeId("episode-deliberation-${request.deliberatedAtEpochMillis}-${snapshot.revision}")
            val text = buildString {
                append(request.conclusion.trim())
                if (request.evidence.isNotEmpty()) append("\nEvidence considered: ").append(request.evidence.joinToString("; "))
            }
            val episode = MemoryEpisode(
                id = episodeId,
                sourceSessionId = request.sourceSessionId,
                projectId = request.scope.projectId,
                workflowRunId = request.scope.workflowRunId,
                workflowDefinitionId = request.scope.workflowDefinitionId,
                taskRunId = request.scope.taskRunId,
                taskDefinitionId = request.scope.taskDefinitionId,
                roleId = request.scope.roleId,
                userPrompt = request.conclusion,
                chunks = listOf(
                    MemorySourceChunk(MemoryChunkId("${episodeId.value}:chunk:0:0"), episodeId, 0, MemorySourceKind.Deliberation, "Deliberation", text),
                ),
                createdAtEpochMillis = request.deliberatedAtEpochMillis,
            )
            val node = MemoryNode(
                id = MemoryNodeId("deliberation:${episodeId.value}"),
                kind = MemoryNodeKind.Deliberation,
                text = text,
                sourceEpisodeIds = setOf(episodeId),
                createdAtEpochMillis = request.deliberatedAtEpochMillis,
                metadata = mapOf("cites" to request.citedNodeIds.joinToString(",") { it.value }) +
                    listOfNotNull(request.chosen?.let { DELIBERATION_CHOSEN to it.value }),
            )
            val edges = request.citedNodeIds.distinct().map { cited ->
                MemoryEdge(
                    id = MemoryEdgeId("${node.id.value}:deliberates:${cited.value}"),
                    from = node.id,
                    to = cited,
                    relation = MemoryRelationKind.Deliberates,
                    createdAtEpochMillis = request.deliberatedAtEpochMillis,
                )
            }
            // No queue entry: a deliberation is never sectioned, condensed or superseded.
            val mutation = MemoryStoreMutation(episodesToAdd = listOf(episode), nodesToAdd = listOf(node), edgesToAdd = edges)
            if (store.commit(snapshot.revision, mutation)) return node
        }
    }

    /** The larger of the term's text frequency and its tag-keyword frequency, so the common-word filter covers keywords too. */
    override suspend fun termFrequency(term: String): MemoryTermFrequency {
        if (keyed) {
            val lower = term.lowercase()
            store.termMemoryCount(lower)?.let { return MemoryTermFrequency(it, store.memoryCount()) }
        }
        val index = index()
        val lower = term.lowercase()
        val text = index.bm25.frequency(lower)
        return text.copy(memories = max(text.memories, index.keywords.memoryCount(lower)))
    }

    override suspend fun grip(query: MemoryQuery): MemoryRecallBundle {
        val index = if (keyed && query.validAtEpochMillis == null) subgraphIndex(query) else index(query.validAtEpochMillis)
        val active = index.activeNodes(query)
        if (active.isEmpty()) return MemoryRecallBundle(query, emptyList())

        val queryLower = query.text.trim().lowercase()
        val weights = queryTermWeights(query)
        // Only nodes sharing a term (BM25F postings), plus exact-phrase matches, are scored.
        val candidates = index.bm25.candidates(weights.keys, index.activeIds)
        val scoredSeeds = active
            .asSequence()
            .filter { it.id in candidates || queryLower.length > 2 && index.lowerText(it).contains(queryLower) }
            .mapNotNull { node ->
                // Relevance only; scope, salience, confidence and recency order hits by rank later.
                val lexical = lexicalScore(weights, queryLower, node, index)
                if (lexical <= 0f) null else node to lexical
            }
            .toList()
        // Tag keywords: the caller's own words looked up in the stored WordNet keywords, each match at
        // the relevance its keyword weight earns, so weak relations surface only at intrusive dials.
        val keywords = index.keywordMatches(query, weights.filterValues { it >= 1.0 }.keys, active)
        val semantic = semanticMatches(index, query, active)
        val lexicalById = scoredSeeds.associate { it.first.id to it.second }
        val merged = scoredSeeds.map { (node, score) -> node to max(score, keywords[node.id] ?: 0f) } +
            keywords.filterKeys { it !in lexicalById }.entries.sortedBy { it.key.value }
                .mapNotNull { (id, score) -> index.nodesById[id]?.let { it to score } } +
            // Meaning without a shared word: a seed whose relevance is its similarity, scaled down
            // so a lexical match of the same strength still ranks first.
            semantic.filterKeys { it !in lexicalById && it !in keywords }.entries.sortedBy { it.key.value }
                .mapNotNull { (id, similarity) -> index.nodesById[id]?.let { it to similarity * SEMANTIC_RELEVANCE } }
        val seeds = reranked(
            merged.sortedWith(memorySeedComparator()).take(max(query.maxResults * 4, 24)),
            query.text,
        )

        return index.recallFromSeeds(query, seeds, active, keywords, semantic).let { it.copy(hits = withLinks(index, it.hits)) }
    }

    /**
     * Attaches to each hit the pair summary of every link between it and another delivered memory
     * (another hit or a divergent partner), and its place in its episode's summary tree. A link
     * whose summary consolidation has not written yet gets one now: the safety net, counted in
     * [MemorySummaryMetrics.pairSummaryViolations].
     */
    private suspend fun withLinks(index: MemoryRecallIndex, hits: List<MemoryRecallHit>): List<MemoryRecallHit> {
        if (hits.isEmpty()) return hits
        val delivered = hits.flatMapTo(hashSetOf()) { hit -> listOf(hit.node.id) + hit.conflicts.map(MemoryNode::id) }
        val links = hits.associate { hit ->
            hit.node.id to index.linksOf(hit.node.id).filter { edge -> edge.other(hit.node.id) in delivered }
        }
        val missing = links.values.flatten().distinctBy { it.id }.filter { index.pairSummaryOf(it.id) == null }
        val generated = HashMap<MemoryEdgeId, MemoryNode>()
        if (missing.isNotEmpty()) {
            summarizer.metrics.pairSummaryViolations += missing.size
            val now = nowEpochMillis()
            runCatchingCancellable { generated += MemoryPairSummaries.ensure(store, missing, now, summarizer) }
            missing.filter { it.id !in generated }.forEach { edge ->
                // Not writable here (e.g. a read-only bank): still shown, computed for this recall.
                runCatchingCancellable { generated[edge.id] = MemoryPairSummaries.summaryFor(index.snapshot, edge, now, summarizer) }
            }
        }
        return hits.map { hit ->
            hit.copy(
                pairSummaries = links[hit.node.id].orEmpty().mapNotNull { edge ->
                    (index.pairSummaryOf(edge.id) ?: generated[edge.id])?.let { MemoryPairSummary(edge.id, edge.relation, edge.other(hit.node.id), it) }
                },
                outline = index.outlineFor(hit.node),
            )
        }
    }

    override suspend fun grip(query: MemoryTagQuery): MemoryRecallBundle {
        val normalizedQuery = query.asMemoryQuery()
        val index = index(normalizedQuery.validAtEpochMillis)
        val active = index.activeNodes(normalizedQuery)
        if (active.isEmpty()) return MemoryRecallBundle(normalizedQuery, emptyList())

        val requestedPhrases = query.tags.map { it.trim().lowercase() }.filter(String::isNotEmpty)
        val requestedTerms = query.tags.flatMap(String::memoryTerms).toSet()
        val scoredSeeds = active
            .asSequence()
            .filter { it.kind in semanticCueKinds }
            .mapNotNull { node ->
                val match = tagAddressScore(requestedPhrases, requestedTerms, node, index)
                if (match <= 0f) null else node to match
            }
            .sortedWith(memorySeedComparator())
            .take(max(query.maxResults * 4, 24))
            .toList()

        return index.recallFromSeeds(normalizedQuery, scoredSeeds, active).let { it.copy(hits = withLinks(index, it.hits)) }
    }

    override suspend fun expand(
        nodeId: MemoryNodeId,
        resolution: MemoryResolution,
        maxResults: Int,
        includeConflicts: Boolean,
    ): List<MemoryRecallHit> {
        require(maxResults > 0)
        val index = index()
        val nodesById = index.nodesById
        require(nodeId in nodesById) { "Memory node ${nodeId.value} was not found" }
        val paths = projectToKinds(
            start = nodeId,
            targetKinds = resolution.nodeKinds(),
            nodesById = nodesById,
            graph = index.graph,
            activeIds = index.activeIds,
            maxDepth = 6,
        )
        val hits = paths.entries
            .sortedWith(
                compareByDescending<Map.Entry<MemoryNodeId, TraversalPath>> { it.value.score }
                    .thenBy { it.value.depth }
                    .thenBy { it.key.value },
            )
            .take(maxResults)
            .mapNotNull { (id, path) ->
                nodesById[id]?.let { node ->
                    MemoryRecallHit(
                        node = node,
                        score = path.score,
                        conflicts = if (includeConflicts) index.conflictsFor(id) else emptyList(),
                        deliberations = if (includeConflicts) index.deliberationsFor(id) else emptyList(),
                        validUntilEpochMillis = index.validUntil[id],
                    )
                }
            }
        return withLinks(index, hits)
    }
}

private fun MemoryEdge.other(id: MemoryNodeId): MemoryNodeId = if (from == id) to else from

private const val MAX_OUTLINE_DEPTH = 64

private val semanticCueKinds = setOf(
    MemoryNodeKind.NounTag,
    MemoryNodeKind.VerbTag,
    MemoryNodeKind.Category,
)

/**
 * Everything GRIP derives from one snapshot: lookups, the superseded set, traversal adjacency, and
 * each node's lexical terms. Node text is immutable, so none of it changes until the next commit.
 */
private class MemoryRecallIndex(
    val snapshot: MemorySnapshot,
    /** As of this time ([MemoryQuery.validAtEpochMillis]); null for current memories. */
    validAtEpochMillis: Long? = null,
) {
    /** Similarity search over [active], when the tool has an embedder. */
    var semantic: VectorIndex? = null
    val nodesById: Map<MemoryNodeId, MemoryNode> = snapshot.nodes.associateBy(MemoryNode::id)
    val episodesById: Map<MemoryEpisodeId, MemoryEpisode> = snapshot.episodes.associateBy(MemoryEpisode::id)
    private val superseded: Set<MemoryNodeId> = snapshot.edges
        .filter { it.relation == MemoryRelationKind.Supersedes }
        .mapTo(hashSetOf()) { it.to }
    /**
     * Recallable memories: clerk-made and not superseded, or, as of a time, clerk-made and valid then
     * ([MemoryValidTime.validAt]). Register and deliberation records surface only with a divergence unit.
     */
    val active: List<MemoryNode> = if (validAtEpochMillis == null) {
        snapshot.nodes.filter { it.kind.isClerkMemory && it.id !in superseded }
    } else {
        MemoryValidTime.validAt(snapshot, validAtEpochMillis).filter { it.kind.isClerkMemory }
    }

    /** When each superseded memory stopped being valid ([MemoryValidTime]). */
    val validUntil: Map<MemoryNodeId, Long> by lazy { MemoryValidTime.validUntilByNode(snapshot) }
    val activeIds: Set<MemoryNodeId> = active.mapTo(hashSetOf(), MemoryNode::id)
    val graph: MemoryRecallGraph by lazy { snapshot.recallGraph() }
    /** Set by [prepare] when the index is built where it can yield; otherwise the first scoring builds it in one pass. */
    private var preparedBm25: MemoryBm25Index? = null
    val bm25: MemoryBm25Index get() = preparedBm25 ?: MemoryBm25Index(active).also { preparedBm25 = it }

    /** Tokenizes the recallable memories in yielding chunks, so a large bank's first recall does not hold its thread for the whole pass. */
    suspend fun prepare() { if (preparedBm25 == null) preparedBm25 = MemoryBm25Index.build(active) }
    private val terms = hashMapOf<MemoryNodeId, Set<String>>()
    private val lowerTexts = hashMapOf<MemoryNodeId, String>()
    private val conflicts: Map<MemoryNodeId, List<MemoryNodeId>> by lazy {
        buildMap<MemoryNodeId, MutableList<MemoryNodeId>> {
            snapshot.edges
                .filter { it.relation == MemoryRelationKind.Diverges }
                .forEach { edge ->
                    getOrPut(edge.from) { mutableListOf() } += edge.to
                    getOrPut(edge.to) { mutableListOf() } += edge.from
                }
        }
    }
    private val deliberationsCiting: Map<MemoryNodeId, List<MemoryNodeId>> by lazy {
        snapshot.edges.filter { it.relation == MemoryRelationKind.Deliberates }.groupBy({ it.to }, { it.from })
    }

    private val links: Map<MemoryNodeId, List<MemoryEdge>> by lazy {
        snapshot.edges.filter { MemoryPairSummaries.covers(it, nodesById) }
            .flatMap { listOf(it.from to it, it.to to it) }
            .groupBy({ it.first }, { it.second })
    }
    private val pairSummaries: Map<String, MemoryNode> by lazy {
        snapshot.nodes.filter { it.kind == MemoryNodeKind.PairSummary }.mapNotNull { node -> node.metadata[PAIR_OF]?.let { it to node } }.toMap()
    }
    private val outlineParent: Map<MemoryNodeId, MemoryNodeId> by lazy {
        snapshot.edges.filter { it.relation == MemoryRelationKind.Outlines }.associate { it.to to it.from }
    }
    private val outlineLeafBySection: Map<MemorySectionId, MemoryNode> by lazy {
        snapshot.nodes.filter { it.kind == MemoryNodeKind.Outline && it.metadata[OUTLINE_LEAF] == "true" }
            .sortedBy { it.id.value }
            .flatMap { leaf -> leaf.sourceSectionIds.map { it to leaf } }
            .distinctBy { it.first }
            .toMap()
    }

    /** Links between two memories that carry a pair summary, by endpoint. */
    fun linksOf(nodeId: MemoryNodeId): List<MemoryEdge> = links[nodeId].orEmpty()

    fun pairSummaryOf(edgeId: MemoryEdgeId): MemoryNode? = pairSummaries[edgeId.value]

    /**
     * The summary-tree levels above [node], root first: from the leaf paragraph of its first source
     * section up to the root, the leaf itself excluded; or just its episode's root.
     */
    fun outlineFor(node: MemoryNode): List<MemoryNode> {
        val leaf = node.sourceSectionIds.firstNotNullOfOrNull(outlineLeafBySection::get)
        if (leaf != null) {
            val path = mutableListOf<MemoryNode>()
            var at = outlineParent[leaf.id]
            while (at != null && path.size < MAX_OUTLINE_DEPTH) {
                nodesById[at]?.let(path::add)
                at = outlineParent[at]
            }
            return path.reversed()
        }
        val root = node.sourceEpisodeIds.singleOrNull()?.let { nodesById[MemorySummaryTree.rootId(it)] } ?: return emptyList()
        return if (root.metadata[OUTLINE_LEAF] == "true") emptyList() else listOf(root)
    }

    fun terms(node: MemoryNode): Set<String> = terms.getOrPut(node.id) {
        (node.text.memoryTerms() + node.metadata.filterKeys { it != TAG_KEYWORDS }.values.flatMap(String::memoryTerms)).toSet()
    }

    val keywords: MemoryKeywordIndex by lazy { MemoryKeywordIndex(snapshot, activeIds) }

    /**
     * Keyword relevance ([MemoryTagKeywords.relevance]) per active node for [terms] and their adjacent
     * pairs and triples (multi-word lemmas), restricted to [scoped].
     */
    fun keywordMatches(query: MemoryQuery, terms: Collection<String>, scoped: List<MemoryNode>): Map<MemoryNodeId, Float> {
        if (terms.isEmpty() || keywords.isEmpty) return emptyMap()
        val tokens = query.text.lowercase().split(QUERY_TOKEN_BREAK).filter(String::isNotEmpty)
        val phrases = (2..3).flatMap { n -> tokens.windowed(n).map { it.joinToString(" ") } }
        val wordNet = MemoryLanguageResources.loadedOrNull()?.wordNet
        val scopedIds = if (scoped === active) activeIds else scoped.mapTo(hashSetOf(), MemoryNode::id)
        return keywords.match(terms + phrases, wordNet)
            .filterKeys { it in scopedIds }
            .mapValues { MemoryTagKeywords.relevance(it.value) }
    }

    fun lowerText(node: MemoryNode): String = lowerTexts.getOrPut(node.id) { node.text.trim().lowercase() }

    fun activeNodes(query: MemoryQuery): List<MemoryNode> {
        if (!query.hasHardScopeConstraints()) return active
        return active.filter { node ->
            node.sourceEpisodeIds.isNotEmpty() &&
                node.sourceEpisodeIds.any { episodeId -> episodesById[episodeId]?.let(query::matchesHardScope) == true }
        }
    }

    /**
     * Every divergent partner of [nodeId], including partners that are superseded, out of scope or
     * did not match: a marked pair is one unit, so recall never shows one side alone.
     */
    fun conflictsFor(nodeId: MemoryNodeId): List<MemoryNode> =
        conflicts[nodeId].orEmpty()
            .asSequence()
            .mapNotNull(nodesById::get)
            .distinctBy(MemoryNode::id)
            .toList()

    /** The resolved-contrast history of a current version ([MemoryDeliberationAbsorber]), with its access count. */
    fun resolutionFor(node: MemoryNode): MemoryResolvedHistory? {
        val deliberation = node.metadata[RESOLVES_DELIBERATION]?.let { nodesById[MemoryNodeId(it)] } ?: return null
        val notChosen = node.metadata[NOT_CHOSEN].orEmpty().split(',').filter(String::isNotBlank).mapNotNull { nodesById[MemoryNodeId(it)] }
        val accessCount = snapshot.edges.count { it.relation == MemoryRelationKind.Recalled && it.to == node.id }
        return MemoryResolvedHistory(deliberation, notChosen, accessCount)
    }

    /** Deliberations citing [nodeId] or any of its divergent partners ("has deliberations"). */
    fun deliberationsFor(nodeId: MemoryNodeId): List<MemoryNode> =
        (listOf(nodeId) + conflicts[nodeId].orEmpty())
            .flatMap { deliberationsCiting[it].orEmpty() }
            .distinct()
            .mapNotNull(nodesById::get)
            .sortedBy(MemoryNode::createdAtEpochMillis)
}

private fun MemoryRecallIndex.recallFromSeeds(
    query: MemoryQuery,
    scoredSeeds: List<Pair<MemoryNode, Float>>,
    scopedActive: List<MemoryNode>,
    keywords: Map<MemoryNodeId, Float> = emptyMap(),
    semantic: Map<MemoryNodeId, Float> = emptyMap(),
): MemoryRecallBundle {
    if (scoredSeeds.isEmpty()) return MemoryRecallBundle(query, emptyList())

    val targetKinds = query.resolution.nodeKinds()
    val activeIds = if (scopedActive === active) this.activeIds else scopedActive.mapTo(hashSetOf()) { it.id }
    val projected = linkedMapOf<MemoryNodeId, Float>()

    scoredSeeds.forEach { (seed, score) ->
        if (seed.kind in targetKinds) {
            projected[seed.id] = max(projected[seed.id] ?: 0f, score)
        }
    }

    // One walk from every seed at once. A path's score is linear in its edge strength, so carrying
    // seedScore x strength per node and keeping the max per hop equals the best over separate walks.
    val bestPath = linkedMapOf<MemoryNodeId, Float>()
    var frontier = linkedMapOf<MemoryNodeId, Float>()
    scoredSeeds.forEach { (seed, score) -> frontier[seed.id] = max(frontier[seed.id] ?: 0f, score) }
    for (depth in 0..MAX_RECALL_DEPTH) {
        frontier.forEach { (id, value) ->
            val node = nodesById[id]
            if (id in activeIds && node?.kind in targetKinds) {
                val candidate = value * weightedTraversalScore(1f, depth)
                if (candidate > (bestPath[id] ?: 0f)) bestPath[id] = candidate
            }
        }
        if (depth == MAX_RECALL_DEPTH) break
        val next = linkedMapOf<MemoryNodeId, Float>()
        frontier.forEach { (id, value) ->
            val fan = fanDamping(graph.links(id))
            graph.neighbors(id).forEach { neighbor ->
                val carried = value * neighbor.weight * fan
                if (carried > 0f && carried > (next[neighbor.id] ?: 0f)) next[neighbor.id] = carried
            }
        }
        frontier = next
    }
    bestPath.forEach { (nodeId, pathScore) ->
        projected[nodeId] = max(projected[nodeId] ?: 0f, pathScore)
    }

    val hits = fusedOrder(query, projected.entries.mapNotNull { (nodeId, score) -> nodesById[nodeId]?.let { it to score } }, keywords, semantic)
        .take(query.maxResults)
        .map { (node, score) ->
            MemoryRecallHit(
                node = node,
                score = score,
                conflicts = if (query.includeConflicts) conflictsFor(node.id) else emptyList(),
                deliberations = if (query.includeConflicts) deliberationsFor(node.id) else emptyList(),
                resolution = resolutionFor(node),
                validUntilEpochMillis = validUntil[node.id],
            )
        }

    return MemoryRecallBundle(query, hits)
}

/**
 * Orders recall candidates by weighted reciprocal rank fusion (Cormack et al.) instead of adding
 * signals and clamping: relevance (weight 2), scope affinity (0.4, when the query is scoped),
 * salience (0.15), confidence (0.1), recency (0.15) and, when the query's words hit a tag keyword list, the
 * keyword weight (0.5) and, with an embedder, semantic similarity (1.0), each as Σ w / (k + rank) with k = 10. The
 * returned score stays the relevance itself (lexical match carried along the graph), so the
 * attention gate's threshold keeps its meaning: how strongly the memory matched, never boosted.
 */
private fun MemoryRecallIndex.fusedOrder(
    query: MemoryQuery,
    candidates: List<Pair<MemoryNode, Float>>,
    keywords: Map<MemoryNodeId, Float> = emptyMap(),
    semantic: Map<MemoryNodeId, Float> = emptyMap(),
): List<Pair<MemoryNode, Float>> {
    if (candidates.size <= 1) return candidates
    val signals = buildList<Pair<Double, (Pair<MemoryNode, Float>) -> Double>> {
        add(FUSION_RELEVANCE to { it.second.toDouble() })
        if (query.hasAffinityConstraints()) add(FUSION_SCOPE to { scopeAffinity(query, it.first, episodesById).toDouble() })
        add(FUSION_SALIENCE to { it.first.salience.toDouble() })
        add(FUSION_CONFIDENCE to { it.first.confidence.toDouble() })
        add(FUSION_RECENCY to { it.first.createdAtEpochMillis.toDouble() })
        if (keywords.isNotEmpty()) add(FUSION_KEYWORDS to { (keywords[it.first.id] ?: 0f).toDouble() })
        if (semantic.isNotEmpty()) add(FUSION_SEMANTIC to { (semantic[it.first.id] ?: 0f).toDouble() })
    }
    val fused = DoubleArray(candidates.size)
    signals.forEach { (weight, value) ->
        val values = candidates.map(value)
        // Competition ranking: equal values share the better rank.
        val rankOf = HashMap<Double, Int>()
        values.sortedDescending().forEachIndexed { rank, v -> rankOf.getOrPut(v) { rank } }
        values.forEachIndexed { i, v -> fused[i] += weight / (FUSION_K + 1 + rankOf.getValue(v)) }
    }
    return candidates.indices
        .sortedWith(
            compareByDescending<Int> { fused[it] }
                .thenByDescending { candidates[it].second }
                .thenBy { candidates[it].first.id.value },
        )
        .map(candidates::get)
}

private const val FUSION_K = 10.0
private const val FUSION_RELEVANCE = 2.0
private const val FUSION_SCOPE = 0.4
private const val FUSION_SALIENCE = 0.15
private const val FUSION_CONFIDENCE = 0.1
private const val FUSION_RECENCY = 0.15
private const val FUSION_KEYWORDS = 0.5
private const val FUSION_SEMANTIC = 1.0

/** Below this cosine similarity a memory is not offered as a meaning match. */
internal const val SEMANTIC_MIN_SIMILARITY = 0.45f

/** A meaning-only seed's relevance is its similarity times this. */
private const val SEMANTIC_RELEVANCE = 0.5f
private const val SECOND_RERANK_WEIGHT = 0.25f

/** Above this many active memories the semantic index is HNSW rather than exact. */
internal const val HNSW_THRESHOLD = 5_000

/** Memories up to which recall holds int8 codes (a linear scan of bytes); beyond it, a graph. */
internal const val QUANTIZED_LIMIT = 250_000

/** Subgraph recall: the fewest entry points asked for, the seeds whose links are read, links per seed, memories reached through links, and memories embedded per recall. */
internal const val SUBGRAPH_ENTRY_MINIMUM = 64
internal const val SUBGRAPH_NEIGHBOUR_SEEDS = 48
internal const val SUBGRAPH_EDGES_PER_SEED = 32
internal const val SUBGRAPH_NEIGHBOURS = 512
internal const val SUBGRAPH_EMBED_BATCH = 256

/** How many sign-bit candidates are fetched and re-scored for each hit wanted. */
internal const val BINARY_RERANK_FACTOR = 10

/** Dropped memories an HNSW index keeps before it is compacted (and a quarter of its size, whichever is more). */
internal const val HNSW_COMPACT_MINIMUM = 1_000

private const val MAX_RECALL_DEPTH = 6

private fun memorySeedComparator(): Comparator<Pair<MemoryNode, Float>> =
    compareByDescending<Pair<MemoryNode, Float>> { it.second }
        .thenByDescending { it.first.salience }
        .thenByDescending { it.first.confidence }

private fun tagAddressScore(
    requestedPhrases: List<String>,
    requestedTerms: Set<String>,
    node: MemoryNode,
    index: MemoryRecallIndex,
): Float {
    val nodeText = index.lowerText(node)
    if (requestedPhrases.any { it == nodeText }) return 1f

    if (requestedTerms.isEmpty()) return 0f
    val nodeTerms = index.terms(node)
    if (nodeTerms.isEmpty()) return 0f

    val overlap = requestedTerms.count { it in nodeTerms }.toFloat() / requestedTerms.size
    val phraseBonus = if (requestedPhrases.any { phrase -> phrase in nodeText || nodeText in phrase }) 0.25f else 0f
    return (overlap * 0.75f + phraseBonus).coerceIn(0f, 1f)
}

private fun MemoryTagQuery.asMemoryQuery(): MemoryQuery = MemoryQuery(
    text = tags.joinToString(" "),
    resolution = resolution,
    maxResults = maxResults,
    includeConflicts = includeConflicts,
    projectId = scope.projectId,
    workflowRunId = scope.workflowRunId,
    workflowDefinitionId = scope.workflowDefinitionId,
    taskRunId = scope.taskRunId,
    taskDefinitionId = scope.taskDefinitionId,
    roleId = scope.roleId,
    validAtEpochMillis = validAtEpochMillis,
)

private fun MemoryResolution.nodeKinds(): Set<MemoryNodeKind> = when (this) {
    MemoryResolution.Category -> setOf(MemoryNodeKind.Category)
    MemoryResolution.Summary -> setOf(MemoryNodeKind.Summary)
    MemoryResolution.Phrase -> setOf(MemoryNodeKind.Phrase)
    MemoryResolution.Tag -> semanticCueKinds
    MemoryResolution.Context -> setOf(MemoryNodeKind.Context)
}

private data class Neighbor(
    val id: MemoryNodeId,
    val weight: Float,
)

/** A group of nodes sharing one feature (a session, a time bucket, a tag), joined through a hub. */
private class MemoryHub(val members: List<MemoryNodeId>, val weight: Float, val family: String?) {
    val positions: Map<MemoryNodeId, Int> = members.withIndex().associate { (i, id) -> id to i }
}

/**
 * Traversal adjacency for GRIP. Pairwise edges are accumulated per pair as before. Edges that
 * record a feature `group` are read as membership of that group instead of as a chain: every member
 * reaches the others through one hub (the nearest [HUB_WINDOW] on each side, in time order), damped
 * by the hub's size, so a shared session or time bucket links its members in one step rather than
 * along a chain that grows with the group. A hub counts as one link for the walker's own fan.
 */
private class MemoryRecallGraph(
    private val direct: Map<MemoryNodeId, List<Neighbor>>,
    private val hubsOf: Map<MemoryNodeId, List<MemoryHub>>,
) {
    fun links(id: MemoryNodeId): Int = direct[id].orEmpty().size + hubsOf[id].orEmpty().size

    /** Computed per call (no shared cache), so concurrent recalls never race on it. */
    fun neighbors(id: MemoryNodeId): List<Neighbor> {
        val hubs = hubsOf[id].orEmpty()
        if (hubs.isEmpty()) return direct[id].orEmpty()
        val independent = LinkedHashMap<MemoryNodeId, MutableList<Float>>()
        val families = LinkedHashMap<MemoryNodeId, LinkedHashMap<String, Float>>()
        direct[id].orEmpty().forEach { independent.getOrPut(it.id) { mutableListOf() } += it.weight }
        hubs.forEach { hub ->
            val at = hub.positions.getValue(id)
            val weight = hub.weight * fanDamping(hub.members.size - 1)
            for (i in maxOf(0, at - HUB_WINDOW)..minOf(hub.members.lastIndex, at + HUB_WINDOW)) {
                val member = hub.members[i]
                if (member == id) continue
                val family = hub.family
                if (family == null) {
                    independent.getOrPut(member) { mutableListOf() } += weight
                } else {
                    val byFamily = families.getOrPut(member) { linkedMapOf() }
                    byFamily[family] = maxOf(byFamily[family] ?: 0f, weight)
                }
            }
        }
        return (independent.keys + families.keys).distinct().map { target ->
            Neighbor(target, accumulateAssociationStrength(independent[target].orEmpty() + families[target]?.values.orEmpty()))
        }
    }
}

private const val HUB_WINDOW = 32

/**
 * Parallel graph facts between the same pair are accumulated only when they are independent
 * evidence. Correlated re-representations such as temporal rebucketing contribute once through the
 * canonical evidence-family policy before GRIP starts path traversal. Grouped edges become hubs.
 */
private fun MemorySnapshot.recallGraph(): MemoryRecallGraph {
    val evidenceBySource = linkedMapOf<MemoryNodeId, LinkedHashMap<MemoryNodeId, MutableList<MemoryEdge>>>()
    val groups = linkedMapOf<String, MutableList<MemoryEdge>>()

    fun add(from: MemoryNodeId, to: MemoryNodeId, edge: MemoryEdge) {
        val byTarget = evidenceBySource.getOrPut(from) { linkedMapOf() }
        byTarget.getOrPut(to) { mutableListOf() } += edge
    }

    // Summary-tree and pair-summary nodes are views, not memories to walk through.
    val views = nodes.filter { it.kind == MemoryNodeKind.Outline || it.kind == MemoryNodeKind.PairSummary }.mapTo(hashSetOf()) { it.id }
    edges.forEach { edge ->
        if (!edge.relation.isRecallTraversable()) return@forEach
        if (edge.from in views || edge.to in views) return@forEach
        val group = edge.metadata[EDGE_GROUP]?.takeIf(String::isNotBlank)
        if (group != null) {
            groups.getOrPut("${edge.metadata["basis"].orEmpty()}|$group") { mutableListOf() } += edge
            return@forEach
        }
        add(edge.from, edge.to, edge)
        add(edge.to, edge.from, edge)
    }

    val direct = evidenceBySource.mapValues { (_, byTarget) ->
        byTarget.entries.mapNotNull { (target, evidence) ->
            val strength = accumulateAssociationEvidence(evidence)
            if (strength <= 0f) null else Neighbor(target, strength)
        }
    }
    val created = nodes.associate { it.id to it.createdAtEpochMillis }
    val hubsOf = HashMap<MemoryNodeId, MutableList<MemoryHub>>()
    groups.values.forEach { groupEdges ->
        val members = groupEdges.flatMap { listOf(it.from, it.to) }.distinct()
            .sortedWith(compareBy<MemoryNodeId> { created[it] ?: 0L }.thenBy { it.value })
        if (members.size < 2) return@forEach
        // The newest edge's weight stands for the group (rebucketing rewrites weights).
        val newest = groupEdges.maxWith(compareBy<MemoryEdge> { it.createdAtEpochMillis }.thenBy { it.id.value })
        val hub = MemoryHub(members, newest.weight.coerceIn(0f, 1f), hubFamily(newest))
        members.forEach { hubsOf.getOrPut(it) { mutableListOf() } += hub }
    }
    return MemoryRecallGraph(direct, hubsOf)
}

/** Correlated hubs (nested scopes; time buckets) count once per pair, like their chain edges did. */
private fun hubFamily(edge: MemoryEdge): String? {
    val basis = edge.metadata["basis"].orEmpty()
    return when {
        basis.startsWith("scope:") -> "scope"
        basis.startsWith("temporal:") -> "temporal-co-bucket"
        else -> null
    }
}

/** Edge metadata naming the shared feature whose members the edge links (read as a hub). */
internal const val EDGE_GROUP = "group"

private fun MemoryQuery.hasHardScopeConstraints(): Boolean = projectId != null

private fun MemoryQuery.matchesHardScope(episode: MemoryEpisode): Boolean =
    projectId == null || projectId == episode.projectId

private fun MemoryQuery.hasAffinityConstraints(): Boolean =
    projectId != null ||
        workflowRunId != null ||
        workflowDefinitionId != null ||
        taskRunId != null ||
        taskDefinitionId != null ||
        roleId != null

private fun scopeAffinity(
    query: MemoryQuery,
    node: MemoryNode,
    episodesById: Map<MemoryEpisodeId, MemoryEpisode>,
): Float {
    if (!query.hasAffinityConstraints()) return 0f

    return node.sourceEpisodeIds
        .asSequence()
        .mapNotNull(episodesById::get)
        .filter(query::matchesHardScope)
        .maxOfOrNull { episode ->
            var score = 0f
            if (query.projectId != null && query.projectId == episode.projectId) score += 0.05f
            if (query.roleId != null && query.roleId == episode.roleId) score += 0.08f
            if (
                query.workflowDefinitionId != null &&
                query.workflowDefinitionId == episode.workflowDefinitionId
            ) {
                score += 0.12f
            }
            if (query.workflowRunId != null && query.workflowRunId == episode.workflowRunId) score += 0.16f
            if (
                query.taskDefinitionId != null &&
                query.taskDefinitionId == episode.taskDefinitionId
            ) {
                score += 0.18f
            }
            if (query.taskRunId != null && query.taskRunId == episode.taskRunId) score += 0.25f
            score
        }
        ?.coerceAtMost(0.45f)
        ?: 0f
}

private data class TraversalPath(
    val depth: Int,
    val cumulativeEdgeStrength: Float,
) {
    val score: Float
        get() = weightedTraversalScore(cumulativeEdgeStrength, depth)
}

/**
 * Finds the strongest weighted path to each requested node kind up to [maxDepth]. Because depth is
 * strictly bounded, we can retain the strongest cumulative edge strength for every node at each
 * depth without a global visited set; this avoids discarding a stronger-but-longer path too early.
 */
private fun projectToKinds(
    start: MemoryNodeId,
    targetKinds: Set<MemoryNodeKind>,
    nodesById: Map<MemoryNodeId, MemoryNode>,
    graph: MemoryRecallGraph,
    activeIds: Set<MemoryNodeId>,
    maxDepth: Int,
): Map<MemoryNodeId, TraversalPath> {
    val result = linkedMapOf<MemoryNodeId, TraversalPath>()
    var frontier = linkedMapOf(start to 1f)
    var depth = 0

    while (frontier.isNotEmpty() && depth <= maxDepth) {
        frontier.forEach { (id, edgeStrength) ->
            val node = nodesById[id]
            if (id in activeIds && node?.kind in targetKinds) {
                val candidate = TraversalPath(depth, edgeStrength)
                val existing = result[id]
                if (existing == null || candidate.score > existing.score) {
                    result[id] = candidate
                }
            }
        }

        if (depth == maxDepth) break

        val next = linkedMapOf<MemoryNodeId, Float>()
        frontier.forEach { (id, edgeStrength) ->
            val fan = fanDamping(graph.links(id))
            graph.neighbors(id).forEach { neighbor ->
                val cumulative = (edgeStrength * neighbor.weight * fan).coerceIn(0f, 1f)
                if (cumulative <= 0f) return@forEach
                val existing = next[neighbor.id]
                if (existing == null || cumulative > existing) {
                    next[neighbor.id] = cumulative
                }
            }
        }
        frontier = next
        depth += 1
    }

    return result
}

private fun MemoryRelationKind.isRecallTraversable(): Boolean = when (this) {
    MemoryRelationKind.Indexes,
    MemoryRelationKind.Composes,
    MemoryRelationKind.Summarizes,
    MemoryRelationKind.Categorizes,
    MemoryRelationKind.SimilarTo,
    MemoryRelationKind.AssociatedWith,
    MemoryRelationKind.CondensedFrom,
    -> true

    // Divergence partners and deliberations travel with their hit as a unit, not as ranking
    // evidence; register edges are bookkeeping.
    MemoryRelationKind.Supersedes,
    MemoryRelationKind.Diverges,
    MemoryRelationKind.Attests,
    MemoryRelationKind.VariantOf,
    MemoryRelationKind.Deliberates,
    MemoryRelationKind.Recalled,
    // The summary tree is a view of an episode, not evidence that two memories are related.
    MemoryRelationKind.Outlines,
    -> false
}

/**
 * Lexical relevance in 0..1: BM25F normalized by the query's best possible score (0.8) and an
 * exact-phrase match (0.2). Salience, confidence, scope and recency do not add to it; they order
 * hits by rank ([fusedOrder]).
 */
private fun lexicalScore(
    weights: Map<String, Double>,
    queryLower: String,
    node: MemoryNode,
    index: MemoryRecallIndex,
): Float {
    val bm25 = index.bm25.score(node.id, weights)
    val exactBonus = if (queryLower.isNotEmpty() && index.lowerText(node).contains(queryLower)) 0.2f else 0f
    if (bm25 <= 0f && exactBonus <= 0f) return 0f
    return bm25 * 0.8f + exactBonus
}

/** The caller's terms at weight 1 (stopwords dropped unless nothing else is left); expansions at 0.4. */
private fun queryTermWeights(query: MemoryQuery): Map<String, Double> {
    val own = query.text.memoryTerms()
    val content = own.filterNot { it in RECALL_STOPWORDS }.ifEmpty { own }
    val weights = LinkedHashMap<String, Double>()
    content.forEach { weights[it] = 1.0 }
    query.expansionTerms.flatMap(String::memoryTerms).forEach { if (it !in weights && it !in RECALL_STOPWORDS) weights[it] = EXPANSION_WEIGHT }
    return weights
}

private const val EXPANSION_WEIGHT = 0.4

/**
 * ACT-R's fan effect, softened: spreading from a node with many links is damped by
 * ln(e + 8) / ln(e + links), so hubs stop flooding recall; nodes with eight links or fewer are untouched.
 */
private fun fanDamping(links: Int): Float =
    if (links <= FAN_FREE_LINKS) 1f else (kotlin.math.ln(kotlin.math.E + FAN_FREE_LINKS) / kotlin.math.ln(kotlin.math.E + links)).toFloat()

private const val FAN_FREE_LINKS = 8

/**
 * BM25F over active nodes (Robertson & Zaragoza): fields text (weight 1, b 0.75), tag aliases
 * (0.8, b 0.3) and remaining metadata (0.3, b 0.5); k1 1.2. Scores are normalized by the query's best
 * possible score, so 1.0 means every query term saturated.
 */
internal class MemoryBm25Index private constructor(accumulated: Accumulator, nodeCount: Int) {
    private class Fields(val text: Map<String, Int>, val aliases: Map<String, Int>, val meta: Map<String, Int>)

    /** The tokenizing pass, one memory at a time, so it can be run whole or in yielding chunks ([build]) with the same result. */
    private class Accumulator(size: Int) {
        val fields = HashMap<MemoryNodeId, Fields>(size * 2)
        val postings = HashMap<String, MutableList<MemoryNodeId>>()
        var textTotal = 0L
        var aliasTotal = 0L
        var metaTotal = 0L

        fun add(node: MemoryNode) {
            val text = node.text.memoryTermCounts()
            val aliases = node.metadata[TAG_ALIASES].orEmpty().memoryTermCounts()
            val meta = node.metadata.filterKeys { it !in UNINDEXED_METADATA }.values.joinToString(" ").memoryTermCounts()
            fields[node.id] = Fields(text, aliases, meta)
            textTotal += text.values.sum()
            aliasTotal += aliases.values.sum()
            metaTotal += meta.values.sum()
            (text.keys + aliases.keys + meta.keys).forEach { term -> postings.getOrPut(term) { mutableListOf() } += node.id }
        }
    }

    constructor(nodes: List<MemoryNode>) : this(Accumulator(nodes.size).also { acc -> nodes.forEach(acc::add) }, nodes.size)

    private val fields = accumulated.fields
    private val postings = accumulated.postings
    private val documents = nodeCount.coerceAtLeast(1)
    private val averageText = (accumulated.textTotal.toDouble() / documents).coerceAtLeast(1.0)
    private val averageAliases = (accumulated.aliasTotal.toDouble() / documents).coerceAtLeast(1.0)
    private val averageMeta = (accumulated.metaTotal.toDouble() / documents).coerceAtLeast(1.0)

    fun candidates(terms: Collection<String>, allowed: Set<MemoryNodeId>): Set<MemoryNodeId> =
        terms.flatMapTo(HashSet()) { postings[it].orEmpty() }.filterTo(HashSet()) { it in allowed }

    fun frequency(term: String): MemoryTermFrequency = MemoryTermFrequency(postings[term]?.size ?: 0, fields.size)

    fun idf(term: String): Double {
        val df = postings[term]?.size ?: 0
        return kotlin.math.ln(1.0 + (documents - df + 0.5) / (df + 0.5))
    }

    fun score(id: MemoryNodeId, weights: Map<String, Double>): Float {
        val node = fields[id] ?: return 0f
        var score = 0.0
        var best = 0.0
        val textLength = node.text.values.sum().toDouble()
        val aliasLength = node.aliases.values.sum().toDouble()
        val metaLength = node.meta.values.sum().toDouble()
        weights.forEach { (term, weight) ->
            val idf = idf(term)
            best += weight * idf * (K1 + 1)
            val tf = 1.0 * (node.text[term] ?: 0) / (1 - 0.75 + 0.75 * textLength / averageText) +
                0.8 * (node.aliases[term] ?: 0) / (1 - 0.3 + 0.3 * aliasLength / averageAliases) +
                0.3 * (node.meta[term] ?: 0) / (1 - 0.5 + 0.5 * metaLength / averageMeta)
            if (tf > 0) score += weight * idf * tf * (K1 + 1) / (K1 + tf)
        }
        return if (best <= 0.0) 0f else (score / best).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        const val K1 = 1.2

        /** Memories tokenized between yields: a large bank's index is built without holding its thread for the whole pass. */
        const val BUILD_CHUNK = 200

        /** The same index as `MemoryBm25Index(nodes)`, tokenized [BUILD_CHUNK] memories at a time with a yield between chunks. */
        suspend fun build(nodes: List<MemoryNode>): MemoryBm25Index {
            val acc = Accumulator(nodes.size)
            nodes.forEachIndexed { index, node ->
                acc.add(node)
                if ((index + 1) % BUILD_CHUNK == 0) kotlinx.coroutines.yield()
            }
            return MemoryBm25Index(acc, nodes.size)
        }

        /** Bookkeeping metadata whose values are ids, provenance or scores, not content. */
        val UNINDEXED_METADATA = setOf(
            "microAgentRole", "semanticSource", "salienceFeatures", TAG_KEY, TAG_SENSE, TAG_IMPLIED_BY, TAG_OBJECTS,
            TAG_ALIASES, TAG_KEYWORDS, "sourceEpisodeIds", "sourceSectionIds", "representative", "appendedFrom", "salience",
            "confidence", "collapsedRepeatedLines", "nearDuplicatesDropped", "summaryMethod", "taxonomy",
        )
    }
}

private val RECALL_STOPWORDS = setOf(
    "the", "a", "an", "to", "of", "in", "on", "at", "for", "with", "and", "or", "is", "are", "was", "were", "be", "it",
    "its", "this", "that", "by", "as", "from", "into", "do", "does", "did", "we", "you", "i", "how", "what", "why", "when",
)

/** The words a memory is found by: its text, its tag aliases and its indexed metadata, as the BM25 index reads them. */
internal fun memoryIndexTerms(node: MemoryNode): Set<String> =
    node.text.memoryTermCounts().keys +
        node.metadata[TAG_ALIASES].orEmpty().memoryTermCounts().keys +
        node.metadata.filterKeys { it !in MemoryBm25Index.UNINDEXED_METADATA }.values.joinToString(" ").memoryTermCounts().keys +
        // A tag is also found by its stored keywords (the lexicon's related words), as the keyword index finds it.
        MemoryTagKeywords.decode(node.metadata[TAG_KEYWORDS]).joinToString(" ") { it.first }.memoryTermCounts().keys

/** The words of a query, as an index of [memoryIndexTerms] holds them. */
internal fun memoryQueryTerms(text: String): Set<String> = text.memoryTermCounts().keys

private fun String.memoryTermCounts(): Map<String, Int> {
    val counts = HashMap<String, Int>()
    val token = StringBuilder()
    fun flush() {
        if (token.length > 1) counts[token.toString()] = (counts[token.toString()] ?: 0) + 1
        token.clear()
    }
    lowercase().forEach { char -> if (char.isLetterOrDigit() || char == '_' || char == '-') token.append(char) else flush() }
    flush()
    return counts
}

private fun String.memoryTerms(): List<String> {
    val terms = mutableListOf<String>()
    val token = StringBuilder()
    lowercase().forEach { char ->
        if (char.isLetterOrDigit() || char == '_' || char == '-') {
            token.append(char)
        } else if (token.isNotEmpty()) {
            if (token.length > 1) terms += token.toString()
            token.clear()
        }
    }
    if (token.length > 1) terms += token.toString()
    return terms.distinct()
}

/** The summary-tree levels above [node] (root first), as recall shows them under a hit. */
internal fun MemorySnapshot.outlineAbove(node: MemoryNode): List<MemoryNode> = MemoryRecallIndex(this).outlineFor(node)

/** Compiled once: every recall query splits its text with it. */
private val QUERY_TOKEN_BREAK = Regex("[^\\p{L}\\p{N}_-]+")

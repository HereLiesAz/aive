package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.DeviceResources
import com.hereliesaz.geministrator.ResourceLevers
import com.hereliesaz.geministrator.ResourcePolicy
import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.space
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * The [MemoryTool] the app's memory layer is handed on Android and the desktop, and the only one (docs/RUST-MEMORY-SWITCHOVER.md, slice 7). Recall
 * (free text, tags, expand, term frequency) is Rust's, read-only over the banks' SQLite files in one crossing; Kotlin still writes the banks, banks
 * deposits through [queue] and writes a missing pair summary.
 *
 * A bank with no file of its own (an in-memory store, a store in settings) is recalled through a Rust-owned temporary mirror of it
 * ([NativeBankMirror]), brought up to date before each call. A library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no fallback for that.
 *
 * Defaults (overrulable, docs/RUST-MEMORY-SWITCHOVER.md): the hashing embedder is Rust's; a model's vector for the query is made here, and the
 * memories' vectors are made and saved here; the recall budget is Rust's own, process-wide.
 */
@OptIn(ExperimentalTime::class)
internal class NativeBackedMemoryTool(
    /** The store recalled over: its [MemoryStore.physicalBanks] are the banks Rust reads. */
    private val store: MemoryStore,
    private val queue: MemoryConsolidationQueue = MemoryConsolidationQueue(store),
    private val summarizer: MemorySummarizerChain = MemorySummarizerChain(),
    private val embedder: TextEmbedder? = null,
    private val secondEmbedder: suspend () -> TextEmbedder? = { null },
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** What the device can bear now; read at each recall for the embedding batch (docs/architecture/ADAPTIVE_RESOURCES.md). */
    private val levers: () -> ResourceLevers = { DeviceResources.levers },
) : MemoryTool {

    /** A mirror per bank that has no file, by the bank's identity. */
    private val mirrors = HashMap<Any, NativeBankMirror>()

    private suspend fun banks(): List<PhysicalBank> = store.physicalBanks()

    /** The files of the banks recall reads, own first: a bank's own file, or its mirror's, brought up to date. */
    private suspend fun List<PhysicalBank>.paths(): List<String> = map { bank ->
        bank.store.bankFilePath ?: mirrorOf(bank).path()
    }

    private fun mirrorOf(bank: PhysicalBank): NativeBankMirror = synchronized(mirrors) { mirrors.getOrPut(bank.identity) { NativeBankMirror(bank.store) } }

    override suspend fun bank(request: MemoryBankRequest): MemoryQueueEntry = queue.enqueueBank(request)

    override suspend fun grip(query: MemoryQuery): MemoryRecallBundle {
        val banks = banks()
        val paths = banks.paths()
        val options = options(banks, query.text)
        return MemoryRecallBundle(query, deliver(recallLineageNatively(paths, query, options).orEmpty()))
    }

    override suspend fun grip(query: MemoryTagQuery): MemoryRecallBundle {
        val banks = banks()
        val paths = banks.paths()
        val hits = recallLineageTagsNatively(paths, query, options(banks, null)).orEmpty()
        return MemoryRecallBundle(query.asMemoryQuery(), deliver(hits))
    }

    override suspend fun termFrequency(term: String): MemoryTermFrequency {
        val banks = banks()
        val paths = banks.paths()
        return termFrequencyNatively(paths, term, options(banks, null)) ?: MemoryTermFrequency(0, 0)
    }

    override suspend fun expand(
        nodeId: MemoryNodeId,
        resolution: MemoryResolution,
        maxResults: Int,
        includeConflicts: Boolean,
    ): List<MemoryRecallHit> {
        require(maxResults > 0)
        val banks = banks()
        val paths = banks.paths()
        val hits = expandNatively(paths, nodeId, resolution, maxResults, includeConflicts, options(banks, null)).orEmpty()
        return deliver(hits)
    }

    // ---- what the native call is told -------------------------------------------------------------------------

    /**
     * The embedder and WordNet choices for a call. [text] is the query's text when the call embeds it. The embedder is asked once, as the Kotlin tool
     * would, so a model that has failed over is seen in the space it now writes (the fallback is the hashing embedder, which Rust makes itself).
     */
    private suspend fun options(banks: List<PhysicalBank>, text: String?): NativeRecallOptions {
        var kind: NativeRecallEmbedder = NativeRecallEmbedder.None
        var second: Pair<String, FloatArray>? = null
        val embedder = embedder
        if (embedder != null && text != null && text.isNotBlank()) {
            val vector = embedder.embed(listOf(text)).single()
            // Recall opens the banks read-only: a vector it makes itself (the hashing embedder's) would be made again at every start.
            saveMissingVectors(banks, embedder)
            kind = if (embedder.id.startsWith(HASHING_ID)) {
                NativeRecallEmbedder.Hashing(embedder.dimension, wordNetConcepts = embedder.id == HASHING_WORDNET_ID)
            } else {
                NativeRecallEmbedder.QueryVector(embedder.space, vector)
            }
            second = runCatchingCancellable { secondEmbedder() }.getOrNull()?.let { s ->
                runCatchingCancellable { s.space to s.embed(listOf(text)).single() }.getOrNull()
            }
        }
        return NativeRecallOptions(kind, second, MemoryLanguage.loaded, NativeVectorsEpoch.value)
    }

    /**
     * The vector of every memory, and of every tag, without one in the embedder's space is made and saved here before the recall, in the memory's own bank (a bank
     * with nowhere to save them, a shared bank, is left as it is: by a model it recalls by words). Stops when the model fails over to another space.
     * On a strained device ([ResourceLevers.embedBatch] below full) one recall embeds no more than that many, over all the banks; the rest
     * recall by words until a later recall reaches them.
     */
    private suspend fun saveMissingVectors(banks: List<PhysicalBank>, embedder: TextEmbedder) {
        val space = embedder.space
        val batch = levers().embedBatch.coerceAtLeast(1)
        var budget = if (batch < ResourcePolicy.EMBED_BATCH_FULL) batch else Int.MAX_VALUE
        for (bank in banks) {
            val saved = bank.store.vectors ?: continue
            val tried = HashSet<MemoryNodeId>()
            while (budget > 0) {
                val fresh = runCatchingCancellable { bank.store.clerkNodesWithoutVectors(space, minOf(batch, budget)) }.getOrDefault(emptyList())
                    .filter { tried.add(it.id) }
                if (fresh.isEmpty()) break
                val embedded = embedder.embed(fresh.map { it.text })
                if (embedder.space != space || embedded.size != fresh.size) return
                runCatchingCancellable {
                    saved.save(space, fresh.mapIndexed { i, node -> StoredVector(node.id.value, node.text.hashCode(), embedded[i]) })
                }
                NativeVectorsEpoch.saved()
                if (budget != Int.MAX_VALUE) budget -= fresh.size
            }
            // Words the built-in embedder has never met are near nothing, so only a model's vectors link tags.
            while (budget > 0 && !embedder.id.startsWith(HASHING_ID)) {
                val tags = runCatchingCancellable { saved.tagsWithoutVectors(space, minOf(batch, budget)) }.getOrDefault(emptyList())
                if (tags.isEmpty()) break
                val embedded = embedder.embed(tags)
                if (embedder.space != space || embedded.size != tags.size) return
                if (runCatchingCancellable { saved.linkTags(space, tags, embedded) }.isFailure) break
                if (budget != Int.MAX_VALUE) budget -= tags.size
            }
            if (bank.store.bankFilePath == null && mirrorOf(bank).syncVectors(space)) NativeVectorsEpoch.saved()
        }
    }

    // ---- what comes back --------------------------------------------------------------------------------------

    /**
     * Rust returned ids; the nodes are read from the store by key, once for the whole answer. A link whose pair summary the bank lacks gets one written
     * now (a counted violation) or, where the bank cannot take it, computed for this recall: the safety net recall has always had.
     */
    private suspend fun deliver(hits: List<NativeRecallHit>): List<MemoryRecallHit> {
        if (hits.isEmpty()) return emptyList()
        val wanted = LinkedHashSet<MemoryNodeId>()
        for (hit in hits) {
            wanted += MemoryNodeId(hit.nodeId)
            hit.conflictIds.mapTo(wanted, ::MemoryNodeId)
            hit.deliberationIds.mapTo(wanted, ::MemoryNodeId)
            hit.outlineIds.mapTo(wanted, ::MemoryNodeId)
            hit.pairs.forEach { pair -> pair.summaryId?.let { wanted += MemoryNodeId(it) } }
        }
        val nodes = store.nodesByIds(wanted).associateBy { it.id }
        val generated = missingPairSummaries(hits)
        return hits.mapNotNull { hit ->
            val node = nodes[MemoryNodeId(hit.nodeId)] ?: return@mapNotNull null
            MemoryRecallHit(
                node = node,
                score = hit.score,
                conflicts = hit.conflictIds.mapNotNull { nodes[MemoryNodeId(it)] },
                deliberations = hit.deliberationIds.mapNotNull { nodes[MemoryNodeId(it)] },
                pairSummaries = hit.pairs.mapNotNull { pair ->
                    val summary = pair.summaryId?.let { nodes[MemoryNodeId(it)] } ?: generated[MemoryEdgeId(pair.edgeId)]
                    summary?.let { MemoryPairSummary(MemoryEdgeId(pair.edgeId), MemoryRelationKind.valueOf(pair.relation), MemoryNodeId(pair.partnerId), it) }
                },
                outline = hit.outlineIds.mapNotNull { nodes[MemoryNodeId(it)] },
            )
        }
    }

    private suspend fun missingPairSummaries(hits: List<NativeRecallHit>): Map<MemoryEdgeId, MemoryNode> {
        val lacking = hits.flatMap { hit -> hit.pairs.filter { it.summaryId == null }.map { hit.nodeId to it } }
        if (lacking.isEmpty()) return emptyMap()
        val wantedIds = lacking.mapTo(HashSet()) { MemoryEdgeId(it.second.edgeId) }
        val edges = LinkedHashMap<MemoryEdgeId, MemoryEdge>()
        for ((relation, ends) in lacking.groupBy({ MemoryRelationKind.valueOf(it.second.relation) }, { listOf(MemoryNodeId(it.first), MemoryNodeId(it.second.partnerId)) })) {
            store.edgesOfRelationTouching(relation, ends.flatten().distinct()).filter { it.id in wantedIds }.forEach { edges.putIfAbsent(it.id, it) }
        }
        if (edges.isEmpty()) return emptyMap()
        summarizer.metrics.pairSummaryViolations += edges.size
        val now = nowEpochMillis()
        val generated = HashMap<MemoryEdgeId, MemoryNode>()
        runCatchingCancellable { generated += MemoryPairSummaries.ensure(store, edges.values, now, summarizer) }
        edges.values.filter { it.id !in generated }.forEach { edge ->
            // Not writable here (e.g. a read-only bank): still shown, computed for this recall.
            runCatchingCancellable { generated[edge.id] = MemoryPairSummaries.summaryFor(store.read(), edge, now, summarizer) }
        }
        return generated
    }

    internal companion object {
        const val HASHING_ID = "builtin-hash"
        const val HASHING_WORDNET_ID = "builtin-hash-wordnet"
    }
}

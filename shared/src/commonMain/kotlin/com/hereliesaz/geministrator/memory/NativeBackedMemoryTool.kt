package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.space
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Slice 2 of docs/RUST-MEMORY-SWITCHOVER.md: the [MemoryTool] the app's memory layer is handed on Android and the desktop. Recall (free text, tags,
 * expand, term frequency) is Rust's, read-only over the banks' SQLite files in one crossing; Kotlin still writes the banks, banks deposits through
 * the queue and writes a missing pair summary, as [GraphMemoryTool] does ([graph] is both its fallback and the oracle `NativeCoreParityTest` compares).
 *
 * A store with no file behind it (in memory, in settings), and the browser (no native library), use [graph]. A library that is missing or
 * from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no fallback for that.
 *
 * Defaults (overrulable, docs/RUST-MEMORY-SWITCHOVER.md): the hashing embedder is Rust's; a model's vector for the query is made here and the
 * memories' vectors are made and saved here (Rust makes none); keyed subgraph recall is not ported, so the setting is ignored here; the recall
 * budget is Rust's own, process-wide.
 */
@OptIn(ExperimentalTime::class)
internal class NativeBackedMemoryTool(
    private val graph: GraphMemoryTool,
    /** The store [graph] recalls over: its [MemoryStore.physicalBanks] are the files Rust reads. */
    private val store: MemoryStore,
    private val summarizer: MemorySummarizerChain = MemorySummarizerChain(),
    private val embedder: TextEmbedder? = null,
    private val secondEmbedder: suspend () -> TextEmbedder? = { null },
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : MemoryTool by graph {

    /** The files of the banks recall reads, own first, or null when any bank has none (or this is the browser). */
    private suspend fun nativeBanks(): List<PhysicalBank>? {
        if (!nativeRecallSupported) return null
        val banks = store.physicalBanks()
        return banks.takeIf { list -> list.isNotEmpty() && list.all { it.store.bankFilePath != null } }
    }

    private fun List<PhysicalBank>.paths(): List<String> = map { it.store.bankFilePath!! }

    override suspend fun grip(query: MemoryQuery): MemoryRecallBundle {
        val banks = nativeBanks() ?: return graph.grip(query)
        val options = options(banks, query.text)
        val hits = recallLineageNatively(banks.paths(), query, options) ?: return graph.grip(query)
        return MemoryRecallBundle(query, deliver(hits))
    }

    override suspend fun grip(query: MemoryTagQuery): MemoryRecallBundle {
        val banks = nativeBanks() ?: return graph.grip(query)
        val hits = recallLineageTagsNatively(banks.paths(), query, options(banks, null)) ?: return graph.grip(query)
        return MemoryRecallBundle(query.asMemoryQuery(), deliver(hits))
    }

    override suspend fun termFrequency(term: String): MemoryTermFrequency {
        val banks = nativeBanks() ?: return graph.termFrequency(term)
        return termFrequencyNatively(banks.paths(), term, options(banks, null)) ?: graph.termFrequency(term)
    }

    override suspend fun expand(
        nodeId: MemoryNodeId,
        resolution: MemoryResolution,
        maxResults: Int,
        includeConflicts: Boolean,
    ): List<MemoryRecallHit> {
        val banks = nativeBanks() ?: return graph.expand(nodeId, resolution, maxResults, includeConflicts)
        require(maxResults > 0)
        val hits = expandNatively(banks.paths(), nodeId, resolution, maxResults, includeConflicts, options(banks, null))
            ?: return graph.expand(nodeId, resolution, maxResults, includeConflicts)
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
            kind = if (embedder.id.startsWith(HASHING_ID)) {
                NativeRecallEmbedder.Hashing(embedder.dimension, wordNetConcepts = embedder.id == HASHING_WORDNET_ID)
            } else {
                saveMissingVectors(banks, embedder)
                NativeRecallEmbedder.QueryVector(embedder.space, vector)
            }
            second = runCatchingCancellable { secondEmbedder() }.getOrNull()?.let { s ->
                runCatchingCancellable { s.space to s.embed(listOf(text)).single() }.getOrNull()
            }
        }
        return NativeRecallOptions(kind, second, wordNetLoaded(), NativeVectorsEpoch.value)
    }

    /** Hands Rust the WordNet once Kotlin has loaded its own, so keyword matching and the hashing embedder use it in the same states. */
    private suspend fun wordNetLoaded(): Boolean {
        if (MemoryLanguageResources.loadedOrNull() == null) return false
        if (!NativeWordNet.loaded) {
            loadNativeWordNet(MemoryLanguageResources.wordNetGzipped())
            NativeWordNet.loaded = true
        }
        return true
    }

    /**
     * Rust cannot run the model, so the vector of every memory without one in the model's space is made and saved here before the recall (a bank
     * with nowhere to save them, a shared bank, has none and recalls by words). Stops when the model fails over to another space.
     */
    private suspend fun saveMissingVectors(banks: List<PhysicalBank>, embedder: TextEmbedder) {
        val space = embedder.space
        for (bank in banks) {
            val saved = bank.store.vectors ?: continue
            val tried = HashSet<MemoryNodeId>()
            while (true) {
                val fresh = runCatchingCancellable { bank.store.clerkNodesWithoutVectors(space, EMBED_BATCH) }.getOrDefault(emptyList())
                    .filter { tried.add(it.id) }
                if (fresh.isEmpty()) break
                val embedded = embedder.embed(fresh.map { it.text })
                if (embedder.space != space || embedded.size != fresh.size) return
                runCatchingCancellable {
                    saved.save(space, fresh.mapIndexed { i, node -> StoredVector(node.id.value, node.text.hashCode(), embedded[i]) })
                }
                NativeVectorsEpoch.saved()
            }
        }
    }

    // ---- what comes back --------------------------------------------------------------------------------------

    /**
     * Rust returned ids; the nodes are read from the store by key, once for the whole answer. A link whose pair summary the bank lacks gets one written
     * now (a counted violation) or, where the bank cannot take it, computed for this recall: the safety net [GraphMemoryTool] has always had.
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
                validUntilEpochMillis = hit.validUntilEpochMillis,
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

    private companion object {
        const val HASHING_ID = "builtin-hash"
        const val HASHING_WORDNET_ID = "builtin-hash-wordnet"
        const val EMBED_BATCH = 256
    }
}

/** Whether the native core holds the WordNet yet (it is handed over once). */
private object NativeWordNet {
    var loaded: Boolean = false
}

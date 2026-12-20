package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Memory is deliberately persisted outside WorkflowPersistence. The graph is append-only: there is no operation that replaces,
 * clears or removes records; the only mutable records are queue cursors/status. Graph revision compare-and-set prevents concurrent
 * consolidators from overwriting one another.
 */
interface MemoryStore {
    suspend fun read(): MemorySnapshot

    /**
     * The bank as it is now, given [previous]: an earlier [read] (or [readSince]) of this same bank. The bank is add-only, so a store that can
     * tell reads only the rows added since and shares every record [previous] already holds, instead of decoding the bank again; the result is
     * [previous] itself when the bank has not changed. Equal to [read] in content, always. The default reads the bank.
     */
    suspend fun readSince(previous: MemorySnapshot): MemorySnapshot = read()

    /** Returns false when [expectedRevision] is stale. */
    suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean

    /**
     * The memories with these ids, in no particular order; unknown ids are skipped. A pass that knows what it wants reads only that
     * (docs/architecture/BOUNDED_MEMORY.md). The default reads the snapshot; a database store overrides it with an indexed read.
     */
    suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> {
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toHashSet()
        return read().nodes.filter { it.id in wanted }
    }

    /** Up to [limit] links that start or end at [id], oldest first. Same default and override as [nodesByIds]. */
    suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> {
        if (limit <= 0) return emptyList()
        return read().edges.asSequence().filter { it.from == id || it.to == id }.take(limit).toList()
    }

    /**
     * Up to [limit] clerk-made memories that hold the most of these [terms] (see [memoryIndexTerms]), the best first: where a word search
     * starts, so recall reaches them without reading the bank. The default scans the snapshot; a database store answers from its word index.
     */
    suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> {
        if (terms.isEmpty() || limit <= 0) return emptyList()
        val wanted = terms.toHashSet()
        return read().nodes.asSequence().filter { it.kind.isClerkMemory }
            .map { it to memoryIndexTerms(it).count { term -> term in wanted } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<MemoryNode, Int>> { it.second }.thenBy { it.first.id.value })
            .take(limit).map { it.first.id }.toList()
    }

    /**
     * The clerk-made memories that hold at least one of [terms] among their indexed words ([memoryIndexTerms]) or are one of [ids], every one (no
     * limit, no ranking), in the order the bank wrote them: the candidates a neighbourhood search ranks, without scanning the bank. The index words are
     * a superset of a memory's text words, so a caller that wants text words filters the answer by them. Same default and override as [nodesByIds].
     */
    suspend fun relatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> {
        if (terms.isEmpty() && ids.isEmpty()) return emptyList()
        val wantedTerms = terms.toHashSet()
        val wantedIds = ids.toHashSet()
        return read().nodes.filter { node -> node.kind.isClerkMemory && (node.id in wantedIds || memoryIndexTerms(node).any { it in wantedTerms }) }
    }

    /** The episodes with these ids (their provenance), unknown ids skipped. Same default and override as [nodesByIds]. */
    suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> {
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toHashSet()
        return read().episodes.filter { it.id in wanted }
    }

    /** The episodes made by this source session (empty when none): the "already recorded" check, without scanning every episode. Default reads the snapshot. */
    suspend fun episodesBySource(sourceSessionId: String): List<MemoryEpisode> = read().episodes.filter { it.sourceSessionId == sourceSessionId }

    /**
     * The memories of [kinds] that came from [episodeId] (it is one of their `sourceEpisodeIds`), oldest written first: what a stage working
     * on one episode reads, without scanning every memory. Same default and override as [nodesByIds].
     */
    suspend fun nodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> =
        read().nodes.filter { episodeId in it.sourceEpisodeIds && it.kind in kinds }

    /**
     * Every link of this [relation] with a weight of at least [minWeight], oldest first: the edge rows alone, read through the relation index, with
     * no node read. Same default and override as [nodesByIds].
     */
    suspend fun edgesOfRelation(relation: MemoryRelationKind, minWeight: Float = 0f): List<MemoryEdge> =
        read().edges.filter { it.relation == relation && it.weight >= minWeight }

    /** The links of this [relation] that start or end at any of [ids], in no particular order, each once. Same default and override as [nodesByIds]. */
    suspend fun edgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> {
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toHashSet()
        return read().edges.filter { it.relation == relation && (it.from in wanted || it.to in wanted) }
    }

    /** Of these memories, the ones a `Supersedes` link in this bank replaces. Same default and override as [nodesByIds]. */
    suspend fun supersededAmong(ids: Collection<MemoryNodeId>): Set<MemoryNodeId> {
        if (ids.isEmpty()) return emptySet()
        val wanted = ids.toHashSet()
        return read().edges.asSequence().filter { it.relation == MemoryRelationKind.Supersedes && it.to in wanted }.mapTo(hashSetOf()) { it.to }
    }

    /** The sections with these ids, unknown ids skipped. Same default and override as [nodesByIds]. */
    suspend fun sectionsByIds(ids: Collection<MemorySectionId>): List<MemorySection> {
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toHashSet()
        return read().sections.filter { it.id in wanted }
    }

    /** The queue entries in this [status], oldest first, without reading the bank. Default reads the snapshot. */
    suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> = read().queue.filter { it.status == status }

    /** The id of the first memory written (a probe that the bank is not empty, and a key to ask about), without reading the bank. Default reads the snapshot. */
    suspend fun firstNodeId(): MemoryNodeId? = read().nodes.firstOrNull()?.id

    /** The store's revision without reading its records: a database store reads one row (or its cache). Default reads the snapshot. */
    suspend fun revision(): Long = read().revision

    /** Every episode id, without reading the bank's records: a database store reads one column. Default reads the snapshot. */
    suspend fun episodeIds(): List<MemoryEpisodeId> = read().episodes.map { it.id }

    /**
     * The episode ids after the first [counted] episodes, oldest first, when the episode at position [counted] (1-based) is [last]
     * (or [counted] is 0); null when the bank no longer starts as it did (a restore replaced it). A database store reads only the
     * tail, never the whole column. Default reads every id.
     */
    suspend fun episodeIdsAfter(counted: Int, last: MemoryEpisodeId?): List<MemoryEpisodeId>? {
        val ids = episodeIds()
        return if (counted > ids.size || (counted > 0 && ids[counted - 1] != last)) null else ids.drop(counted)
    }

    /** Whether this store answers the keyed reads above from indexes, so recall may work from entry points ([GraphMemoryTool]'s subgraph path). */
    val supportsKeyedRecall: Boolean get() = false

    /** How many clerk-made memories the bank holds. */
    suspend fun memoryCount(): Int = read().nodes.count { it.kind.isClerkMemory }

    /** How many clerk-made memories hold [term], or null when this store cannot say without reading the bank. */
    suspend fun termMemoryCount(term: String): Int? = null

    /**
     * A page of clerk-made memories, newest first ([limit] from [offset]): what a pass that wants "the newest ones it has not seen" reads, without
     * reading the bank. The default sorts the snapshot; a database store answers from its table.
     */
    suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> {
        if (limit <= 0 || offset < 0) return emptyList()
        return read().nodes.asSequence().filter { it.kind.isClerkMemory }
            .sortedWith(compareByDescending<MemoryNode> { it.createdAtEpochMillis }.thenBy { it.id.value }).drop(offset).take(limit).toList()
    }

    /** Up to [limit] clerk-made memories with no saved vector in [space]: what recall still has to embed. */
    suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> {
        val saved = vectors ?: return emptyList()
        if (limit <= 0) return emptyList()
        val missing = ArrayList<MemoryNode>()
        for (node in read().nodes) {
            if (missing.size >= limit) break
            if (node.kind.isClerkMemory && saved.fetch(space, listOf(node.id.value)).isEmpty()) missing += node
        }
        return missing
    }

    /**
     * The SQLite file this store keeps its bank in, when it has one (the desktop and Android databases): the path Rust is handed to read the bank
     * (docs/RUST-MEMORY-SWITCHOVER.md). Null for a store with no file (in memory, in settings, the browser's), which Rust cannot read.
     */
    val bankFilePath: String? get() = null

    /** Where recall keeps the vectors it made for this bank's memories (a cache of work, see [MemoryVectorStore]); null when the store keeps none. */
    val vectors: MemoryVectorStore? get() = null

    /**
     * The physical banks this store reads, own bank first: one for a bank, the workflow's own and every ancestor's for a lineage view. Recall builds
     * its index once per physical bank and shares it between every view that reads the bank (docs/architecture/BOUNDED_MEMORY.md), so a wrapper
     * must hand on its inner store's banks, and a bank must have one [PhysicalBank.identity] however it is reached.
     */
    suspend fun physicalBanks(): List<PhysicalBank> = listOf(PhysicalBank(this, this))
}

/**
 * A store holding a connection (a database) that can be released when idle and reopened later from the same
 * place. Only such a store may be closed by [MemoryBanks]; one that keeps its data in memory must not be.
 */
interface ClosableMemoryStore : MemoryStore {
    fun close()
}

class InMemoryMemoryStore(
    initial: MemorySnapshot = MemorySnapshot(),
    /** A workflow's own records in a lineage bank: may reference its ancestors' records (see [LineageMemoryStore]). */
    private val allowExternalReferences: Boolean = false,
    /** The vectors recall saves for this bank; null (the default) keeps none, as before. */
    override val vectors: MemoryVectorStore? = null,
) : MemoryStore {
    override val supportsKeyedRecall: Boolean get() = true

    private val mutex = Mutex()
    private var snapshot = initial
    private var ids = MemoryIdIndex(initial, allowExternalReferences)

    override suspend fun read(): MemorySnapshot = mutex.withLock { snapshot }

    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean =
        mutex.withLock {
            if (snapshot.revision != expectedRevision) return@withLock false
            snapshot = snapshot.applyMutation(mutation, ids)
            true
        }

}

class MemoryStoreCorruptionException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Persists the graph in [Settings] as a compacted snapshot plus an append-only mutation log.
 *
 * The decoded snapshot is kept in memory, so reads cost nothing and a commit encodes only its own
 * mutation. Every [compactEvery] commits the log is folded into the snapshot. Each log entry records
 * the revision it produces; on load, entries already contained in the snapshot are skipped, so a
 * crash between writing a compacted snapshot and clearing the log cannot apply a mutation twice.
 *
 * One instance per [storageKey] per process: the cache assumes nothing else writes those keys.
 */
class SettingsMemoryStore(
    private val settings: Settings,
    private val storageKey: String = DEFAULT_STORAGE_KEY,
    private val json: Json = defaultJson,
    private val compactEvery: Int = DEFAULT_COMPACT_EVERY,
    /** A workflow's own records in a lineage bank: may reference its ancestors' records (see [LineageMemoryStore]). */
    private val allowExternalReferences: Boolean = false,
) : MemoryStore {
    private val mutex = Mutex()
    private var cached: MemorySnapshot? = null
    private var ids: MemoryIdIndex? = null
    private var logSize: Int = 0

    init {
        require(compactEvery > 0)
    }

    override suspend fun read(): MemorySnapshot = mutex.withLock { loadUnlocked() }

    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean =
        mutex.withLock {
            val current = loadUnlocked()
            if (current.revision != expectedRevision) return@withLock false
            val next = current.applyMutation(mutation, requireNotNull(ids))
            try {
                if (logSize + 1 >= compactEvery) {
                    writeCompacted(next)
                } else {
                    settings.putString(
                        logKey(logSize),
                        json.encodeToString(MemoryLogEntry.serializer(), MemoryLogEntry(next.revision, mutation)),
                    )
                    logSize += 1
                    settings.putInt(logCountKey, logSize)
                }
            } catch (failure: Throwable) {
                // The index already holds the new IDs; reload both from what was persisted on next use.
                cached = null
                ids = null
                throw failure
            }
            cached = next
            true
        }

    private fun loadUnlocked(): MemorySnapshot {
        cached?.let { return it }
        val base = try {
            settings.getStringOrNull(storageKey)?.let { json.decodeFromString(MemorySnapshot.serializer(), it) }
                ?: MemorySnapshot()
        } catch (failure: Exception) {
            throw MemoryStoreCorruptionException(
                "Memory persistence data is unreadable and must be repaired.",
                failure,
            )
        }
        logSize = settings.getInt(logCountKey, 0)
        var snapshot = base
        val replayIds = MemoryIdIndex(base, allowExternalReferences)
        for (index in 0 until logSize) {
            val encoded = settings.getStringOrNull(logKey(index)) ?: throw MemoryStoreCorruptionException(
                "Memory log entry $index of $logSize is missing.",
            )
            val entry = try {
                json.decodeFromString(MemoryLogEntry.serializer(), encoded)
            } catch (failure: Exception) {
                throw MemoryStoreCorruptionException("Memory log entry $index is unreadable.", failure)
            }
            if (entry.revision <= snapshot.revision) continue
            snapshot = snapshot.applyMutation(entry.mutation, replayIds)
            if (snapshot.revision != entry.revision) {
                throw MemoryStoreCorruptionException(
                    "Memory log entry $index produces revision ${snapshot.revision}, expected ${entry.revision}.",
                )
            }
        }
        cached = snapshot
        ids = replayIds
        return snapshot
    }

    private fun writeCompacted(snapshot: MemorySnapshot) {
        settings.putString(storageKey, json.encodeToString(MemorySnapshot.serializer(), snapshot))
        clearLog()
    }

    private fun clearLog() {
        val count = settings.getInt(logCountKey, 0)
        settings.remove(logCountKey)
        for (index in 0 until maxOf(count, logSize)) settings.remove(logKey(index))
        logSize = 0
    }

    private val logCountKey get() = "$storageKey.log.count"

    private fun logKey(index: Int) = "$storageKey.log.$index"

    companion object {
        const val DEFAULT_STORAGE_KEY: String = "aive.memory.persistence.v1"
        const val DEFAULT_COMPACT_EVERY: Int = 256

        val defaultJson: Json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            allowStructuredMapKeys = true
            classDiscriminator = "type"
        }

        fun createDefault(): SettingsMemoryStore = SettingsMemoryStore(Settings())
    }
}

@Serializable
private data class MemoryLogEntry(
    val revision: Long,
    val mutation: MemoryStoreMutation,
)

/**
 * IDs already in the graph, kept alongside a store's snapshot so a commit validates in proportion to
 * its own size rather than rebuilding every set. Only [applyMutation] updates it, and only after the
 * whole mutation has validated.
 */
internal class MemoryIdIndex(snapshot: MemorySnapshot, val allowExternalReferences: Boolean = false) {
    val episodes: MutableSet<MemoryEpisodeId> = snapshot.episodes.mapTo(hashSetOf()) { it.id }
    val sections: MutableSet<MemorySectionId> = snapshot.sections.mapTo(hashSetOf()) { it.id }
    val nodes: MutableSet<MemoryNodeId> = snapshot.nodes.mapTo(hashSetOf()) { it.id }
    val edges: MutableSet<MemoryEdgeId> = snapshot.edges.mapTo(hashSetOf()) { it.id }
}

/**
 * Checks a whole graph about to replace a store's (an import): IDs unique per kind, every reference
 * resolvable within the graph or [external] (records the store may cite but does not hold, such as a
 * lineage's ancestors), and queue entries pointing at the graph's own episodes with unique sequences.
 * Throws [IllegalArgumentException] naming the first problem.
 */
internal fun MemorySnapshot.requireConsistentGraph(external: MemoryIdIndex? = null) {
    fun <T> requireUnique(kind: String, values: List<T>, label: (T) -> String) {
        val seen = hashSetOf<T>()
        values.forEach { value -> require(seen.add(value)) { "Memory $kind ${label(value)} appears more than once" } }
    }
    requireUnique("episode", episodes.map { it.id }) { it.value }
    requireUnique("section", sections.map { it.id }) { it.value }
    requireUnique("node", nodes.map { it.id }) { it.value }
    requireUnique("edge", edges.map { it.id }) { it.value }
    requireUnique("queue entry", queue.map { it.id }) { it.value }
    requireUnique("queue sequence", queue.map { it.sequence }) { it.toString() }

    val episodeIds = episodes.mapTo(hashSetOf()) { it.id }
    val sectionIds = sections.mapTo(hashSetOf()) { it.id }
    val nodeIds = nodes.mapTo(hashSetOf()) { it.id }
    fun episodeKnown(id: MemoryEpisodeId) = id in episodeIds || external?.episodes?.contains(id) == true
    fun sectionKnown(id: MemorySectionId) = id in sectionIds || external?.sections?.contains(id) == true
    fun nodeKnown(id: MemoryNodeId) = id in nodeIds || external?.nodes?.contains(id) == true

    sections.forEach { section ->
        require(episodeKnown(section.episodeId)) {
            "Memory section ${section.id.value} references missing episode ${section.episodeId.value}"
        }
    }
    nodes.forEach { node ->
        require(node.sourceEpisodeIds.all(::episodeKnown)) { "Memory node ${node.id.value} references a missing episode" }
        require(node.sourceSectionIds.all(::sectionKnown)) { "Memory node ${node.id.value} references a missing section" }
    }
    edges.forEach { edge ->
        require(nodeKnown(edge.from) && nodeKnown(edge.to)) { "Memory edge ${edge.id.value} references a missing node" }
    }
    queue.forEach { entry ->
        require(entry.episodeId in episodeIds) {
            "Memory queue entry ${entry.id.value} references missing episode ${entry.episodeId.value}"
        }
    }
}

private fun MemorySnapshot.applyMutation(mutation: MemoryStoreMutation): MemorySnapshot =
    applyMutation(mutation, MemoryIdIndex(this))

internal fun MemorySnapshot.applyMutation(mutation: MemoryStoreMutation, ids: MemoryIdIndex): MemorySnapshot {
    val newEpisodes = hashSetOf<MemoryEpisodeId>()
    mutation.episodesToAdd.forEach { episode ->
        require(episode.id !in ids.episodes && newEpisodes.add(episode.id)) {
            "Memory episode ${episode.id.value} already exists"
        }
    }
    fun episodeKnown(id: MemoryEpisodeId) = id in ids.episodes || id in newEpisodes
    // A lineage bank's own store may point at its ancestors' records; the lineage view checks those.
    val external = ids.allowExternalReferences

    val newSections = hashSetOf<MemorySectionId>()
    mutation.sectionsToAdd.forEach { section ->
        require(section.id !in ids.sections && newSections.add(section.id)) {
            "Memory section ${section.id.value} already exists"
        }
        require(external || episodeKnown(section.episodeId)) {
            "Memory section ${section.id.value} references missing episode ${section.episodeId.value}"
        }
    }

    val newNodes = hashSetOf<MemoryNodeId>()
    mutation.nodesToAdd.forEach { node ->
        require(node.id !in ids.nodes && newNodes.add(node.id)) { "Memory node ${node.id.value} already exists" }
        require(external || node.sourceEpisodeIds.all(::episodeKnown)) {
            "Memory node ${node.id.value} references a missing episode"
        }
        require(external || node.sourceSectionIds.all { it in ids.sections || it in newSections }) {
            "Memory node ${node.id.value} references a missing section"
        }
    }

    // A memory never grows: a rewrite must be smaller than the predecessor it supersedes.
    requireRewritesShrink(mutation)

    val newEdges = hashSetOf<MemoryEdgeId>()
    mutation.edgesToAdd.forEach { edge ->
        require(edge.id !in ids.edges && newEdges.add(edge.id)) { "Memory edge ${edge.id.value} already exists" }
        require(external || (edge.from in ids.nodes || edge.from in newNodes) && (edge.to in ids.nodes || edge.to in newNodes)) {
            "Memory edge ${edge.id.value} references a missing node"
        }
    }

    val nextQueue = queue.toMutableList()
    mutation.queueUpserts.forEach { entry ->
        require(episodeKnown(entry.episodeId)) {
            "Memory queue entry ${entry.id.value} references missing episode ${entry.episodeId.value}"
        }
        val index = nextQueue.indexOfFirst { it.id == entry.id }
        if (index < 0) {
            require(nextQueue.none { it.sequence == entry.sequence }) {
                "Memory queue sequence ${entry.sequence} already exists"
            }
            nextQueue += entry
        } else {
            require(nextQueue[index].sequence == entry.sequence) {
                "Memory queue sequence is immutable"
            }
            nextQueue[index] = entry
        }
    }

    ids.episodes += newEpisodes
    ids.sections += newSections
    ids.nodes += newNodes
    ids.edges += newEdges
    return copy(
        revision = revision + 1,
        declinedCondensations = (declinedCondensations + mutation.condensationDeclinesToAdd).distinct(),
        episodes = episodes + mutation.episodesToAdd,
        sections = sections + mutation.sectionsToAdd,
        nodes = nodes + mutation.nodesToAdd,
        edges = edges + mutation.edgesToAdd,
        queue = nextQueue.sortedBy(MemoryQueueEntry::sequence),
    )
}

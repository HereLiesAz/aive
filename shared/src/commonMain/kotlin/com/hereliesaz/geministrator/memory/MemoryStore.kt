package com.hereliesaz.geministrator.memory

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

    /** The sections with these ids, unknown ids skipped. Same default and override as [nodesByIds]. */
    suspend fun sectionsByIds(ids: Collection<MemorySectionId>): List<MemorySection> {
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toHashSet()
        return read().sections.filter { it.id in wanted }
    }

    /** The sections of [episodeId], in the order they were written. Same default and override as [nodesByIds]. */
    suspend fun sectionsInEpisode(episodeId: MemoryEpisodeId): List<MemorySection> = read().sections.filter { it.episodeId == episodeId }

    /**
     * The tags any of [words] names, each once: a word (or a phrase), in lower case, names a tag by one of its words or by all of its text
     * ([MemoryTagWords]). What a cue looks its words up in. Same default and override as [nodesByIds].
     */
    suspend fun tagsByWords(words: Collection<String>): List<MemoryNode> {
        if (words.isEmpty()) return emptyList()
        val wanted = words.toHashSet()
        return read().nodes.filter { it.kind in MemoryTagWords.TAG_KINDS && MemoryTagWords.of(it.text).any(wanted::contains) }
    }

    /** The highest sequence a queue entry of any status has; 0 when nothing was ever queued. Default reads the snapshot. */
    suspend fun lastQueueSequence(): Long = read().queue.maxOfOrNull(MemoryQueueEntry::sequence) ?: 0L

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
     * (docs/archive/RUST-MEMORY-SWITCHOVER.md). Null for a store with no file (in memory, in settings), which Rust cannot read.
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

/** The queue entries that are not done, oldest first, without reading the bank. */
internal suspend fun MemoryStore.unfinishedQueue(): List<MemoryQueueEntry> =
    MemoryQueueStatus.entries.filter { it != MemoryQueueStatus.Complete }.flatMap { queueEntries(it) }.sortedBy(MemoryQueueEntry::sequence)

/** The queue entry [matches] picks, if there is one: those that are not done are asked first, and there are few of them. */
internal suspend fun MemoryStore.queueEntry(matches: (MemoryQueueEntry) -> Boolean): MemoryQueueEntry? =
    unfinishedQueue().firstOrNull(matches) ?: queueEntries(MemoryQueueStatus.Complete).firstOrNull(matches)

/**
 * A store holding a connection (a database) that can be released when idle and reopened later from the same
 * place. Only such a store may be closed by [MemoryBanks]; one that keeps its data in memory must not be.
 */
interface ClosableMemoryStore : MemoryStore {
    fun close()
}

class MemoryStoreCorruptionException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** The codec of a bank's stored records (the JSON bodies Rust returns and takes) and the key the lineage and the bank registry keep their state under. */
object MemoryPersistence {
    const val DEFAULT_STORAGE_KEY: String = "aive.memory.persistence.v1"

    val defaultJson: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        allowStructuredMapKeys = true
        classDiscriminator = "type"
    }
}

/**
 * IDs a graph may cite without holding them (a lineage's ancestors' records), for [requireConsistentGraph].
 */
internal class MemoryIdIndex(snapshot: MemorySnapshot, val allowExternalReferences: Boolean = false) {
    val episodes: MutableSet<MemoryEpisodeId> = snapshot.episodes.mapTo(hashSetOf()) { it.id }
    val sections: MutableSet<MemorySectionId> = snapshot.sections.mapTo(hashSetOf()) { it.id }
    val nodes: MutableSet<MemoryNodeId> = snapshot.nodes.mapTo(hashSetOf()) { it.id }
    val edges: MutableSet<MemoryEdgeId> = snapshot.edges.mapTo(hashSetOf()) { it.id }
}

/** The records this graph cites that [stores] hold, read by key: what [requireConsistentGraph] may take as known outside the graph. */
internal suspend fun MemorySnapshot.citedIn(stores: List<MemoryStore>): MemorySnapshot {
    val episodeIds = sections.mapTo(hashSetOf()) { it.episodeId }.apply { nodes.forEach { addAll(it.sourceEpisodeIds) } }
    episodes.forEach { episodeIds -= it.id }
    val sectionIds = nodes.flatMapTo(hashSetOf()) { it.sourceSectionIds }
    sections.forEach { sectionIds -= it.id }
    val nodeIds = edges.flatMapTo(hashSetOf()) { listOf(it.from, it.to) }
    tagged.forEach { tag -> nodeIds += tag.tag; tag.memories.keys.mapTo(nodeIds, ::MemoryNodeId) }
    nodes.forEach { nodeIds -= it.id }
    return MemorySnapshot(
        episodes = stores.flatMap { it.episodesByIds(episodeIds) },
        sections = stores.flatMap { it.sectionsByIds(sectionIds) },
        nodes = stores.flatMap { it.nodesByIds(nodeIds) },
    )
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
    tagged.forEach { tag ->
        require(nodeKnown(tag.tag) && tag.memories.keys.all { nodeKnown(MemoryNodeId(it)) }) { "${tag.tag.value} references a missing node" }
    }
    queue.forEach { entry ->
        require(entry.episodeId in episodeIds) {
            "Memory queue entry ${entry.id.value} references missing episode ${entry.episodeId.value}"
        }
    }
}

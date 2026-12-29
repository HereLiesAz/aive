package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a chat's word that is in a tag scores: a little under an exact tag search, as recall scores it. */
internal const val KEYWORD_RELEVANCE = 0.9f

/**
 * The cue trigger table of one memory bank, held ready: a word or a phrase, in lower case, to the tags it fires. A tag is found by its own
 * text and by each word of it, and by nothing else. Built on first use, then updated the instant a tag is committed through
 * [KeywordTriggeringStore]; a store revision it did not see (a write that bypassed the layer, a replace) rebuilds it. What is delivered is
 * always the tag.
 */
internal class MemoryKeywordTriggers : KeywordMatcher {
    private val mutex = Mutex()
    private val table = HashMap<String, LinkedHashMap<MemoryNodeId, MemoryNode>>()
    /** Store revision the table reflects; null until built or after a replace. */
    private var revision: Long? = null

    /** The table is current when the bank's revision is the one it reflects, which is one cheap read; the bank is read whole only when it is not. */
    suspend fun ensureCurrent(bank: MemoryStore) {
        val current = bank.revision()
        if (mutex.withLock { revision == current }) return
        val snapshot = bank.read()
        mutex.withLock {
            if (revision == snapshot.revision) return@withLock
            table.clear()
            snapshot.nodes.forEach(::addLocked)
            revision = snapshot.revision
        }
    }

    /** A successful commit at [expectedRevision]: its new tags join the table at once. */
    suspend fun committed(expectedRevision: Long, nodes: List<MemoryNode>) = mutex.withLock {
        if (revision != expectedRevision) {
            revision = null
            return@withLock
        }
        nodes.forEach(::addLocked)
        revision = expectedRevision + 1
    }

    /** The tags [keys] fire, each once. */
    override suspend fun match(keys: Collection<String>): Map<MemoryNodeId, MemoryNode> = mutex.withLock {
        val out = LinkedHashMap<MemoryNodeId, MemoryNode>()
        keys.forEach { key -> table[key]?.let(out::putAll) }
        out
    }

    suspend fun keywords(): Set<String> = mutex.withLock { table.keys.toSet() }

    private fun addLocked(node: MemoryNode) {
        if (node.kind != MemoryNodeKind.NounTag && node.kind != MemoryNodeKind.VerbTag) return
        val words = tokens(node.text)
        if (words.isEmpty()) return
        (words.filter { it.length > 1 } + words.joinToString(" ")).forEach { key ->
            table.getOrPut(key) { LinkedHashMap() }[node.id] = node
        }
    }

    companion object {
        private val WORD_BREAK = Regex("[^\\p{L}\\p{N}_-]+")

        fun tokens(text: String): List<String> = text.lowercase().split(WORD_BREAK).filter(String::isNotEmpty)

        /** Lookup keys for [text]: its words (minus [dropWord], the stopword/common-word filter) and every adjacent 2- and 3-word phrase, as-is. */
        inline fun keys(text: String, dropWord: (String) -> Boolean): List<String> {
            val words = tokens(text)
            val phrases = (2..3).flatMap { n -> words.windowed(n).map { it.joinToString(" ") } }
            return (words.filterNot(dropWord) + phrases).distinct()
        }
    }
}

/** What a cue's words are looked up in: one bank's trigger table, or a lineage's banks composed. */
internal interface KeywordMatcher {
    suspend fun match(keys: Collection<String>): Map<MemoryNodeId, MemoryNode>
}

/**
 * A lineage's cue trigger table: its physical banks' tables ([MemoryKeywordTriggers], one per bank, own bank first, each rebuilt only when
 * its own bank changes) read together at query time.
 */
internal class ComposedKeywordTriggers(private val tables: List<MemoryKeywordTriggers>) : KeywordMatcher {
    override suspend fun match(keys: Collection<String>): Map<MemoryNodeId, MemoryNode> {
        val out = LinkedHashMap<MemoryNodeId, MemoryNode>()
        tables.forEach { table -> table.match(keys).forEach { (id, tag) -> if (id !in out) out[id] = tag } }
        return out
    }
}

/** The layer's store, telling [triggers] of every tag it commits. */
internal class KeywordTriggeringStore(private val inner: MemoryStore, private val triggers: MemoryKeywordTriggers) : MemoryStore {
    override suspend fun read(): MemorySnapshot = inner.read()

    override val vectors: MemoryVectorStore? get() = inner.vectors

    override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> = inner.nodesByIds(ids)

    override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> = inner.edgesTouching(id, limit)

    override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> = inner.candidatesByTerms(terms, limit)

    override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> = inner.episodesByIds(ids)
    override suspend fun episodeIds(): List<MemoryEpisodeId> = inner.episodeIds()
    override suspend fun episodeIdsAfter(counted: Int, last: MemoryEpisodeId?): List<MemoryEpisodeId>? = inner.episodeIdsAfter(counted, last)
    override suspend fun revision(): Long = inner.revision()
    override suspend fun firstNodeId(): MemoryNodeId? = inner.firstNodeId()
    override suspend fun sectionsByIds(ids: Collection<MemorySectionId>): List<MemorySection> = inner.sectionsByIds(ids)
    override suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> = inner.queueEntries(status)
    override suspend fun episodesBySource(sourceSessionId: String): List<MemoryEpisode> = inner.episodesBySource(sourceSessionId)
    override suspend fun nodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> = inner.nodesInEpisode(episodeId, kinds)
    override suspend fun relatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> = inner.relatedCandidates(terms, ids)
    override suspend fun edgesOfRelation(relation: MemoryRelationKind, minWeight: Float): List<MemoryEdge> = inner.edgesOfRelation(relation, minWeight)
    override suspend fun edgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> = inner.edgesOfRelationTouching(relation, ids)

    override suspend fun memoryCount(): Int = inner.memoryCount()

    override suspend fun termMemoryCount(term: String): Int? = inner.termMemoryCount(term)

    override suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> = inner.recentClerkNodes(limit, offset)

    override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> = inner.clerkNodesWithoutVectors(space, limit)

    override suspend fun physicalBanks(): List<PhysicalBank> = inner.physicalBanks()

    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean =
        inner.commit(expectedRevision, mutation).also { ok -> if (ok) triggers.committed(expectedRevision, mutation.nodesToAdd) }

}

package com.hereliesaz.geministrator.memory

import kotlin.concurrent.Volatile

/**
 * One physical memory bank as a recall reads it: a stable [identity] (the same bank is the same identity however it is reached, through a
 * workflow's lineage view or as another workflow's read-only neighbour) and the [store] to read it from.
 */
class PhysicalBank(val identity: Any, val store: MemoryStore)

/**
 * What recall derives from ONE physical bank at one revision, built once and shared by every lineage view and read-only reader that reads the
 * bank (docs/architecture/BOUNDED_MEMORY.md). Everything here is local to the bank: a descendant's records never change it, because the bank is
 * add-only and its revision names exactly what it holds. What depends on other banks (which memories are superseded, which links join two
 * banks, the BM25 statistics over the whole lineage) is composed at query time by [MemoryRecallIndex], never stored here.
 */
internal class BankRecall private constructor(val snapshot: MemorySnapshot, val identity: Any, prior: BankRecall?) {
    constructor(snapshot: MemorySnapshot, identity: Any = Any()) : this(snapshot, identity, null)

    val revision: Long get() = snapshot.revision

    // With a [prior] (this bank at an earlier revision, see [advanced]) the maps start from its and take only the rows added since: the bank is add-only.
    val nodesById: Map<MemoryNodeId, MemoryNode> = if (prior == null) snapshot.nodes.associateBy(MemoryNode::id) else {
        HashMap(prior.nodesById).also { map -> for (i in prior.snapshot.nodes.size until snapshot.nodes.size) snapshot.nodes[i].let { map[it.id] = it } }
    }
    val episodesById: Map<MemoryEpisodeId, MemoryEpisode> = if (prior == null) snapshot.episodes.associateBy(MemoryEpisode::id) else {
        HashMap(prior.episodesById).also { map -> for (i in prior.snapshot.episodes.size until snapshot.episodes.size) snapshot.episodes[i].let { map[it.id] = it } }
    }

    /** The memories this bank's own `Supersedes` links point at; a descendant's links are in the descendant's bank. */
    val supersededTo: Set<MemoryNodeId> = if (prior == null) {
        snapshot.edges.filter { it.relation == MemoryRelationKind.Supersedes }.mapTo(hashSetOf()) { it.to }
    } else {
        HashSet(prior.supersededTo).also { set ->
            for (i in prior.snapshot.edges.size until snapshot.edges.size) snapshot.edges[i].let { if (it.relation == MemoryRelationKind.Supersedes) set += it.to }
        }
    }

    /**
     * This bank's index at [next], a later read of the same bank, without tokenizing what is already indexed: the maps and the BM25 postings start
     * from this one's and take only the added rows. Null when [next] is not this bank's snapshot plus rows (a restore replaced it): build it whole.
     * Equal in every answer to `BankRecall(next)`; this one stays valid for the views that still read it.
     */
    fun advanced(next: MemorySnapshot): BankRecall? {
        val old = snapshot
        if (next === old) return this
        if (next.nodes.size < old.nodes.size || next.edges.size < old.edges.size || next.episodes.size < old.episodes.size) return null
        if (old.nodes.isNotEmpty() && next.nodes[old.nodes.size - 1].id != old.nodes.last().id) return null
        if (old.edges.isNotEmpty() && next.edges[old.edges.size - 1].id != old.edges.last().id) return null
        if (old.episodes.isNotEmpty() && next.episodes[old.episodes.size - 1].id != old.episodes.last().id) return null
        return BankRecall(next, identity, this)
    }

    @Volatile
    private var prepared: MemoryBm25Index? = prior?.let { before ->
        before.bm25.advancedBy(snapshot.nodes.subList(before.snapshot.nodes.size, snapshot.nodes.size).filter { it.kind.isClerkMemory })
    }
    private val onePass: MemoryBm25Index by lazy { MemoryBm25Index(clerkNodes()) }

    /** BM25 over every clerk-made memory of this bank (superseded ones too: a lineage view masks them at query time). */
    val bm25: MemoryBm25Index get() = prepared ?: onePass

    private fun clerkNodes(): List<MemoryNode> = snapshot.nodes.filter { it.kind.isClerkMemory }

    /** Tokenizes the bank in yielding chunks, so a large bank's first recall does not hold its thread for the whole pass. */
    suspend fun prepare() { if (prepared == null) prepared = MemoryBm25Index.build(clerkNodes()) }

    /** Every link by each of its two ends, in the bank's link order (a link from a memory to itself is listed twice, as both ends). */
    val edgesAt: Map<MemoryNodeId, List<MemoryEdge>> by lazy {
        HashMap<MemoryNodeId, MutableList<MemoryEdge>>().also { at ->
            snapshot.edges.forEach { edge ->
                at.getOrPut(edge.from) { ArrayList(2) } += edge
                at.getOrPut(edge.to) { ArrayList(2) } += edge
            }
        }
    }

    /** The ids of this bank's links, so a view can tell a link an earlier bank already holds. */
    val edgeIds: Set<MemoryEdgeId> by lazy { snapshot.edges.mapTo(HashSet(snapshot.edges.size * 2)) { it.id } }

    /** The links that join their members through a hub (see [EDGE_GROUP]), in link order. */
    val groupEdges: List<MemoryEdge> by lazy {
        snapshot.edges.filter { it.relation.isRecallTraversable() && it.metadata[EDGE_GROUP]?.isNotBlank() == true }
    }

    /** [groupEdges] by hub key. */
    val groupEdgesByKey: Map<String, List<MemoryEdge>> by lazy { groupEdges.groupBy { groupKeyOf(it) } }

    /** The pair summary of each link, by the link's id (the last written wins, as in a merged bank). */
    val pairSummaries: Map<String, MemoryNode> by lazy {
        snapshot.nodes.filter { it.kind == MemoryNodeKind.PairSummary }.mapNotNull { node -> node.metadata[PAIR_OF]?.let { it to node } }.toMap()
    }

    /** For each section, the leaf of the summary tree that covers it with the smallest id. */
    val outlineLeafBySection: Map<MemorySectionId, MemoryNode> by lazy {
        snapshot.nodes.filter { it.kind == MemoryNodeKind.Outline && it.metadata[OUTLINE_LEAF] == "true" }
            .sortedBy { it.id.value }
            .flatMap { leaf -> leaf.sourceSectionIds.map { it to leaf } }
            .distinctBy { it.first }
            .toMap()
    }

    /** Tag memories that carry keywords (a keyword's weight may be zero, which still makes the table non-empty), and each keyword's tags with their best weight. */
    private class Keywords(val tagIds: List<MemoryNodeId>, val postings: Map<String, Map<MemoryNodeId, Float>>)

    private val keywords: Keywords by lazy {
        val postings = HashMap<String, MutableMap<MemoryNodeId, Float>>()
        val tagIds = ArrayList<MemoryNodeId>()
        snapshot.nodes.forEach { node ->
            if (node.kind != MemoryNodeKind.NounTag && node.kind != MemoryNodeKind.VerbTag) return@forEach
            val decoded = MemoryTagKeywords.decode(node.metadata[TAG_KEYWORDS])
            if (decoded.isNotEmpty()) tagIds += node.id
            decoded.forEach { (term, weight) ->
                val tags = postings.getOrPut(term) { HashMap() }
                if (weight > (tags[node.id] ?: 0f)) tags[node.id] = weight
            }
        }
        Keywords(tagIds, postings)
    }
    val keywordTagIds: List<MemoryNodeId> get() = keywords.tagIds
    fun keywordTags(term: String): Map<MemoryNodeId, Float>? = keywords.postings[term]

    /** What each memory indexes (`Indexes` links, from the tag to the memory). */
    val indexedBy: Map<MemoryNodeId, List<MemoryNodeId>> by lazy {
        HashMap<MemoryNodeId, MutableList<MemoryNodeId>>().also { indexed ->
            snapshot.edges.forEach { edge ->
                if (edge.relation == MemoryRelationKind.Indexes) indexed.getOrPut(edge.from) { ArrayList() } += edge.to
            }
        }
    }

    companion object {
        /** A bank's index with its BM25 tokenized in yielding chunks. */
        suspend fun build(snapshot: MemorySnapshot, identity: Any = Any()): BankRecall = BankRecall(snapshot, identity).also { it.prepare() }

        fun groupKeyOf(edge: MemoryEdge): String = "${edge.metadata["basis"].orEmpty()}|${edge.metadata[EDGE_GROUP].orEmpty()}"
    }
}

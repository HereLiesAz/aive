package com.hereliesaz.geministrator.memory

/** One level of an episode's summary tree as the Memory screen lists it (depth-first, root first). */
data class MemoryOutlineRow(val node: MemoryNode, val level: Int, val leaf: Boolean)

/** A link of a memory and what it goes to. */
data class MemoryLinkRow(val edge: MemoryEdge, val partner: MemoryNode)

/** A copy of [MemorySummaryMetrics] taken when the Memory screen was last published. */
data class MemorySummaryMetricsView(
    val embeddingCalls: Int = 0,
    val embeddingFailures: Int = 0,
    val summaries: Int = 0,
    val millis: Long = 0,
    val treeNodes: Int = 0,
    val byEngine: Map<String, Int> = emptyMap(),
) {
    companion object {
        fun of(metrics: MemorySummaryMetrics) = MemorySummaryMetricsView(
            embeddingCalls = metrics.embeddingCalls,
            embeddingFailures = metrics.embeddingFailures,
            summaries = metrics.summaries,
            millis = metrics.millis,
            treeNodes = metrics.treeNodes,
            byEngine = metrics.byEngine,
        )
    }
}

/** Read-only views of the stored graph for the Memory screen. */
object MemoryInspection {
    /** [episodeId]'s summary tree, depth-first from the root, each node with its level. */
    fun outline(snapshot: MemorySnapshot, episodeId: MemoryEpisodeId): List<MemoryOutlineRow> {
        val nodesById = snapshot.nodes.associateBy(MemoryNode::id)
        val children = snapshot.edges.filter { it.relation == MemoryRelationKind.Outlines }
            .groupBy({ it.from }, { it.to })
        val rows = mutableListOf<MemoryOutlineRow>()
        val listed = HashSet<MemoryNodeId>()
        fun walk(id: MemoryNodeId, level: Int) {
            val node = nodesById[id] ?: return
            if (!listed.add(id)) return
            rows += MemoryOutlineRow(node, node.metadata[OUTLINE_LEVEL]?.toIntOrNull() ?: level, node.metadata[OUTLINE_LEAF] == "true")
            children[id].orEmpty()
                .mapNotNull(nodesById::get)
                .sortedBy { it.metadata[OUTLINE_PATH].orEmpty().pathKey() }
                .forEach { walk(it.id, level + 1) }
        }
        walk(MemorySummaryTree.rootId(episodeId), 0)
        return rows
    }

    /** The summary-tree levels above [node] (root first), as recall shows them under a hit. */
    fun outlineAbove(snapshot: MemorySnapshot, node: MemoryNode): List<MemoryNode> = snapshot.outlineAbove(node)

    /** What [nodeId] was merged from or into, and what it diverges from. */
    fun links(snapshot: MemorySnapshot, nodeId: MemoryNodeId): List<MemoryLinkRow> {
        val nodesById = snapshot.nodes.associateBy(MemoryNode::id)
        return snapshot.edges
            .filter { (it.from == nodeId || it.to == nodeId) && it.relation in SHOWN_LINKS }
            .mapNotNull { edge -> nodesById[if (edge.from == nodeId) edge.to else edge.from]?.let { MemoryLinkRow(edge, it) } }
    }

    /** The part of [store] the views here read about [node]: its links and what they go to, and the summary trees of its sessions. */
    suspend fun around(store: MemoryStore, node: MemoryNode): MemorySnapshot {
        val links = SHOWN_LINKS.flatMap { store.edgesOfRelationTouching(it, listOf(node.id)) }
        val partners = store.nodesByIds(links.map { if (it.from == node.id) it.to else it.from }.distinct())
        val levels = node.sourceEpisodeIds.flatMap { store.nodesInEpisode(it, setOf(MemoryNodeKind.Outline)) }
        return MemorySnapshot(
            nodes = (listOf(node) + partners + levels).distinctBy { it.id },
            edges = links + store.edgesOfRelationTouching(MemoryRelationKind.Outlines, levels.map { it.id }.distinct()),
        )
    }

    private fun String.pathKey(): String = split('.').joinToString(".") { it.padStart(6, '0') }

    private val SHOWN_LINKS = setOf(MemoryRelationKind.ConsolidatedFrom, MemoryRelationKind.Diverges, MemoryRelationKind.AssociatedWith)
}

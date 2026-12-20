package com.hereliesaz.geministrator.memory

/**
 * Metadata an older release wrote on a current version that absorbed an agent's deliberation: the
 * deliberation it absorbed. Nothing writes it any more (a contrast is folded by the bridge fold,
 * `MemoryConsolidator`), but banks may still hold such versions, and recall reads it
 * ([MemoryRecallHit.resolution]).
 */
const val RESOLVES_DELIBERATION: String = "resolvesDeliberation"

/** The same legacy metadata: the cited memories not chosen (now history), comma-joined. Read only. */
const val NOT_CHOSEN: String = "notChosen"

/**
 * The explicit history of [nodeId]: every version it replaced and every memory it was condensed from
 * (following `Supersedes` and `CondensedFrom`, transitively), and anything else those edges reach,
 * oldest first. History never surfaces in default recall; this is how to reach it.
 */
fun MemorySnapshot.historyOf(nodeId: MemoryNodeId): List<MemoryNode> {
    val nodesById = nodes.associateBy(MemoryNode::id)
    val older = edges.filter { it.relation == MemoryRelationKind.Supersedes || it.relation == MemoryRelationKind.CondensedFrom }
        .groupBy({ it.from }, { it.to })
    val seen = linkedSetOf<MemoryNodeId>()
    val queue = ArrayDeque(listOf(nodeId))
    while (queue.isNotEmpty()) {
        older[queue.removeFirst()].orEmpty().filter { it != nodeId && seen.add(it) }.forEach(queue::addLast)
    }
    return seen.mapNotNull(nodesById::get).sortedWith(compareBy<MemoryNode> { it.createdAtEpochMillis }.thenBy { it.id.value })
}

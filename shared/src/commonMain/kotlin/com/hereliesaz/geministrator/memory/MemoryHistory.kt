package com.hereliesaz.geministrator.memory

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

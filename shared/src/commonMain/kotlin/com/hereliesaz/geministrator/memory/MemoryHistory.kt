package com.hereliesaz.geministrator.memory

/**
 * What [nodeId] was made from: every memory whose text consolidation used for it, and what those were made from in turn, oldest first.
 */
fun MemorySnapshot.historyOf(nodeId: MemoryNodeId): List<MemoryNode> {
    val nodesById = nodes.associateBy(MemoryNode::id)
    val older = edges.filter { it.relation == MemoryRelationKind.ConsolidatedFrom }
        .groupBy({ it.from }, { it.to })
    val seen = linkedSetOf<MemoryNodeId>()
    val queue = ArrayDeque(listOf(nodeId))
    while (queue.isNotEmpty()) {
        older[queue.removeFirst()].orEmpty().filter { it != nodeId && seen.add(it) }.forEach(queue::addLast)
    }
    return seen.mapNotNull(nodesById::get).sortedWith(compareBy<MemoryNode> { it.createdAtEpochMillis }.thenBy(CHARACTER_ORDER) { it.id.value })
}

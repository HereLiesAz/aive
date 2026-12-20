package com.hereliesaz.geministrator.memory

/**
 * [historyOf] over a store read by key: each memory's `Supersedes` and `CondensedFrom` edges and the memories they reach are fetched
 * (`edgesTouching`, `nodesByIds`), so a lineage is never merged whole. The same set, in the same order.
 */
suspend fun MemoryStore.historyOfKeyed(nodeId: MemoryNodeId): List<MemoryNode> {
    val seen = linkedSetOf<MemoryNodeId>()
    val queue = ArrayDeque(listOf(nodeId))
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        edgesTouching(current, Int.MAX_VALUE)
            .filter { it.from == current && (it.relation == MemoryRelationKind.Supersedes || it.relation == MemoryRelationKind.CondensedFrom) }
            .map { it.to }
            .filter { it != nodeId && seen.add(it) }
            .forEach(queue::addLast)
    }
    return nodesByIds(seen).sortedWith(compareBy<MemoryNode> { it.createdAtEpochMillis }.thenBy { it.id.value })
}

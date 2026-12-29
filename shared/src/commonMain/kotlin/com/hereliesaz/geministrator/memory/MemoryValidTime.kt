package com.hereliesaz.geministrator.memory

/**
 * Valid time, kept apart from ingest time ([MemoryNode.createdAtEpochMillis]): [MemoryNode.validFromEpochMillis] is when the memory became
 * true, the time its source episodes carry ([MemoryEpisode.occurredAtEpochMillis]) when one does, otherwise its record time. It has no end:
 * a later memory does not end an earlier one.
 */
internal object MemoryValidTime {
    /** The earliest time [node]'s source episodes carry, or null when none carries one. */
    fun sourceTime(episodesById: Map<MemoryEpisodeId, MemoryEpisode>, node: MemoryNode): Long? =
        node.sourceEpisodeIds.mapNotNull { episodesById[it]?.occurredAtEpochMillis }.minOrNull()

    /** Extraction: each node takes its sources' time as its valid-from when they carry one. */
    suspend fun stampExtracted(store: MemoryStore, nodes: List<MemoryNode>): List<MemoryNode> {
        if (nodes.isEmpty()) return nodes
        val episodesById = store.episodesByIds(nodes.flatMapTo(linkedSetOf()) { it.sourceEpisodeIds }).associateBy(MemoryEpisode::id)
        return nodes.map { node ->
            val time = sourceTime(episodesById, node)
            if (time == null || time == node.validFromEpochMillis) node else node.copy(validFromEpochMillis = time)
        }
    }

    /** The memories already true at [atEpochMillis]. */
    fun validAt(snapshot: MemorySnapshot, atEpochMillis: Long): List<MemoryNode> =
        snapshot.nodes.filter { it.validFromEpochMillis <= atEpochMillis }
}

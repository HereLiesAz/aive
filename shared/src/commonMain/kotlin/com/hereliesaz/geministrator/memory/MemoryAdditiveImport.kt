package com.hereliesaz.geministrator.memory

/*
 * Importing memory only ever ADDS (docs/Memory-layer.md). A document that comes in (a bank export, a backup) is never installed over what is
 * held: its records are deposited as new ones beside it, under ids made new by a prefix, so the same document brought in twice is held twice
 * and is weighted that way. Nothing held is replaced, overwritten, merged away or deleted by an import.
 */

private val TOKEN = Regex("[^,|;]+")

/**
 * [snapshots] as records to deposit: every id the documents define gets [prefix], and every reference between those records (a section's
 * episode, a memory's sources, a link's ends, a queue entry's episode, the memories a chunk recalls, an id carried in metadata) follows. A
 * reference to a record the documents do not define (one held by an ancestor bank) is left as it was. The queue comes along so what was
 * waiting for consolidation still waits. A tag is one record in every bank, so it keeps its id and what is brought in joins its memories.
 */
internal fun addedRecordsOf(snapshots: List<MemorySnapshot>, prefix: String): List<MemoryStoreMutation> {
    val renamed = HashMap<String, String>()
    fun define(id: String) { renamed[id] = prefix + id }
    snapshots.forEach { snapshot ->
        snapshot.episodes.forEach { define(it.id.value); it.chunks.forEach { chunk -> define(chunk.id.value) } }
        snapshot.sections.forEach { define(it.id.value) }
        snapshot.nodes.forEach { if (!it.id.isTag) define(it.id.value) }
        snapshot.edges.forEach { define(it.id.value) }
        snapshot.queue.forEach { define(it.id.value) }
    }
    fun name(id: String): String = renamed[id] ?: id
    fun value(text: String): String = renamed[text] ?: TOKEN.replace(text) { match ->
        val token = match.value.trim()
        val next = renamed[token]
        if (next == null) match.value else match.value.replace(token, next)
    }
    fun metadata(map: Map<String, String>): Map<String, String> = map.mapValues { (_, v) -> value(v) }
    return snapshots.map { snapshot ->
        MemoryStoreMutation(
            episodesToAdd = snapshot.episodes.map { episode ->
                episode.copy(
                    id = MemoryEpisodeId(name(episode.id.value)),
                    chunks = episode.chunks.map { chunk ->
                        chunk.copy(
                            id = MemoryChunkId(name(chunk.id.value)),
                            episodeId = MemoryEpisodeId(name(chunk.episodeId.value)),
                            recalled = chunk.recalled.map(::name),
                        )
                    },
                )
            },
            sectionsToAdd = snapshot.sections.map { section ->
                section.copy(
                    id = MemorySectionId(name(section.id.value)),
                    episodeId = MemoryEpisodeId(name(section.episodeId.value)),
                    sourceChunkIds = section.sourceChunkIds.mapTo(linkedSetOf()) { MemoryChunkId(name(it.value)) },
                    metadata = metadata(section.metadata),
                )
            },
            nodesToAdd = snapshot.nodes.map { node ->
                node.copy(
                    id = MemoryNodeId(name(node.id.value)),
                    sourceEpisodeIds = node.sourceEpisodeIds.mapTo(linkedSetOf()) { MemoryEpisodeId(name(it.value)) },
                    sourceSectionIds = node.sourceSectionIds.mapTo(linkedSetOf()) { MemorySectionId(name(it.value)) },
                    metadata = metadata(node.metadata),
                )
            },
            edgesToAdd = snapshot.edges.map { edge ->
                edge.copy(
                    id = MemoryEdgeId(name(edge.id.value)),
                    from = MemoryNodeId(name(edge.from.value)),
                    to = MemoryNodeId(name(edge.to.value)),
                    metadata = metadata(edge.metadata),
                )
            },
            taggedToAdd = snapshot.tagged.map { tag -> tag.copy(memories = tag.memories.mapKeys { (id, _) -> name(id) }) },
            queueUpserts = snapshot.queue.map { entry ->
                entry.copy(id = MemoryQueueId(name(entry.id.value)), episodeId = MemoryEpisodeId(name(entry.episodeId.value)))
            },
        )
    }
}

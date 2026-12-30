package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.contentMark
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/*
 * Importing memory only ever ADDS (docs/Memory-layer.md). A document that comes in (a bank export, a backup) is never installed over what is
 * held. A record that matches one that is held is discarded; a new one is added; an altered one is added beside the held one, under an id
 * that carries a mark of its content, so bringing the same document in again finds it and adds nothing.
 */

private val TOKEN = Regex("[^,|;]+")

/**
 * [snapshots] as records to deposit beside [held] (the banks they go into). Every reference between the added records (a section's episode,
 * a memory's sources, a link's ends, a queue entry's episode, the memories a chunk recalls, an id carried in metadata) follows a record that
 * comes in under an id of its own. A reference to a record the documents do not define (one held by an ancestor bank) is left as it was.
 * The queue of an added episode comes along so what was waiting for consolidation still waits. A tag is one record in every bank, so it keeps
 * its id and what is brought in joins its memories.
 */
internal fun addedRecordsOf(snapshots: List<MemorySnapshot>, held: List<MemorySnapshot>): List<MemoryStoreMutation> {
    val json = MemoryPersistence.defaultJson
    val episodes = held.flatMap { it.episodes }.associateBy { it.id.value }
    val sections = held.flatMap { it.sections }.associateBy { it.id.value }
    val nodes = held.flatMap { it.nodes }.associateBy { it.id.value }
    val edges = held.flatMap { it.edges }.associateBy { it.id.value }
    val queued = held.flatMap { it.queue }.mapTo(hashSetOf()) { it.id.value }
    val heldIds = episodes.keys + sections.keys + nodes.keys + edges.keys

    val renamed = HashMap<String, String>()
    val discarded = HashSet<String>()
    fun name(id: String): String = renamed[id] ?: id
    fun value(text: String): String = renamed[text] ?: TOKEN.replace(text) { match ->
        val token = match.value.trim()
        val next = renamed[token]
        if (next == null) match.value else match.value.replace(token, next)
    }
    fun metadata(map: Map<String, String>): Map<String, String> = map.mapValues { (_, v) -> value(v) }

    fun relinkedEpisode(episode: MemoryEpisode): MemoryEpisode = episode.copy(
        id = MemoryEpisodeId(name(episode.id.value)),
        chunks = episode.chunks.map { chunk ->
            chunk.copy(
                id = MemoryChunkId(name(chunk.id.value)),
                episodeId = MemoryEpisodeId(name(chunk.episodeId.value)),
                recalled = chunk.recalled.map(::name),
            )
        },
    )
    fun relinkedSection(section: MemorySection): MemorySection = section.copy(
        id = MemorySectionId(name(section.id.value)),
        episodeId = MemoryEpisodeId(name(section.episodeId.value)),
        sourceChunkIds = section.sourceChunkIds.mapTo(linkedSetOf()) { MemoryChunkId(name(it.value)) },
        metadata = metadata(section.metadata),
    )
    fun relinkedNode(node: MemoryNode): MemoryNode = node.copy(
        id = MemoryNodeId(name(node.id.value)),
        sourceEpisodeIds = node.sourceEpisodeIds.mapTo(linkedSetOf()) { MemoryEpisodeId(name(it.value)) },
        sourceSectionIds = node.sourceSectionIds.mapTo(linkedSetOf()) { MemorySectionId(name(it.value)) },
        metadata = metadata(node.metadata),
    )
    fun relinkedEdge(edge: MemoryEdge): MemoryEdge = edge.copy(
        id = MemoryEdgeId(name(edge.id.value)),
        from = MemoryNodeId(name(edge.from.value)),
        to = MemoryNodeId(name(edge.to.value)),
        metadata = metadata(edge.metadata),
    )

    // Which records differ from the held one of the same id, and which match it.
    val matches = mutableListOf<Pair<String, () -> Boolean>>()
    fun <T> settle(id: String, record: T, mine: T?, serializer: KSerializer<T>, relink: (T) -> T, parts: List<String> = emptyList()) {
        if (mine == null) return
        if (mine == record) {
            discarded += id
            return
        }
        val mark = contentMark(json.encodeToString(serializer, record))
        (parts + id).forEach { renamed[it] = "imp-$mark:$it" }
        // Already brought in by an earlier import of this record.
        if ("imp-$mark:$id" in heldIds) discarded += id
        // Or it differs only because what it refers to came in under another id.
        matches += id to { mine == withOwnId(relink(record), mine) }
    }
    snapshots.forEach { snapshot ->
        snapshot.episodes.forEach { settle(it.id.value, it, episodes[it.id.value], MemoryEpisode.serializer(), ::relinkedEpisode, it.chunks.map { c -> c.id.value }) }
        snapshot.sections.forEach { settle(it.id.value, it, sections[it.id.value], MemorySection.serializer(), ::relinkedSection) }
        snapshot.nodes.filterNot { it.id.isTag }.forEach { settle(it.id.value, it, nodes[it.id.value], MemoryNode.serializer(), ::relinkedNode) }
        snapshot.edges.forEach { settle(it.id.value, it, edges[it.id.value], MemoryEdge.serializer(), ::relinkedEdge) }
    }
    do {
        val same = matches.filter { (id, matchesHeld) -> id !in discarded && matchesHeld() }
        same.forEach { (id, _) ->
            discarded += id
            renamed.remove(id)
        }
    } while (same.isNotEmpty())

    return snapshots.map { snapshot ->
        MemoryStoreMutation(
            episodesToAdd = snapshot.episodes.filterNot { it.id.value in discarded }.map(::relinkedEpisode),
            sectionsToAdd = snapshot.sections.filterNot { it.id.value in discarded }.map(::relinkedSection),
            nodesToAdd = snapshot.nodes.filterNot { it.id.value in discarded }.map(::relinkedNode),
            edgesToAdd = snapshot.edges.filterNot { it.id.value in discarded }.map(::relinkedEdge),
            // A discarded memory keeps the tags it has here: the document's do not change them.
            taggedToAdd = snapshot.tagged.mapNotNull { tag ->
                val memories = tag.memories.filterKeys { it !in discarded }.mapKeys { (id, _) -> name(id) }
                if (memories.isEmpty()) null else tag.copy(memories = memories)
            },
            queueUpserts = snapshot.queue.filterNot { it.episodeId.value in discarded }.map { entry ->
                val id = if (entry.id.value !in queued) {
                    entry.id.value
                } else {
                    "imp-${contentMark(json.encodeToString(MemoryQueueEntry.serializer(), entry))}:${entry.id.value}"
                }
                entry.copy(id = MemoryQueueId(id), episodeId = MemoryEpisodeId(name(entry.episodeId.value)))
            },
        )
    }
}

/** [record] under the id [held] has, so the two are compared for what they say and not for the id one would come in under. */
@Suppress("UNCHECKED_CAST")
private fun <T> withOwnId(record: T, held: T): T = when (record) {
    is MemoryEpisode -> (held as MemoryEpisode).let { mine ->
        record.copy(id = mine.id, chunks = record.chunks.mapIndexed { index, chunk ->
            val twin = mine.chunks.getOrNull(index)
            if (twin == null) chunk else chunk.copy(id = twin.id, episodeId = twin.episodeId)
        }) as T
    }
    is MemorySection -> record.copy(id = (held as MemorySection).id) as T
    is MemoryNode -> record.copy(id = (held as MemoryNode).id) as T
    is MemoryEdge -> record.copy(id = (held as MemoryEdge).id) as T
    else -> record
}

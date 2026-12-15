package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.normalized

/**
 * Links memories whose second-stage vectors (MiniLM, docs/architecture/SLEEP.md) are close: the meaning-based associations the programmatic and
 * lexical associators cannot make. It works on the memories a batch has just given a vector, bounded per call: each is compared with the saved
 * vectors of its space, the nearest few above [threshold] become `AssociatedWith` edges marked as model evidence. An edge's id names its pair, so
 * a pair found twice is one edge and one already linked is skipped.
 */
internal class MemorySemanticAssociator(
    private val store: MemoryStore,
    private val vectors: MemoryVectorStore,
    private val space: String,
    private val threshold: Float = 0.75f,
    private val perMemory: Int = 3,
) {
    /** Adds edges for [nodeIds]; returns how many were added. */
    suspend fun link(nodeIds: Collection<String>, nowEpochMillis: Long): Int {
        if (nodeIds.isEmpty()) return 0
        val mine = vectors.fetch(space, nodeIds).mapValues { normalized(it.value) }
        if (mine.isEmpty()) return 0
        val best = mine.keys.associateWith { ArrayList<Pair<String, Float>>() }
        vectors.load(space) { other, _, vector ->
            val unit = normalized(vector)
            for ((id, own) in mine) {
                if (id == other || own.size != unit.size) continue
                var dot = 0f
                for (i in own.indices) dot += own[i] * unit[i]
                if (dot >= threshold) {
                    val list = best.getValue(id)
                    list += other to dot
                    if (list.size > perMemory * 2) list.sortByDescending { it.second }.also { while (list.size > perMemory) list.removeAt(list.lastIndex) }
                }
            }
        }
        val snapshot = store.read()
        val existing = snapshot.edges.mapTo(hashSetOf()) { it.id }
        val known = snapshot.nodes.mapTo(hashSetOf()) { it.id.value }
        val edges = LinkedHashMap<MemoryEdgeId, MemoryEdge>()
        for ((id, list) in best) {
            if (id !in known) continue
            list.sortedByDescending { it.second }.take(perMemory).forEach { (other, similarity) ->
                if (other !in known) return@forEach
                val (a, b) = if (id < other) id to other else other to id
                val edgeId = MemoryEdgeId("semantic:$space:$a|$b")
                if (edgeId in existing || edgeId in edges) return@forEach
                edges[edgeId] = MemoryEdge(
                    id = edgeId,
                    from = MemoryNodeId(a),
                    to = MemoryNodeId(b),
                    relation = MemoryRelationKind.AssociatedWith,
                    weight = similarity.coerceIn(0f, 1f),
                    createdAtEpochMillis = nowEpochMillis,
                    metadata = mapOf("evidenceClass" to "semantic-model", "heuristic" to "true", "space" to space),
                )
            }
        }
        if (edges.isEmpty()) return 0
        repeat(3) {
            val revision = store.read().revision
            if (store.commit(revision, MemoryStoreMutation(edgesToAdd = edges.values.toList()))) return edges.size
        }
        return 0
    }
}

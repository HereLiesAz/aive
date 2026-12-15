package com.hereliesaz.geministrator.memory

/**
 * Remembering is part of the memory (`docs/architecture/RECONSOLIDATION.md`). A session that had memories delivered into it saved the
 * recollection with the session (a part labelled [RECOLLECTION_LABEL] that names the memories it recalled). Once that session is
 * consolidated, this engine step turns it into links, with no model and no judgement:
 *
 * - The memories the session produced (its strongest few) are linked to the memories it recalled, by `Recalled` edges: the access events
 *   the memory web counts and the resolved-history note reads.
 * - Memories recalled together again and again get linked, as what fires together wires together: every [linkEvery] times the same two are
 *   recalled in one recollection, one `AssociatedWith` edge of weight [WEIGHT], up to [maxLinks] per pair. Independent links accumulate as
 *   association strength does (four reach 0.76).
 *
 * Counts come from the stored recollections, so a restart does not reset them, and every edge has an id fixed by what it records, so
 * running again writes nothing twice. It only adds; nothing stored is changed or removed.
 */
internal class MemoryRecollectionLinker(
    private val store: MemoryStore,
    private val linkEvery: Int = LINK_EVERY,
    private val maxLinks: Int = MAX_LINKS,
) {
    private var seen = 0
    private var lastSeen: MemoryEpisodeId? = null
    private val pairCounts = HashMap<Pair<String, String>, Int>()
    private val waiting = LinkedHashMap<MemoryEpisodeId, List<String>>()

    /** Edges that were due but beyond a pass's budget; written first on the next call, so no rescan is needed. */
    private var carry: List<MemoryEdge> = emptyList()

    /** Reads the recollections stored since the last call and writes the links that are due, at most [maxEdges]; returns how many edges were added. */
    suspend fun refresh(nowEpochMillis: Long, maxEdges: Int = Int.MAX_VALUE): Int {
        if (maxEdges <= 0) return 0
        repeat(COMMIT_ATTEMPTS) {
            val snapshot = store.read()
            val written = snapshot.edges.mapTo(hashSetOf()) { it.id }
            val due = (carry.filter { it.id !in written } + linksDue(snapshot, nowEpochMillis)).distinctBy { it.id }
            val edges = due.take(maxEdges)
            if (edges.isEmpty()) { carry = due; return 0 }
            if (store.commit(snapshot.revision, MemoryStoreMutation(edgesToAdd = edges))) {
                carry = due.drop(edges.size)
                return edges.size
            }
            // Another writer got in first: the cursor already moved past these recollections, so look again from a clean state.
            reset()
        }
        return 0
    }

    private fun reset() {
        seen = 0
        lastSeen = null
        pairCounts.clear()
        waiting.clear()
        carry = emptyList()
    }

    private fun linksDue(snapshot: MemorySnapshot, now: Long): List<MemoryEdge> {
        val episodes = snapshot.episodes
        if (episodes.size < seen || (seen > 0 && episodes[seen - 1].id != lastSeen)) reset()
        val due = LinkedHashMap<MemoryEdgeId, MemoryEdge>()
        val pairLinks = ArrayList<Triple<String, String, Int>>()
        for (episode in episodes.subList(seen, episodes.size)) {
            val recollections = episode.chunks.map { it.recalled }.filter { it.isNotEmpty() }
            if (recollections.isEmpty()) continue
            waiting[episode.id] = recollections.flatten().distinct()
            for (ids in recollections) {
                val sorted = ids.distinct().sorted()
                for (i in sorted.indices) for (j in i + 1 until sorted.size) {
                    val pair = sorted[i] to sorted[j]
                    val count = (pairCounts[pair] ?: 0) + 1
                    pairCounts[pair] = count
                    val link = count / linkEvery
                    if (linkEvery > 0 && count % linkEvery == 0 && link <= maxLinks) pairLinks += Triple(pair.first, pair.second, link)
                }
            }
        }
        seen = episodes.size
        lastSeen = episodes.lastOrNull()?.id

        val finished = if (waiting.isEmpty()) emptyList() else {
            val complete = snapshot.queue.filter { it.status == MemoryQueueStatus.Complete }.mapTo(hashSetOf()) { it.episodeId }
            waiting.keys.filter { it in complete }
        }
        if (pairLinks.isEmpty() && finished.isEmpty()) return emptyList()

        val nodeIds = snapshot.nodes.mapTo(hashSetOf()) { it.id.value }
        for ((a, b, link) in pairLinks) {
            if (a !in nodeIds || b !in nodeIds) continue
            val id = MemoryEdgeId("co-recall:$a|$b:$link")
            due[id] = MemoryEdge(
                id = id, from = MemoryNodeId(a), to = MemoryNodeId(b), relation = MemoryRelationKind.AssociatedWith, weight = WEIGHT,
                createdAtEpochMillis = now,
                metadata = mapOf("deterministic" to "true", "basis" to "co-recall", "coRecalls" to (link * linkEvery).toString()),
            )
        }
        for (episodeId in finished) {
            val recalled = waiting.remove(episodeId).orEmpty().filter { it in nodeIds }
            if (recalled.isEmpty()) continue
            val recalling = snapshot.nodes
                .filter { episodeId in it.sourceEpisodeIds && it.kind in RECALLING_KINDS }
                .sortedWith(compareByDescending<MemoryNode> { it.salience }.thenBy { it.id.value })
                .take(MAX_RECALLING)
            for (node in recalling) for (target in recalled) {
                if (node.id.value == target) continue
                val id = MemoryEdgeId("recalled:${episodeId.value}:${node.id.value}:$target")
                due[id] = MemoryEdge(
                    id = id, from = node.id, to = MemoryNodeId(target), relation = MemoryRelationKind.Recalled, weight = WEIGHT,
                    createdAtEpochMillis = now,
                    metadata = mapOf("deterministic" to "true", "basis" to "recollection", "episode" to episodeId.value),
                )
            }
        }
        if (due.isEmpty()) return emptyList()
        val existing = snapshot.edges.asSequence().map { it.id }.filter { it in due }.toSet()
        return due.values.filter { it.id !in existing }
    }

    companion object {
        const val LINK_EVERY = 3
        const val MAX_LINKS = 4
        const val WEIGHT = 0.3f

        /** The most memories one recollection's session links to what it recalled; more would link every note of a long session. */
        const val MAX_RECALLING = 3
        private const val COMMIT_ATTEMPTS = 3
        private val RECALLING_KINDS = setOf(MemoryNodeKind.Context, MemoryNodeKind.Summary)
    }
}

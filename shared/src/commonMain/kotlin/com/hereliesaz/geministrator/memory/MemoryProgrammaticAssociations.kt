package com.hereliesaz.geministrator.memory

/**
 * Creates neutral memory associations that can be proven from bookkeeping data alone.
 *
 * No model is involved. These relationships are deliberately limited to exact identifiers,
 * orchestration scope, provenance, sequence, derived temporal buckets, and mechanical propagation
 * of associations shared by memories that were consolidated together. Fuzzy semantic similarity
 * remains the job of the semantic association model.
 *
 * The MemoryStore itself defines the association universe. projectId is useful context, but is not
 * an isolation boundary: one orchestration may intentionally span multiple projects in the same
 * store, and those memories should remain able to associate with one another.
 */
class MemoryProgrammaticAssociator(
    private val store: MemoryStore,
    private val maxEdgesPerRefresh: Int = 256,
) {
    /** Rust's copy of a store that has no file of its own (tests only: every bank the app opens has one). */
    private val mirror by lazy { NativeBankMirror(store) }

    /** Store revision right after this associator's own last commit; unchanged means nothing to derive. */
    private var settledRevision: Long? = null

    init {
        require(maxEdgesPerRefresh > 0)
    }

    /**
     * Adds every currently derivable edge, committed [maxEdgesPerRefresh] at a time, and returns how
     * many were added. One full pass, then only the consolidation-overlap rule reruns: it is the only
     * rule that reads association edges, so it is the only one the pass's own edges can feed.
     */
    suspend fun refresh(nowEpochMillis: Long, shouldYield: () -> Boolean = { false }): Int {
        if (store.revision() == settledRevision) return 0
        // Rust associates (rust/crates/aive-ffi assoc_web.rs): over the bank's file, or over the mirror of a store that has none.
        val path = store.physicalBanks().firstOrNull()?.store?.bankFilePath
        suspend fun commitPass(overlapOnly: Boolean): Int =
            store.commitNativeEdgesInChunks(maxEdgesPerRefresh, shouldYield) {
                associateProgrammaticallyNatively(path ?: mirror.path(), nowEpochMillis, Int.MAX_VALUE, overlapOnly)
            }
        var total = commitPass(overlapOnly = false)
        if (total > 0) {
            while (true) {
                if (shouldYield()) return total
                val added = commitPass(overlapOnly = true)
                if (added == 0) break
                total += added
            }
        }
        // A pass that stopped for smaller work has not reached its end: it is not settled, and the next call picks it up.
        if (!shouldYield()) settledRevision = store.revision()
        return total
    }
}

/**
 * Computes candidates once and commits them in chunks of [chunkSize], instead of recomputing the whole
 * graph for every chunk. Returns how many edges were added; on a concurrent write it recomputes.
 */
internal suspend fun MemoryStore.commitEdgesInChunks(
    chunkSize: Int,
    shouldYield: () -> Boolean = { false },
    candidates: (MemorySnapshot) -> List<MemoryEdge>,
): Int {
    while (true) {
        val snapshot = read()
        val edges = candidates(snapshot)
        if (edges.isEmpty()) return 0
        var revision = snapshot.revision
        var added = 0
        for (chunk in edges.chunked(chunkSize)) {
            // Smaller work is waiting: stop between chunks; the rest is found again, as a fresh pass would find it.
            if (added > 0 && shouldYield()) return added
            if (!commit(revision, MemoryStoreMutation(edgesToAdd = chunk))) break
            revision += 1
            added += chunk.size
        }
        if (added > 0) return added
    }
}

/**
 * [commitEdgesInChunks] for candidates made without the snapshot (Rust reads the bank's file itself): the store's revision is read first and the
 * edges are made from the file after it, so a bank that moved in between is at a later revision than the commit expects and the commit is refused
 * (a stale revision), then computed again. A pass is therefore never committed over a bank it did not read.
 */
internal suspend fun MemoryStore.commitNativeEdgesInChunks(
    chunkSize: Int,
    shouldYield: () -> Boolean = { false },
    candidates: suspend () -> List<MemoryEdge>,
): Int {
    while (true) {
        var revision = revision()
        val edges = candidates()
        if (edges.isEmpty()) return 0
        var added = 0
        for (chunk in edges.chunked(chunkSize)) {
            if (added > 0 && shouldYield()) return added
            if (!commit(revision, MemoryStoreMutation(edgesToAdd = chunk))) break
            revision += 1
            added += chunk.size
        }
        if (added > 0) return added
    }
}

package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.space

/** What one `semantic-associator` pass did. A skip is not an error: it says why nothing was done. */
internal sealed interface SemanticSweepOutcome {
    data class Skipped(val reason: String) : SemanticSweepOutcome

    /** [examined] memories were compared, [edgesAdded] links written; [nextOffset] is where the next pass starts (0 once the end is reached). */
    data class Swept(val examined: Int, val edgesAdded: Int, val nextOffset: Int) : SemanticSweepOutcome
}

/**
 * The `semantic-associator` responsibility for one bank: while the better embedder (MiniLM) is installed, a rolling window of the
 * bank's memories that already have a vector in its space is compared with every vector of that space ([MemorySemanticAssociator]),
 * so memories that arrived after a neighbour was embedded still get linked to it. Add-only (`AssociatedWith` edges, one per pair);
 * nothing is merged, deduplicated or removed. With no embedder installed, or a bank that keeps no vectors, nothing runs and the
 * outcome says why. It embeds nothing itself: giving memories a vector is the re-embedding stage's work.
 */
internal object MemorySemanticSweep {
    suspend fun run(store: MemoryStore, embedder: TextEmbedder?, offset: Int, budget: Int, nowEpochMillis: Long): SemanticSweepOutcome {
        if (embedder == null) return SemanticSweepOutcome.Skipped("no embedding model is installed")
        val vectors = store.vectors ?: return SemanticSweepOutcome.Skipped("this bank keeps no vectors")
        if (budget <= 0) return SemanticSweepOutcome.Skipped("no budget left")
        val window = store.recentClerkNodes(budget, offset.coerceAtLeast(0))
        val embedded = vectors.fetch(embedder.space, window.map { it.id.value }).keys
        val ids = window.map { it.id.value }.filter { it in embedded }
        val added = MemorySemanticAssociator(store, vectors, embedder.space).link(ids, nowEpochMillis)
        val next = if (window.size < budget) 0 else offset.coerceAtLeast(0) + window.size
        return SemanticSweepOutcome.Swept(window.size, added, next)
    }
}

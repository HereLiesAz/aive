package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.space

/**
 * The second embedding stage (docs/architecture/SLEEP.md): memories the cheap embedder already placed get a second vector from a better one
 * (MiniLM), saved in that embedder's own space so the two never mix; once every memory has one, so do their tags, which are linked by it. Work done a bounded batch at a time, so the drain can stop between
 * batches when something more urgent is waiting; a restart resumes, because what is left is whatever still lacks a vector in [embedder]'s space.
 */
internal class MemoryReembedder(
    private val embedder: TextEmbedder,
    private val vectors: MemoryVectorStore,
    /** Up to `limit` memories with no vector yet in the given space (`MemoryStore.clerkNodesWithoutVectors`). */
    private val missing: suspend (space: String, limit: Int) -> List<MemoryNode>,
    private val batchSize: Int = 32,
    /** Told of each batch once its vectors are saved (the semantic associator links them). */
    private val onBatch: suspend (List<MemoryNode>) -> Unit = {},
) {
    /** Embeds batches until nothing is left, [shouldYield] says stop, or [maxBatches] is reached; returns how many memories and tags got a vector. */
    suspend fun run(shouldYield: suspend () -> Boolean = { false }, maxBatches: Int = Int.MAX_VALUE): Int {
        var done = 0
        var batches = 0
        while (batches < maxBatches && !shouldYield()) {
            val nodes = missing(embedder.space, batchSize)
            if (nodes.isEmpty()) {
                val tags = vectors.tagsWithoutVectors(embedder.space, batchSize)
                if (tags.isEmpty()) break
                val embedded = embedder.embed(tags)
                if (embedded.size != tags.size) break
                vectors.linkTags(embedder.space, tags, embedded)
                done += tags.size
                batches++
                continue
            }
            val embedded = embedder.embed(nodes.map { it.text })
            if (embedded.size != nodes.size) break
            vectors.save(embedder.space, nodes.mapIndexed { i, node -> StoredVector(node.id.value, node.text.hashCode(), embedded[i]) })
            onBatch(nodes)
            done += nodes.size
            batches++
        }
        return done
    }
}

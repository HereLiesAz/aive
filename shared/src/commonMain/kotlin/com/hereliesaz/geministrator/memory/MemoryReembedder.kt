package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.space

/**
 * Gives a bank's memories, and then its tags, the vectors they lack in [embedder]'s space. Tags are linked by theirs (`linkTags`); the
 * built-in embedder knows words and not what they mean, so only a model's vectors link tags. Work is done a bounded batch at a time, so the
 * drain can stop between batches when something more urgent is waiting, and what is left is whatever still lacks a vector, so a restart
 * resumes. The second embedding stage (docs/architecture/SLEEP.md) is this with the better embedder, whose vectors are kept in a space of
 * their own.
 */
internal class MemoryReembedder(
    private val embedder: TextEmbedder,
    private val vectors: MemoryVectorStore,
    /** Up to `limit` memories with no vector yet in the given space (`MemoryStore.clerkNodesWithoutVectors`). */
    private val missing: suspend (space: String, limit: Int) -> List<MemoryNode>,
    private val batchSize: Int = 32,
) {
    /**
     * Embeds batches until nothing is left, [shouldYield] says stop, or [maxBatches] is reached; returns how many memories and tags got a
     * vector. It also stops when the embedder fails over to another space, or when the bank keeps none of what it is given.
     */
    suspend fun run(shouldYield: suspend () -> Boolean = { false }, maxBatches: Int = Int.MAX_VALUE): Int = embed(shouldYield, maxBatches, tagsToo = true)

    /** The memories alone. */
    suspend fun memories(): Int = embed({ false }, Int.MAX_VALUE, tagsToo = false)

    private suspend fun embed(shouldYield: suspend () -> Boolean, maxBatches: Int, tagsToo: Boolean): Int {
        var done = 0
        embedder.whileLoaded { done = batches(shouldYield, maxBatches, tagsToo) }
        return done
    }

    private suspend fun batches(shouldYield: suspend () -> Boolean, maxBatches: Int, tagsToo: Boolean): Int {
        val space = embedder.space
        var done = 0
        var batches = 0
        var last: Any? = null
        while (batches < maxBatches && !shouldYield()) {
            val nodes = missing(space, batchSize)
            val tags = if (tagsToo && nodes.isEmpty() && !embedder.id.startsWith(NativeBackedMemoryTool.HASHING_ID)) vectors.tagsWithoutVectors(space, batchSize) else emptyList()
            val asked: Any = if (nodes.isEmpty()) tags else nodes.map { it.id }
            val texts = if (nodes.isEmpty()) tags else nodes.map { it.text }
            if (texts.isEmpty() || asked == last) break
            last = asked
            val embedded = embedder.embed(texts)
            if (embedded.size != texts.size || embedder.space != space) break
            if (nodes.isEmpty()) {
                vectors.linkTags(space, tags, embedded)
            } else {
                vectors.save(space, nodes.mapIndexed { i, node -> StoredVector(node.id.value, memoryTextHash(node.text), embedded[i]) })
            }
            done += texts.size
            batches++
        }
        return done
    }
}

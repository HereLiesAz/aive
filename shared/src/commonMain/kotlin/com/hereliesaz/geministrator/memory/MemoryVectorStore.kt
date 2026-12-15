package com.hereliesaz.geministrator.memory

/**
 * Where a bank keeps the vectors recall made for its memories, so that a restart reads them back instead of embedding every memory again
 * (docs/architecture/VECTOR_STORES.md). They are a cache of work, not memory: a vector belongs to one embedding [space], and to the text it was
 * made from (a hash of it), so one made by another embedder, or for text that has since changed under the same id, is never used. Losing them
 * costs only the time to embed again. The memory graph itself stays add-only; this table is replaced row by row, and emptied with the bank.
 */
interface MemoryVectorStore {
    /**
     * Streams the vectors saved for [space], a page at a time rather than all at once: [action] gets each memory's id, the hash of the text
     * its vector was made from, and the vector.
     */
    suspend fun load(space: String, action: (nodeId: String, textHash: Int, vector: FloatArray) -> Unit)

    /** Saves [vectors] for [space], replacing any already saved for the same memory. */
    suspend fun save(space: String, vectors: List<StoredVector>)
}

/** One saved vector: the memory's [nodeId], the hash of the text it was made from, and the vector as the embedder returned it. */
class StoredVector(val nodeId: String, val textHash: Int, val vector: FloatArray)

/** A [MemoryVectorStore] held in memory (tests, and stores with no database). */
class InMemoryVectorStore : MemoryVectorStore {
    private val rows = LinkedHashMap<Pair<String, String>, Pair<Int, FloatArray>>()

    override suspend fun load(space: String, action: (String, Int, FloatArray) -> Unit) {
        rows.entries.filter { it.key.first == space }.forEach { (key, value) -> action(key.second, value.first, value.second) }
    }

    override suspend fun save(space: String, vectors: List<StoredVector>) {
        vectors.forEach { rows[space to it.nodeId] = it.textHash to it.vector }
    }

    /** How many vectors are saved for [space]. */
    fun count(space: String): Int = rows.keys.count { it.first == space }
}

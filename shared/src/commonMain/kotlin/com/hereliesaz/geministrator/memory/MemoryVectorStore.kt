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

    /**
     * The saved vectors of just these memories, by id. A store that cannot answer by id returns nothing, and the caller falls back to an index
     * that keeps its own floats. Lets a big bank keep only small codes in memory and re-score a shortlist from here.
     */
    suspend fun fetch(space: String, nodeIds: Collection<String>): Map<String, FloatArray> = emptyMap()

    /**
     * The saved vectors of just these memories with the hash of the text each was made from, so a caller can ignore one made for text that has
     * since changed under the same id, as [load] lets it. A store that cannot answer by id returns nothing (every vector is then made again).
     */
    suspend fun fetchHashed(space: String, nodeIds: Collection<String>): Map<String, StoredVector> = emptyMap()

    /** Up to [limit] tags of the bank's memories with no vector in [space] yet, for [linkTags]. A store with no graph of tags has none. */
    suspend fun tagsWithoutVectors(space: String, limit: Int): List<String> = emptyList()

    /** Puts [tags], each with the vector at its place in [vectors], into the bank's graph of tags: two are linked unless a third is nearer to both. */
    suspend fun linkTags(space: String, tags: List<String>, vectors: List<FloatArray>) = Unit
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

    override suspend fun fetch(space: String, nodeIds: Collection<String>): Map<String, FloatArray> =
        nodeIds.mapNotNull { id -> rows[space to id]?.let { id to it.second } }.toMap()

    override suspend fun fetchHashed(space: String, nodeIds: Collection<String>): Map<String, StoredVector> =
        nodeIds.mapNotNull { id -> rows[space to id]?.let { id to StoredVector(id, it.first, it.second) } }.toMap()

    /** How many vectors are saved for [space]. */
    fun count(space: String): Int = rows.keys.count { it.first == space }
}

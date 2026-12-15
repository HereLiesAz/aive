package com.hereliesaz.geministrator.memory

/**
 * The 3D mycelial network's expensive part, kept (docs/architecture/SLEEP.md): the force layout of the memory web, worked out in sleep so that the
 * next hive opens with the finished model instead of computing it. A layout is a cache of work, like a vector: one row per memory in the bank's
 * vector store under [SPACE], the stamp of the graph it was made for in the row's hash, the point and the layout's radii in the vector. A layout for
 * another graph (the bank has changed) is never used; losing it costs the time to compute it again.
 */
internal object MycelialLayoutCache {
    const val SPACE = "mycelium-layout-v1"

    /** What identifies the graph a layout was made for: the bank's revision and the size of the trimmed graph. */
    fun stamp(revision: Long, graph: WebGraph): Int {
        var h = (revision xor (revision ushr 32)).toInt()
        h = h * 31 + graph.nodes.size
        h = h * 31 + graph.edges.size
        return h
    }

    suspend fun save(vectors: MemoryVectorStore, stamp: Int, layout: WebLayout) {
        vectors.save(
            SPACE,
            layout.positions.map { (id, p) -> StoredVector(id, stamp, floatArrayOf(p.x, p.y, layout.radius, layout.fitRadius)) },
        )
    }

    /** The saved layout when it covers every one of [graph]'s memories and was made for [stamp]; otherwise null. */
    suspend fun load(vectors: MemoryVectorStore, stamp: Int, graph: WebGraph): WebLayout? {
        val wanted = graph.nodes.mapTo(hashSetOf()) { it.id }
        if (wanted.isEmpty()) return null
        val found = HashMap<String, FloatArray>()
        vectors.load(SPACE) { id, hash, vector -> if (hash == stamp && id in wanted && vector.size == 4) found[id] = vector }
        if (found.size != wanted.size) return null
        val any = found.values.first()
        return WebLayout(found.mapValues { WebPoint(it.value[0], it.value[1]) }, radius = any[2], fitRadius = any[3])
    }
}

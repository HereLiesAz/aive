package com.hereliesaz.geministrator.memory

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The 3D mycelial network's expensive part, kept (docs/architecture/SLEEP.md): the force layout of the memory web, worked out in sleep so that the
 * next hive opens with a finished model instead of computing it. The model need not be exact (the owner, 2026-12-15): a layout made for an earlier,
 * smaller web is still used. Memories it knows keep their places; ones added since are set beside a neighbour they are linked to (or on a ring, by
 * a fixed angle from their id), so the web grows without moving. Only when more than [MAX_NEW_FRACTION] of the memories are new is it worth a fresh
 * layout, which the next sleep makes. A layout is a cache of work: one row per memory in the bank's vector store under [SPACE], the point and the
 * radii in the vector. Losing it costs the time to compute it again.
/**
 * The 3D mycelial network's expensive part, kept (docs/architecture/SLEEP.md): the force layout of the memory web, worked out in sleep so that the
 * next hive opens with the finished model instead of computing it. A layout is a cache of work, like a vector: one row per memory in the bank's
 * vector store under [SPACE], the stamp of the graph it was made for in the row's hash, the point and the layout's radii in the vector. A layout for
 * another graph (the bank has changed) is never used; losing it costs the time to compute it again.
 */
internal object MycelialLayoutCache {
    const val SPACE = "mycelium-layout-v1"

    /** More new memories than this fraction of the web, and the saved layout is too far out of date to use. */
    const val MAX_NEW_FRACTION = 0.2f

    suspend fun save(vectors: MemoryVectorStore, layout: WebLayout) {
        vectors.save(
            SPACE,
            layout.positions.map { (id, p) -> StoredVector(id, 0, floatArrayOf(p.x, p.y, layout.radius, layout.fitRadius)) },
        )
    }

    /** An approximate layout for [graph] from the saved one, or null when there is none or too much of the web is new. */
    suspend fun approximate(vectors: MemoryVectorStore, graph: WebGraph): WebLayout? {
        if (graph.nodes.isEmpty()) return null
        val saved = HashMap<String, FloatArray>()
        vectors.load(SPACE) { id, _, vector -> if (vector.size == 4) saved[id] = vector }
        if (saved.isEmpty()) return null
        val missing = graph.nodes.count { it.id !in saved }
        if (missing > graph.nodes.size * MAX_NEW_FRACTION) return null
        val any = saved.values.first()
        val radius = any[2]
        val positions = HashMap<String, WebPoint>(graph.nodes.size * 2)
        for (node in graph.nodes) saved[node.id]?.let { positions[node.id] = WebPoint(it[0], it[1]) }
        val neighbours = HashMap<String, MutableList<String>>()
        for (edge in graph.edges) {
            neighbours.getOrPut(edge.from) { mutableListOf() } += edge.to
            neighbours.getOrPut(edge.to) { mutableListOf() } += edge.from
        }
        for (node in graph.nodes) {
            if (node.id in positions) continue
            val angle = (node.id.hashCode().toLong() and 0xFFFF).toFloat() / 0x10000 * (2 * PI.toFloat())
            val near = neighbours[node.id]?.firstNotNullOfOrNull { positions[it] }
            positions[node.id] = if (near != null) {
                WebPoint(near.x + radius * 0.02f * cos(angle), near.y + radius * 0.02f * sin(angle))
            } else {
                WebPoint(radius * 0.6f * cos(angle), radius * 0.6f * sin(angle))
            }
        }
        return WebLayout(positions, radius = radius, fitRadius = any[3])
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

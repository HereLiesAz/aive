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
 * radii in the vector, and one row under [EXTENT] with the radii of the layout saved last. A save adds rows and removes none, so a row with other
 * radii is from an earlier layout: its point is on another scale and is not used. Losing it costs the time to compute it again.
 */
internal object MycelialLayoutCache {
    const val SPACE = "mycelium-layout-v2"
    private const val EXTENT = "layout:extent"

    /** More new memories than this fraction of the web, and the saved layout is too far out of date to use. */
    const val MAX_NEW_FRACTION = 0.2f

    suspend fun save(vectors: MemoryVectorStore, layout: WebLayout) {
        vectors.save(
            SPACE,
            layout.positions.map { (id, p) -> StoredVector(id, 0, floatArrayOf(p.x, p.y, layout.radius, layout.fitRadius)) } +
                StoredVector(EXTENT, 0, floatArrayOf(0f, 0f, layout.radius, layout.fitRadius)),
        )
    }

    /** An approximate layout for [graph] from the saved one, or null when there is none or too much of the web is new. */
    suspend fun approximate(vectors: MemoryVectorStore, graph: WebGraph): WebLayout? {
        if (graph.nodes.isEmpty()) return null
        val saved = HashMap<String, FloatArray>()
        vectors.load(SPACE) { id, _, vector -> if (vector.size == 4) saved[id] = vector }
        val extent = saved.remove(EXTENT) ?: return null
        saved.values.removeAll { it[2] != extent[2] || it[3] != extent[3] }
        val missing = graph.nodes.count { it.id !in saved }
        if (missing > graph.nodes.size * MAX_NEW_FRACTION) return null
        val radius = extent[2]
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
        return WebLayout(positions, radius = radius, fitRadius = extent[3])
    }
}

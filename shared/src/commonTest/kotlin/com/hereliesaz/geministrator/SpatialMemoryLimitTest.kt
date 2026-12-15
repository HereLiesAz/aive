package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.memory.WebNode
import kotlin.test.Test
import kotlin.test.assertEquals

class SpatialMemoryLimitTest {
    private fun node(id: String, size: Float) = WebNode(id, WebGroup.Phrase, "note", id, id, size, 0L, emptyList())

    @Test
    fun aSmallWebIsLaidOutWhole() {
        val nodes = (0 until 5).map { node("n$it", it.toFloat()) }
        assertEquals(nodes, largestSpatialNodes(nodes, limit = 5))
    }

    @Test
    fun aLargeWebKeepsItsLargestInTheirOriginalOrder() {
        val nodes = (0 until 10).map { node("n$it", (it % 5).toFloat()) }
        // Sizes 0..4 twice; the four largest are the two 4s and the two 3s.
        assertEquals(listOf("n3", "n4", "n8", "n9"), largestSpatialNodes(nodes, limit = 4).map { it.id })
    }

    @Test
    fun theProjectionNeverLaysOutMoreThanTheLimit() {
        val nodes = (0 until SPATIAL_MEMORY_NODE_LIMIT + 50).map { node("n$it", (it % 7).toFloat()) }
        assertEquals(SPATIAL_MEMORY_NODE_LIMIT, largestSpatialNodes(nodes).size)
    }
}

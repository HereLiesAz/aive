package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The world's vertices are appended without copying what is there, and come out in the order they went in. */
class FloatChunksTest {
    @Test
    fun whatWentInComesOutInOrderAcrossManyChunks() {
        val chunks = FloatChunks()
        // More than the first chunk, the doubling ones and a few of the largest: 1.3 million floats in sixteens.
        val total = 1_300_000 / SPATIAL_VERTEX_FLOATS * SPATIAL_VERTEX_FLOATS
        var next = 0f
        var at = 0
        while (at < total) {
            val start = chunks.reserve(SPATIAL_VERTEX_FLOATS)
            for (k in 0 until SPATIAL_VERTEX_FLOATS) chunks.array[start + k] = next++
            at += SPATIAL_VERTEX_FLOATS
        }
        assertEquals(total, chunks.size)
        val out = FloatArray(total + 3)
        chunks.copyInto(out, 3)
        assertContentEquals(FloatArray(total) { it.toFloat() }, out.copyOfRange(3, total + 3))
        assertEquals(0f, out[0])
    }

    @Test
    fun noChunkIsLargerThanFourMegabytesAndTheyStartSmall() {
        assertEquals(4 * 1024 * 1024, FloatChunks.MAX_CHUNK_FLOATS * 4)
        assertTrue(FloatChunks.FIRST_CHUNK_FLOATS * 4 <= 16 * 1024)
        assertEquals(0, FloatChunks.FIRST_CHUNK_FLOATS % SPATIAL_VERTEX_FLOATS)
        assertEquals(0, FloatChunks.MAX_CHUNK_FLOATS % SPATIAL_VERTEX_FLOATS)
    }

    @Test
    fun anEmptyOneCopiesNothing() {
        val chunks = FloatChunks()
        val out = FloatArray(4) { 9f }
        chunks.copyInto(out, 0)
        assertEquals(0, chunks.size)
        assertContentEquals(FloatArray(4) { 9f }, out)
    }
}

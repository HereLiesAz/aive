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

    /** A segment standing in for the native core's: [floats] floats counting up from [first]; counts its release. */
    private class FakeLease(val first: Float, override val floats: Int) : WorldSegment() {
        var released = 0
        override fun copyTo(out: FloatArray, at: Int) { for (k in 0 until floats) out[at + k] = first + k }
        override fun release() { released++ }
    }

    @Test
    fun aLeasedSegmentKeepsItsPlaceBetweenWhatWasBuiltBeforeAndAfter() {
        val chunks = FloatChunks()
        val lease = FakeLease(100f, SPATIAL_VERTEX_FLOATS * 2)
        val v = SPATIAL_VERTEX_FLOATS
        chunks.reserve(v).also { for (k in 0 until v) chunks.array[it + k] = k.toFloat() }
        chunks.lease(lease)
        chunks.reserve(v).also { for (k in 0 until v) chunks.array[it + k] = 500f + k }
        assertEquals(v * 4, chunks.size)
        val out = FloatArray(v * 4)
        chunks.copyInto(out, 0)
        assertEquals(0f, out[0]); assertEquals(100f, out[v]); assertEquals(100f + 2 * v - 1, out[3 * v - 1]); assertEquals(500f, out[3 * v])
        val parts = chunks.segments()
        assertEquals(listOf(true, false, true), parts.map { it is HeapSegment })
        chunks.release()
        assertEquals(1, lease.released)
    }

    @Test
    fun aWorldMadeOfSegmentsIsOneArrayOnceAskedAndLetsGoOfItsLeases() {
        val lease = FakeLease(1f, SPATIAL_VERTEX_FLOATS)
        val world = SpatialWorldMesh(listOf(HeapSegment(FloatArray(SPATIAL_VERTEX_FLOATS) { -1f }, SPATIAL_VERTEX_FLOATS), lease), SPATIAL_VERTEX_FLOATS)
        assertEquals(SPATIAL_VERTEX_FLOATS * 2, world.floats)
        val all = world.vertices
        assertEquals(SPATIAL_VERTEX_FLOATS * 2, all.size)
        assertEquals(-1f, all[0]); assertEquals(1f, all[SPATIAL_VERTEX_FLOATS])
        assertEquals(1, lease.released, "the lease ends when the world is one array")
        assertTrue(world.vertices === all, "asked again, the same array, no second copy")
    }
}

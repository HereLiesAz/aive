package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertTrue

/** The peripheral biosphere is deterministic, bounded and light. */
class SpatialSubstrateTest {
    private val none = emptyList<SpatialPoint>()

    @Test
    fun theSameSeedMakesTheSameCellsAndOtherSeedsMakeOthers() {
        assertTrue(substrateLayout(none, 7) == substrateLayout(none, 7))
        assertTrue(substrateLayout(none, 7) != substrateLayout(none, 8))
        assertTrue(substrateLayout(none).size in 40..68, "${substrateLayout(none).size} cells")
    }

    @Test
    fun noCellTouchesSomethingReal() {
        val real = listOf(SpatialPoint(3f, 1f, 2f), SpatialPoint(-4f, 0f, 1f))
        for (cell in substrateLayout(real, 3)) real.forEach { assertTrue((it - cell.position).length() >= 1.05f + cell.size) }
    }

    @Test
    fun theBiosphereIsAFewHundredThousandVerticesAtMost() {
        val frame = SpatialRenderFrame(emptyList(), emptyList(), emptyList(), substrateSeed = 123)
        val floats = frame.staticTriangles()
        val vertices = floats.size / SPATIAL_VERTEX_FLOATS
        println("SUBSTRATE verts=$vertices")
        assertTrue(floats.all(Float::isFinite))
        assertTrue(vertices in 1..600_000, "$vertices vertices")
    }
}

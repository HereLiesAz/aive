package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The far water's cells are a few shapes drawn once for every place they have (SpatialInstances), not a mesh of their own each. */
class SpatialInstancesTest {
    private val queen = SpatialRenderBody("queen", SpatialPoint.Origin, spatialSeed("queen"), "Nucleus", "Idle", 0f, .42f)
    private fun world(quality: SpatialQuality) =
        SpatialRenderFrame(listOf(queen), emptyList(), emptyList(), substrateSeed = 7, quality = quality).staticMesh()

    @Test
    fun cellsShareAHandfulOfShapes() {
        val mesh = world(SpatialQuality.Balanced)
        val instances = mesh.instances
        assertTrue(instances.instanceCount > instances.shapes, "${instances.instanceCount} places over ${instances.shapes} shapes")
        assertTrue(instances.shapes in 1..44, "${instances.shapes} shapes")
    }

    @Test
    fun theTableAccountsForEveryPlaceAndTheTemplatesHeadTheWorld() {
        val mesh = world(SpatialQuality.Lean)
        val instances = mesh.instances
        var places = 0; var end = 0
        for (k in 0 until instances.shapes) {
            val first = instances.table[k * 3]; val count = instances.table[k * 3 + 1]
            assertEquals(end, first, "templates are laid end to end")
            end = first + count
            places += instances.table[k * 3 + 2]
        }
        assertEquals(instances.instanceCount, places)
        assertEquals(instances.templateFloats, end * SPATIAL_VERTEX_FLOATS)
        assertTrue(mesh.vertices.size >= instances.templateFloats)
    }

    @Test
    fun theMemoryNetworksBeadsAreInstancesOfOneOctahedronDrawnTranslucent() {
        val rng = kotlin.random.Random(9)
        fun at() = SpatialPoint(rng.nextFloat() * 40f - 20f, rng.nextFloat() * 4f - 2f, rng.nextFloat() * 40f - 20f)
        val cords = List(300) { SpatialRenderCord(spatialHyphaPoints("m$it", at(), at()), .015f + .032f * rng.nextFloat(), "Memory") }
        val mesh = SpatialRenderFrame(emptyList(), emptyList(), cords, quality = SpatialQuality.Lean).staticMesh()
        val instances = mesh.instances
        assertEquals(1, instances.shapes, "the bead is the only shape")
        assertEquals(0, instances.glassFrom, "and it is translucent")
        assertEquals(24 * SPATIAL_VERTEX_FLOATS, instances.templateFloats, "one octahedron, held once")
        assertTrue(instances.instanceCount >= 300, "at least a bead on every strand")
        val after = (mesh.vertices.size + instances.places.size) * 4 / 1_000_000.0
        val before = (mesh.vertices.size + instances.instanceCount * 24 * SPATIAL_VERTEX_FLOATS) * 4 / 1_000_000.0
        println("MYCELIUMSIZE 300 strands, Lean: $before MB as vertices, $after MB with the beads instanced")
        assertTrue(after < before * .75, "$after MB against $before MB")
    }
}

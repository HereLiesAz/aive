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
}

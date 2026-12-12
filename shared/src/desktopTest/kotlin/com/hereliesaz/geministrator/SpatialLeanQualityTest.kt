package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertTrue

/** A phone builds the world Lean: its far water was about 40 MB of vertices, which a phone's heap could not hold twice while it rebuilt. */
class SpatialLeanQualityTest {
    private val queen = SpatialRenderBody("queen", SpatialPoint.Origin, spatialSeed("queen"), "Nucleus", "Idle", 0f, .42f)
    private fun megabytes(quality: SpatialQuality) =
        SpatialRenderFrame(listOf(queen), emptyList(), emptyList(), substrateSeed = 7, quality = quality).staticMesh().let { it.vertices.size + it.instances.places.size } * 4 / 1_000_000.0

    @Test
    fun theLeanWorldIsAFractionOfTheBalancedOne() {
        val balanced = megabytes(SpatialQuality.Balanced)
        val lean = megabytes(SpatialQuality.Lean)
        println("LEANSIZE lean=$lean MB balanced=$balanced MB")
        assertTrue(lean < balanced, "lean $lean MB, balanced $balanced MB")
        assertTrue(lean < 15.0, "a lean world is $lean MB")
    }

    @Test
    fun cinematicStaysTheBiggest() {
        assertTrue(megabytes(SpatialQuality.Cinematic) > megabytes(SpatialQuality.Balanced))
    }
}

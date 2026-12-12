package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialDetailTest {
    private fun creature(id: String, x: Float, state: String = "Idle") =
        SpatialRenderBody(id, SpatialPoint(x, 0f, 0f), spatialSeed(id), "Creature", state, 0f, .4f)

    private val row = (0 until 6).map { creature("c$it", x = it * 5f) }

    @Test
    fun aComputerBuildsEverythingFullUntilTheHiveIsHuge() {
        assertEquals(emptyMap(), spatialDetails(row, SpatialQuality.Balanced, crowded = false, focus = null))
        assertEquals(emptyMap(), spatialDetails(row, SpatialQuality.Cinematic, crowded = false, focus = SpatialPoint.Origin))
    }

    @Test
    fun aHugeHiveBuildsTheLeastRelevantReducedAndTheRelevantFull() {
        val many = (0 until SPATIAL_FULL_CROWD + 5).map { creature("c$it", x = it.toFloat() * 3f) }

        val details = spatialDetails(many, SpatialQuality.Balanced, crowded = false, focus = SpatialPoint.Origin)

        assertEquals(5, details.size)
        assertTrue(details.values.all { it == SpatialDetail.Reduced })
        assertTrue("c0" !in details, "the one at the focus is built Full")
        assertTrue("c44" in details, "the farthest is built Reduced")
    }

    @Test
    fun aPhoneWithNothingSelectedAndNothingAtWorkIsBuiltAsBefore() {
        assertEquals(emptyMap(), spatialDetails(row, SpatialQuality.Lean, crowded = false, focus = null))
    }

    @Test
    fun aPhoneBuildsTheSelectedCreatureFull() {
        val details = spatialDetails(row, SpatialQuality.Lean, crowded = false, focus = SpatialPoint(10f, 0f, 0f))

        assertEquals(mapOf("c2" to SpatialDetail.Full), details)
    }

    @Test
    fun aPhoneBuildsAtMostAFewFullAndThoseAtWorkAfterTheSelectedOne() {
        val busy = (0 until 6).map { creature("c$it", x = it * 5f, state = "Running") }

        val details = spatialDetails(busy, SpatialQuality.Lean, crowded = false, focus = SpatialPoint(10f, 0f, 0f))

        assertEquals(SPATIAL_LEAN_FULL_DETAIL, details.size)
        assertTrue("c2" in details, "the selected one is first")
        assertTrue(details.values.all { it == SpatialDetail.Full })
    }

    @Test
    fun aPhoneCrowdStaysSparseExceptWhatMatters() {
        val details = spatialDetails(row, SpatialQuality.Lean, crowded = true, focus = SpatialPoint(0f, 0f, 0f))

        assertEquals(mapOf("c0" to SpatialDetail.Full), details)
        assertEquals(SpatialDetail.Sparse, spatialBaselineDetail(SpatialQuality.Lean, crowded = true))
        assertEquals(SpatialDetail.Reduced, spatialBaselineDetail(SpatialQuality.Lean, crowded = false))
        assertEquals(SpatialDetail.Full, spatialBaselineDetail(SpatialQuality.Balanced, crowded = true))
    }
}

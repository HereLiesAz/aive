package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A creature's name goes out of focus with the creature, along the lens's own curve: no step anywhere between sharp and soft. */
class HudLabelBlurTest {
    @Test
    fun inFocusIsSharpAndFullDefocusIsTheWidest_inFrontBlursLikeBehind() {
        assertEquals(0f, hudLabelBlurDp(0f))
        assertEquals(HUD_LABEL_MAX_BLUR_DP, hudLabelBlurDp(1f))
        assertEquals(HUD_LABEL_MAX_BLUR_DP, hudLabelBlurDp(-1f))
        assertEquals(HUD_LABEL_MAX_BLUR_DP, hudLabelBlurDp(5f), "held to the widest")
        assertEquals(0f, hudLabelBlurDp(Float.NaN))
    }

    @Test
    fun theBlurGrowsWithoutAStep() {
        var last = hudLabelBlurDp(0f)
        var biggestStep = 0f
        for (i in 1..100) {
            val now = hudLabelBlurDp(i / 100f)
            assertTrue(now >= last, "never softer as defocus grows")
            biggestStep = maxOf(biggestStep, now - last)
            last = now
        }
        assertTrue(biggestStep < HUD_LABEL_MAX_BLUR_DP / 50f, "no step: the biggest is $biggestStep")
        assertTrue(hudLabelBlurDp(.01f) > 0f, "a little out of focus is a little soft, not sharp")
    }

    @Test
    fun theNameFollowsTheLensesCurveAcrossRange() {
        val optics = SpatialOptics(SpatialPoint.Origin, focusDepth = 10f, aperture = SPATIAL_FOCUS_APERTURE)
        val ranges = (0..60).map { 10f + it * .5f }
        val blurs = ranges.map { hudLabelBlurDp(optics.blurAt(SpatialPoint(0f, 0f, it))) }
        assertEquals(0f, blurs.first())
        assertTrue(blurs.zipWithNext().all { (a, b) -> b >= a }, "softer the further from focus")
        assertTrue(blurs.last() > blurs[blurs.size / 2], "and still softer further out")
    }
}

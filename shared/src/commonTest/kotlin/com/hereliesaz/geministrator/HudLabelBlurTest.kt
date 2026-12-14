package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A creature's name goes out of focus with the creature, by the lens's own blur disc: half its radius, as a Gaussian, with no step or ceiling of its own. */
class HudLabelBlurTest {
    @Test
    fun inFocusIsSharpAndTheNameIsAsSoftAsHalfTheDisc_inFrontBlursLikeBehind() {
        assertEquals(0f, hudLabelBlurDp(0f))
        assertEquals(10f, hudLabelBlurDp(20f))
        assertEquals(10f, hudLabelBlurDp(-20f))
        assertEquals(0f, hudLabelBlurDp(Float.NaN))
        assertEquals(HUD_LABEL_MAX_BLUR_DP, hudLabelBlurDp(500f), "held to the widest a layer is blurred")
    }

    @Test
    fun theBlurGrowsWithoutAStepAlongTheLensesDisc() {
        val lens = SpatialRenderCamera(SpatialPoint.Origin, SpatialPoint(0f, 0f, 30f), false).optics()
        var last = 0f
        var biggestStep = 0f
        var z = 1f
        while (z <= 120f) {
            val now = hudLabelBlurDp(lens.radiusDpAt(SpatialPoint(0f, 0f, z)))
            if (z > 30f) {
                assertTrue(now >= last - .0001f, "never sharper further behind the focus")
                biggestStep = maxOf(biggestStep, now - last)
            }
            last = now
            z += .25f
        }
        assertTrue(biggestStep < 1f, "no step: the biggest is $biggestStep dp")
        assertEquals(0f, hudLabelBlurDp(lens.radiusDpAt(SpatialPoint(0f, 0f, 30f))))
    }
}

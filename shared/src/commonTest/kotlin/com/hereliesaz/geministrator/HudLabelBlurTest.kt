package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A creature's name goes out of focus with the creature: the lens's circle of confusion, as a blur in dp. */
class HudLabelBlurTest {
    @Test
    fun aNameInFocusOrSelectedIsSharp() {
        assertEquals(0f, hudLabelBlurDp(0f, selected = false))
        assertEquals(0f, hudLabelBlurDp(.05f, selected = false), "barely soft stays sharp")
        assertEquals(0f, hudLabelBlurDp(1f, selected = true), "the selected one is the subject")
        assertEquals(0f, hudLabelBlurDp(Float.NaN, selected = false))
    }

    @Test
    fun theFurtherFromFocusTheSofter_andInFrontBlursLikeBehind() {
        val near = hudLabelBlurDp(.3f, false)
        val far = hudLabelBlurDp(.9f, false)
        assertTrue(near > 0f && far > near)
        assertEquals(far, hudLabelBlurDp(-.9f, false))
        assertEquals(HUD_LABEL_MAX_BLUR_DP, hudLabelBlurDp(1f, false))
        assertEquals(HUD_LABEL_MAX_BLUR_DP, hudLabelBlurDp(5f, false), "held to the widest")
    }

    @Test
    fun theLensGivesTheCreatureItsBlurAtItsRange() {
        val optics = SpatialOptics(SpatialPoint.Origin, focusDepth = 10f, aperture = SPATIAL_FOCUS_APERTURE)
        assertEquals(0f, optics.blurAt(SpatialPoint(0f, 0f, 10f)))
        assertTrue(optics.blurAt(SpatialPoint(0f, 0f, 40f)) != 0f)
    }
}

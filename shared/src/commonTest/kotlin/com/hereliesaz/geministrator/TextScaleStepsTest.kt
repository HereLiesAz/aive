package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextScaleStepsTest {
    @Test
    fun theStepsAreAscendingAndIncludeTheDefault() {
        assertEquals(TextScaleSteps.steps.sorted(), TextScaleSteps.steps)
        assertTrue(TextScaleSteps.DEFAULT in TextScaleSteps.steps)
        assertEquals(listOf(85, 100, 115, 130, 150), TextScaleSteps.steps)
    }

    @Test
    fun aStrayValueSnapsToTheNearestStep() {
        assertEquals(85, TextScaleSteps.nearest(0))
        assertEquals(150, TextScaleSteps.nearest(500))
        assertEquals(115, TextScaleSteps.nearest(112))
        assertEquals(115, TextScaleSteps.nearest(108)) // 100 and 115 are 8 and 7 away
    }

    @Test
    fun largerAndSmallerStopAtTheEnds() {
        assertEquals(115, TextScaleSteps.larger(100))
        assertEquals(150, TextScaleSteps.larger(150))
        assertEquals(85, TextScaleSteps.smaller(100))
        assertEquals(85, TextScaleSteps.smaller(85))
    }

    @Test
    fun theFontScaleIsTheSystemsTimesTheKeepers() {
        assertEquals(1.0f, TextScaleSteps.fontScale(1.0f, 100))
        assertEquals(1.3f * 1.5f, TextScaleSteps.fontScale(1.3f, 150))
        assertEquals(0.85f, TextScaleSteps.fontScale(1.0f, 85))
    }
}

class SectionRulesTest {
    @Test
    fun spacingAndTouchTargetsMeetTheConvention() {
        assertTrue(SectionRules.MIN_TOUCH_DP >= 48)
        assertTrue(SectionRules.ITEM_PADDING_DP >= 12)
    }

    @Test
    fun contrastMatchesTheWcagReferenceValues() {
        assertEquals(21.0, SectionRules.contrastOver(Color.White, Color.Black), 0.01)
        assertEquals(1.0, SectionRules.contrastOver(Color.White, Color.White), 0.01)
    }

    @Test
    fun aControlEdgeIsVisibleOverADarkGlass() {
        val glass = Color(0xFF1A1A1A)
        assertTrue(SectionRules.contrastOver(HudInk.copy(alpha = 0.9f), glass) >= SectionRules.MIN_CONTRAST)
    }
}

package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

/** The keyboard is counted once: the prompts' measured height includes it, the HUD's inset for them does not. */
class PromptsHeightTest {
    @Test fun keyboardIsNotCountedTwice() = assertEquals(300, promptsHeightPx(measuredPx = 1100, imePx = 800))
    @Test fun withoutKeyboardTheMeasureStands() = assertEquals(300, promptsHeightPx(measuredPx = 300, imePx = 0))
    @Test fun neverNegative() = assertEquals(0, promptsHeightPx(measuredPx = 100, imePx = 800))
}

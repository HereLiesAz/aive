package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MotionPlanTest {
    @Test
    fun aDeviceWithRoomKeepsAllMotion() {
        // 14 ms at full motion with motion costing 8: base 6, so even full (14) fits the 22 ms budget.
        assertEquals(1f, MotionPlan.fit(frameMillis = 14f, atScale = 1f, costMillis = 8f, budgetMillis = 22f))
    }

    @Test
    fun aDeviceShortOfRoomGetsTheMostMotionThatFits() {
        // 30 ms at full with motion costing 12: base 18, budget 22 leaves 4 ms, a third of the cost.
        assertEquals(1f / 3f, MotionPlan.fit(30f, 1f, 12f, 22f), 0.001f)
    }

    @Test
    fun whenTheBaseAloneIsOverBudgetNoMotionFits() {
        assertEquals(0f, MotionPlan.fit(50f, 1f, 8f, 22f))
    }

    @Test
    fun theBaseIsWhatWasMeasuredLessTheMotionInIt() {
        // 26 ms measured at half motion costing 8: base 22, no room at all.
        assertEquals(0f, MotionPlan.fit(26f, 0.5f, 8f, 22f))
        // 20 ms at half: base 16, room 6 of 8.
        assertEquals(0.75f, MotionPlan.fit(20f, 0.5f, 8f, 22f), 0.001f)
    }

    @Test
    fun theCostComesFromFullAndHalfFramesOrIsUnknown() {
        assertEquals(8f, MotionPlan.costFrom(fullMillis = 20f, halfMillis = 16f))
        assertNull(MotionPlan.costFrom(20f, null))
        assertNull(MotionPlan.costFrom(16f, 16f))
    }

    @Test
    fun slowFramesStepMotionDownAtOnce() {
        MotionFit.reset()
        var changed: Float? = null
        // A window of 40 ms frames at full motion with the default cost: base 32, nothing fits.
        repeat(60) { if (changed == null) changed = MotionFit.observe(40f, 1f) }
        assertNotNull(changed)
        assertTrue(changed!! < 0.5f)
        MotionFit.reset()
    }
}

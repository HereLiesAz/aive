package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AdaptiveQualityTest {
    private val plenty = { 1_000L * 1024 * 1024 }
    private val scarce = { 100L * 1024 * 1024 }

    /** Feeds [seconds] of frames of [frameMillis] each; returns every change it made, in order. */
    private fun run(q: AdaptiveQuality, frameMillis: Float, seconds: Int, headroom: () -> Long? = plenty): List<SpatialQuality> {
        val changes = mutableListOf<SpatialQuality>()
        repeat((seconds * 1000 / frameMillis).toInt()) { q.observe(frameMillis, headroom)?.let(changes::add) }
        return changes
    }

    @Test
    fun aSlowDeviceStepsDownOnceAfterThreeSlowWindowsAndStaysThere() {
        val q = AdaptiveQuality(SpatialQuality.Balanced)

        assertEquals(emptyList(), run(q, 60f, 5))
        assertEquals(listOf(SpatialQuality.Lean), run(q, 60f, 3))
        assertEquals(SpatialQuality.Lean, q.level)
        // It does not step down again, and a smooth spell afterwards does not raise it: it was lowered because it could not keep up.
        assertEquals(emptyList(), run(q, 60f, 10))
        assertEquals(emptyList(), run(q, 10f, 30))
        assertEquals(SpatialQuality.Lean, q.level)
    }

    @Test
    fun aBriefStallDoesNotStepDown() {
        val q = AdaptiveQuality(SpatialQuality.Balanced)

        assertEquals(emptyList(), run(q, 60f, 2))
        assertEquals(emptyList(), run(q, 16f, 10))
        assertEquals(emptyList(), run(q, 60f, 2))
        assertEquals(SpatialQuality.Balanced, q.level)
    }

    @Test
    fun aSmoothPhoneWithRoomStepsUpToBalancedOnce() {
        val q = AdaptiveQuality(SpatialQuality.Lean)

        assertEquals(listOf(SpatialQuality.Balanced), run(q, 12f, 10))
        assertEquals(emptyList(), run(q, 12f, 20))
    }

    @Test
    fun aSmoothPhoneWithoutRoomStaysLean() {
        assertEquals(emptyList(), run(AdaptiveQuality(SpatialQuality.Lean), 12f, 20, scarce))
        assertEquals(emptyList(), run(AdaptiveQuality(SpatialQuality.Lean), 12f, 20) { null })
    }

    @Test
    fun aMiddlingDeviceStaysWhereItIs() {
        val q = AdaptiveQuality(SpatialQuality.Lean)

        assertEquals(emptyList(), run(q, 33f, 30))
        assertEquals(SpatialQuality.Lean, q.level)
    }

    @Test
    fun cinematicIsReadAsBalancedAndNeverSetByIt() {
        assertEquals(SpatialQuality.Balanced, AdaptiveQuality(SpatialQuality.Cinematic).level)
    }

    @Test
    fun junkFrameTimesAreIgnored() {
        val q = AdaptiveQuality(SpatialQuality.Balanced)

        assertNull(q.observe(Float.NaN) { null })
        assertNull(q.observe(-5f) { null })
        assertNull(q.observe(0f) { null })
    }
}

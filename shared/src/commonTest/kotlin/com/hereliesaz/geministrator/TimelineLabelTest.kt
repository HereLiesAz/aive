package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

class TimelineLabelTest {
    @Test
    fun namesNeverOverlapAndStayOnTheRail() {
        assertEquals(listOf(0f, 16f, 50f), stackedLabels(listOf(0f, 2f, 50f), 16f, 100f))
        assertEquals(listOf(68f, 84f), stackedLabels(listOf(96f, 98f), 16f, 100f))
        assertEquals(2, stackedLabels(listOf(0f, 1f, 2f), 16f, 40f).size)
    }
}

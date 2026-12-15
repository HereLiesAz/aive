package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SleepStateTest {
    @Test
    fun theStateFollowsTheAppAndTheSwarm() {
        assertEquals(SleepState.Awake, SleepState.of(appRunning = true, swarmRunning = true, swarmPaused = false))
        assertEquals(SleepState.Sleeping, SleepState.of(appRunning = true, swarmRunning = false, swarmPaused = false))
        assertEquals(SleepState.Napping, SleepState.of(appRunning = true, swarmRunning = true, swarmPaused = true))
        assertEquals(SleepState.DeepRem, SleepState.of(appRunning = false, swarmRunning = false, swarmPaused = false))
    }

    @Test
    fun deeperSleepAllowsMore() {
        assertFalse(SleepState.Awake.allowsHeavy)
        assertTrue(SleepState.Sleeping.allowsHeavy)
        assertFalse(SleepState.Sleeping.allowsSecondStage)
        assertTrue(SleepState.Napping.allowsSecondStage)
        assertFalse(SleepState.Napping.allowsLongTerm)
        assertTrue(SleepState.DeepRem.allowsLongTerm)
    }
}

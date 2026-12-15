package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SleepStateTest {
    @Test
    fun theStateFollowsTheAppTheSwarmAndTheBacklog() {
        assertEquals(SleepState.Awake, SleepState.of(appRunning = true, swarmWorking = true, backlogPending = true))
        assertEquals(SleepState.Napping, SleepState.of(appRunning = true, swarmWorking = false, backlogPending = true))
        assertEquals(SleepState.Sleeping, SleepState.of(appRunning = true, swarmWorking = false, backlogPending = false))
        assertEquals(SleepState.DeepRem, SleepState.of(appRunning = false, swarmWorking = false, backlogPending = true))
    }

    @Test
    fun theBacklogCatchesUpBeforeHeavyWorkAndHeavyWorkOnlyAsleep() {
        assertFalse(SleepState.Awake.allowsBacklog)
        assertTrue(SleepState.Napping.allowsBacklog)
        assertFalse(SleepState.Napping.allowsHeavyShort)
        assertTrue(SleepState.Sleeping.allowsHeavyShort)
        assertTrue(SleepState.Sleeping.allowsHeavyLong)
        assertFalse(SleepState.Sleeping.allowsLongTerm)
        assertTrue(SleepState.DeepRem.allowsLongTerm)
    }
}

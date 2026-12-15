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

class PendingSleepWorkTest {
    @Test
    fun nothingLeftSchedulesNothingAndLongWorkWaitsForChargeAndIdle() {
        assertEquals(null, PendingSleepWork(0, 0, 0).schedule())
        assertEquals(DeepRemSchedule(requiresChargingAndIdle = false), PendingSleepWork(2, 0, 1).schedule())
        assertEquals(DeepRemSchedule(requiresChargingAndIdle = true), PendingSleepWork(0, 0, 1).schedule())
        assertEquals(DeepRemSchedule(requiresChargingAndIdle = true), PendingSleepWork(0, 0, 0, secondStageMemories = 40).schedule())
        assertEquals(DeepRemSchedule(requiresChargingAndIdle = true), PendingSleepWork(0, 0, 0, banksWithoutLayout = 1).schedule())
    }
}

package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResourcePolicyTest {
    private val roomy = 400L * 1024 * 1024

    @Test
    fun aComfortableDeviceChangesNothing() {
        val levers = ResourcePolicy.decide(DeviceConditions(batteryPercent = 80, charging = false, heapHeadroomBytes = roomy))
        assertEquals(ResourceLevers(), levers)
        assertNull(levers.why)
    }

    @Test
    fun aLowBatteryTurnsMotionDownAndHoldsBackMemoryWork() {
        val levers = ResourcePolicy.decide(DeviceConditions(batteryPercent = 10, charging = false, heapHeadroomBytes = roomy))
        assertTrue(levers.motionCeiling < 0.5f)
        assertTrue(levers.leanWorld)
        assertFalse(levers.consolidate)
        assertEquals(ResourcePolicy.EMBED_BATCH_STRAINED, levers.embedBatch)
        assertNotNull(levers.why)
    }

    @Test
    fun beingPluggedInLiftsTheBatteryStrain() {
        val levers = ResourcePolicy.decide(DeviceConditions(batteryPercent = 10, charging = true, heapHeadroomBytes = roomy))
        assertEquals(ResourceLevers(), levers)
    }

    @Test
    fun aHotDeviceStopsMemoryWorkEvenOnCharge() {
        val levers = ResourcePolicy.decide(DeviceConditions(charging = true, thermal = ThermalState.Critical, heapHeadroomBytes = roomy))
        assertFalse(levers.consolidate)
        assertTrue(levers.leanWorld)
    }

    @Test
    fun aHotButPluggedInDeviceStillDoesMemoryWorkUntilItIsCritical() {
        val levers = ResourcePolicy.decide(DeviceConditions(charging = true, thermal = ThermalState.Hot, heapHeadroomBytes = roomy))
        assertTrue(levers.consolidate)
        assertTrue(levers.leanWorld)
    }

    @Test
    fun lowMemoryTurnsTheWorldLeanButLeavesMotionMostlyAlone() {
        val levers = ResourcePolicy.decide(DeviceConditions(heapHeadroomBytes = 100L * 1024 * 1024))
        assertFalse(levers.leanWorld)
        assertTrue(levers.motionCeiling > 0.6f)
        val critical = ResourcePolicy.decide(DeviceConditions(heapHeadroomBytes = 30L * 1024 * 1024))
        assertTrue(critical.leanWorld)
    }

    @Test
    fun theMotionCeilingNeverGoesBelowAFifth() {
        assertEquals(0.2f, ResourcePolicy.decide(DeviceConditions(thermal = ThermalState.Critical)).motionCeiling)
    }
}

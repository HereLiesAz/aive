package com.hereliesaz.aive

import com.hereliesaz.geministrator.ThermalState
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidDeviceConditionsTest {
    @Test
    fun androidsThermalStatusMapsToTheAppsFourStates() {
        assertEquals(ThermalState.Normal, AndroidDeviceConditions.thermalOf(0))
        assertEquals(ThermalState.Normal, AndroidDeviceConditions.thermalOf(1))
        assertEquals(ThermalState.Warm, AndroidDeviceConditions.thermalOf(2))
        assertEquals(ThermalState.Hot, AndroidDeviceConditions.thermalOf(3))
        assertEquals(ThermalState.Critical, AndroidDeviceConditions.thermalOf(4))
        assertEquals(ThermalState.Critical, AndroidDeviceConditions.thermalOf(6))
    }
}

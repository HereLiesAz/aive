package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopDeviceConditionsTest {
    @Test
    fun theKernelsBatteryStatusIsReadAsPluggedInOrNot() {
        assertEquals(true, DesktopDeviceConditions.chargingFrom("Charging\n"))
        assertEquals(true, DesktopDeviceConditions.chargingFrom("Full"))
        assertEquals(false, DesktopDeviceConditions.chargingFrom("Discharging"))
        assertNull(DesktopDeviceConditions.chargingFrom("Unknown"))
    }

    @Test
    fun theHottestZoneBecomesAThermalState() {
        assertEquals(ThermalState.Normal, DesktopDeviceConditions.thermalFromMilliCelsius(null))
        assertEquals(ThermalState.Normal, DesktopDeviceConditions.thermalFromMilliCelsius(60_000))
        assertEquals(ThermalState.Warm, DesktopDeviceConditions.thermalFromMilliCelsius(78_000))
        assertEquals(ThermalState.Hot, DesktopDeviceConditions.thermalFromMilliCelsius(88_000))
        assertEquals(ThermalState.Critical, DesktopDeviceConditions.thermalFromMilliCelsius(97_000))
    }

    @Test
    fun pmsetOutputGivesPercentAndPower() {
        val onBattery = "Now drawing from 'Battery Power'\n -InternalBattery-0 (id=1234)\t42%; discharging; 3:10 remaining present: true"
        assertEquals(42 to false, DesktopDeviceConditions.parsePmset(onBattery))
        val plugged = "Now drawing from 'AC Power'\n -InternalBattery-0 (id=1234)\t88%; charging; 0:40 remaining present: true"
        assertEquals(88 to true, DesktopDeviceConditions.parsePmset(plugged))
        assertEquals(null to null, DesktopDeviceConditions.parsePmset(""))
    }

    @Test
    fun aLinuxMachineIsReadFromTheKernelsFiles() {
        val root = File.createTempFile("sysfs", "").let { it.delete(); it.mkdirs(); it.deleteOnExit(); it }
        File(root, "power_supply/BAT0").mkdirs()
        File(root, "power_supply/BAT0/capacity").writeText("12\n")
        File(root, "power_supply/BAT0/status").writeText("Discharging\n")
        File(root, "thermal/thermal_zone0").mkdirs()
        File(root, "thermal/thermal_zone0/temp").writeText("90000\n")
        val read = DesktopDeviceConditions("Linux", root).read()
        assertEquals(12, read.batteryPercent)
        assertEquals(false, read.charging)
        assertEquals(ThermalState.Hot, read.thermal)
    }
}

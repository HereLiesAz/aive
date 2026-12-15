package com.hereliesaz.geministrator

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * What a laptop says about itself, for the resource governor (docs/architecture/ADAPTIVE_RESOURCES.md). Linux: the power-supply and thermal
 * files the kernel keeps (a few file reads). macOS: `pmset -g batt` (one short command). Windows and anything else: nothing is read, and
 * the governor works from memory headroom alone. A desktop with no battery reports none, which counts as plugged in.
 */
internal class DesktopDeviceConditions(
    private val osName: String = System.getProperty("os.name").orEmpty(),
    private val sysRoot: File = File("/sys/class"),
) {
    fun read(): DeviceConditions = when {
        "linux" in osName.lowercase() -> readLinux()
        "mac" in osName.lowercase() -> readMac()
        else -> DeviceConditions()
    }

    private fun readLinux(): DeviceConditions {
        val supply = File(sysRoot, "power_supply").listFiles().orEmpty()
        val battery = supply.firstOrNull { it.name.startsWith("BAT") }
        val percent = battery?.let { runCatching { File(it, "capacity").readText().trim().toInt() }.getOrNull() }
        val charging = battery?.let { runCatching { chargingFrom(File(it, "status").readText()) }.getOrNull() }
        val temps = File(sysRoot, "thermal").listFiles().orEmpty().filter { it.name.startsWith("thermal_zone") }
            .mapNotNull { runCatching { File(it, "temp").readText().trim().toInt() }.getOrNull() }
        return DeviceConditions(batteryPercent = percent, charging = charging, thermal = thermalFromMilliCelsius(temps.maxOrNull()))
    }

    private fun readMac(): DeviceConditions {
        val text = runCatching {
            val process = ProcessBuilder("pmset", "-g", "batt").redirectErrorStream(true).start()
            if (!process.waitFor(3, TimeUnit.SECONDS)) { process.destroyForcibly(); "" } else process.inputStream.bufferedReader().use { it.readText() }
        }.getOrDefault("")
        val (percent, charging) = parsePmset(text)
        return DeviceConditions(batteryPercent = percent, charging = charging)
    }

    internal companion object {
        /** The kernel's battery status as plugged in or not; null when it does not say. */
        fun chargingFrom(status: String): Boolean? = when (status.trim().lowercase()) {
            "charging", "full" -> true
            "discharging" -> false
            else -> null
        }

        /** The hottest thermal zone as the app's four states (the kernel reports thousandths of a degree Celsius). */
        fun thermalFromMilliCelsius(hottest: Int?): ThermalState = when {
            hottest == null -> ThermalState.Normal
            hottest >= 95_000 -> ThermalState.Critical
            hottest >= 85_000 -> ThermalState.Hot
            hottest >= 75_000 -> ThermalState.Warm
            else -> ThermalState.Normal
        }

        /** Battery percent and whether plugged in, from `pmset -g batt` output; a Mac with no battery says it draws from AC power. */
        fun parsePmset(text: String): Pair<Int?, Boolean?> {
            val percent = Regex("(\\d{1,3})%").find(text)?.groupValues?.get(1)?.toIntOrNull()
            val charging = when {
                text.contains("AC Power", ignoreCase = true) -> true
                text.contains("Battery Power", ignoreCase = true) -> false
                else -> null
            }
            return percent to charging
        }
    }
}

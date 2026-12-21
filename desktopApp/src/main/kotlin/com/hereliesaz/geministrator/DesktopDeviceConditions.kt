package com.hereliesaz.geministrator

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * What a laptop says about itself, for the resource governor (docs/architecture/ADAPTIVE_RESOURCES.md). Linux: the power-supply and thermal
 * files the kernel keeps (a few file reads). macOS: `pmset -g batt` (one short command). Windows: the battery's charge and status from
 * `Win32_Battery` through PowerShell, which is slow to start, so it runs on its own thread at most once a minute and a reading returns the
 * last answer. Windows' temperature needs an administrator and its battery saver has no command, so neither is read. Anything else: nothing
 * is read, and the governor works from memory headroom alone. A desktop with no battery reports none, which counts as plugged in.
 */
internal class DesktopDeviceConditions(
    private val osName: String = System.getProperty("os.name").orEmpty(),
    private val sysRoot: File = File("/sys/class"),
    private val windowsQuery: () -> String? = { queryWindowsBattery() },
    private val background: (Runnable) -> Unit = { Thread(it, "aive-windows-battery").apply { isDaemon = true }.start() },
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    @Volatile
    private var windows = DeviceConditions()

    /** When the Windows question was last asked; null before the first. */
    private var windowsAskedAt: Long? = null

    fun read(): DeviceConditions = when {
        "linux" in osName.lowercase() -> readLinux()
        "mac" in osName.lowercase() -> readMac()
        "windows" in osName.lowercase() -> readWindows()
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

    private fun readWindows(): DeviceConditions {
        val now = nowMillis()
        val asked = windowsAskedAt
        if (asked == null || now - asked >= WINDOWS_EVERY_MILLIS) {
            windowsAskedAt = now
            background(Runnable {
                val (percent, charging) = parseWindowsBattery(runCatching(windowsQuery).getOrNull().orEmpty())
                windows = DeviceConditions(batteryPercent = percent, charging = charging)
            })
        }
        return windows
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
        private const val WINDOWS_EVERY_MILLIS = 60_000L

        /** "charge status" of the first battery, nothing where there is none; null when PowerShell fails or takes over five seconds. */
        private fun queryWindowsBattery(): String? {
            val process = ProcessBuilder(
                "powershell", "-NoProfile", "-NonInteractive", "-Command",
                "Get-CimInstance Win32_Battery | Select-Object -First 1 | ForEach-Object { '{0} {1}' -f \$_.EstimatedChargeRemaining, \$_.BatteryStatus }",
            ).redirectErrorStream(true).start()
            process.outputStream.close()
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return null
            }
            return if (process.exitValue() == 0) process.inputStream.bufferedReader().use { it.readText() } else null
        }

        /**
         * Battery percent and whether plugged in, from the two numbers [queryWindowsBattery] prints. `BatteryStatus`: 1 discharging, 4 low
         * and 5 critical are running on the battery; 2 (on mains), 3 (full) and 6 to 9 (charging) are plugged in; anything else is not said.
         */
        fun parseWindowsBattery(text: String): Pair<Int?, Boolean?> {
            val numbers = text.trim().split(Regex("\\s+"))
            if (numbers.size != 2) return null to null
            val percent = numbers[0].toIntOrNull()?.takeIf { it in 0..100 }
            val charging = when (numbers[1].toIntOrNull()) {
                1, 4, 5 -> false
                2, 3, 6, 7, 8, 9 -> true
                else -> null
            }
            return percent to charging
        }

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

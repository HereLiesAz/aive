package com.hereliesaz.aive

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.hereliesaz.geministrator.DeviceConditions
import com.hereliesaz.geministrator.ThermalState

/**
 * What this phone says about itself, for the app's resource governor (docs/architecture/ADAPTIVE_RESOURCES.md): battery level and whether it
 * is charging, battery saver, the thermal state (Android 10 and up) and whether the connection is metered. Each is read with a few system
 * calls; one that fails is left out, and the governor works with what it has. Memory headroom is added by the shared code.
 */
internal class AndroidDeviceConditions(context: Context) {
    private val app = context.applicationContext

    fun read(): DeviceConditions {
        val battery = runCatching { app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val percent = battery?.let { intent ->
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) level * 100 / scale else null
        }
        val charging = battery?.let { intent ->
            when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
                BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
                else -> null
            }
        }
        val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val saver = runCatching { power?.isPowerSaveMode == true }.getOrDefault(false)
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { thermalOf(power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) }.getOrDefault(ThermalState.Normal)
        } else ThermalState.Normal
        val metered = runCatching { (app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.isActiveNetworkMetered }.getOrNull()
        return DeviceConditions(batteryPercent = percent, charging = charging, powerSaver = saver, thermal = thermal, metered = metered)
    }

    internal companion object {
        /** Android's thermal status, as the app's four states: none and light are normal, moderate is warm, severe is hot, the rest critical. */
        fun thermalOf(status: Int): ThermalState = when {
            status <= 1 /* NONE, LIGHT */ -> ThermalState.Normal
            status == 2 /* MODERATE */ -> ThermalState.Warm
            status == 3 /* SEVERE */ -> ThermalState.Hot
            else /* CRITICAL, EMERGENCY, SHUTDOWN */ -> ThermalState.Critical
        }
    }
}

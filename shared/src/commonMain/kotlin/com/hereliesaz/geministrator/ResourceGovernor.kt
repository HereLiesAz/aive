package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.russhwolf.settings.Settings

/*
 * The app turns its resource-heavy options up and down by what the device needs (docs/architecture/ADAPTIVE_RESOURCES.md).
 * Conditions come in from the platform, the policy below turns them into levers, and each lever is read where the cost is paid. The
 * keeper's own settings are ceilings the levers never raise past: this only turns things down, and back up when the device recovers.
 */

/** How hot the device says it is. */
enum class ThermalState { Normal, Warm, Hot, Critical }

/** What the device is doing now; null where the platform cannot say. */
data class DeviceConditions(
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val powerSaver: Boolean = false,
    val thermal: ThermalState = ThermalState.Normal,
    /** Memory the app can still take before its heap limit. */
    val heapHeadroomBytes: Long? = null,
    val metered: Boolean? = null,
)

/** What the resource-heavy options should be, given the device. */
data class ResourceLevers(
    /** Multiplies the motion the keeper allows, 0.2..1. */
    val motionCeiling: Float = 1f,
    /** The world is built Lean whatever it could bear (the keeper's own Cinematic is left alone). */
    val leanWorld: Boolean = false,
    /** Background memory consolidation may run now. */
    val consolidate: Boolean = true,
    /** Memories embedded per recall while catching up. */
    val embedBatch: Int = ResourcePolicy.EMBED_BATCH_FULL,
    /** Why the levers are not at their defaults, in a few words; null when they are. */
    val why: String? = null,
)

object ResourcePolicy {
    const val EMBED_BATCH_FULL: Int = 256
    const val EMBED_BATCH_STRAINED: Int = 48
    const val LOW_HEADROOM_BYTES: Long = 128L * 1024 * 1024
    const val CRITICAL_HEADROOM_BYTES: Long = 64L * 1024 * 1024

    /** How strained the device is, 0 (comfortable) to 1 (about to give up), and the reason for the biggest contributor. */
    internal fun strain(c: DeviceConditions): Pair<Float, String?> {
        val parts = buildList {
            if (c.powerSaver && c.charging != true) add(0.5f to "battery saver is on")
            val battery = c.batteryPercent
            if (battery != null && c.charging != true) {
                if (battery <= 15) add(0.7f to "the battery is low")
                else if (battery <= 30) add(0.3f to "the battery is getting low")
            }
            when (c.thermal) {
                ThermalState.Normal -> Unit
                ThermalState.Warm -> add(0.3f to "the device is warm")
                ThermalState.Hot -> add(0.7f to "the device is hot")
                ThermalState.Critical -> add(1f to "the device is too hot")
            }
            val headroom = c.heapHeadroomBytes
            if (headroom != null) {
                if (headroom < CRITICAL_HEADROOM_BYTES) add(0.8f to "memory is nearly used up")
                else if (headroom < LOW_HEADROOM_BYTES) add(0.4f to "memory is running low")
            }
        }
        val worst = parts.maxByOrNull { it.first } ?: return 0f to null
        return worst
    }

    /** The levers for [conditions]. Pure. */
    fun decide(conditions: DeviceConditions): ResourceLevers {
        val (strain, why) = strain(conditions)
        if (strain <= 0f) return ResourceLevers()
        val charging = conditions.charging == true
        return ResourceLevers(
            motionCeiling = (1f - 0.8f * strain).coerceIn(0.2f, 1f),
            leanWorld = strain >= 0.5f,
            // Heavy memory work waits when the device is hot or low, unless it is plugged in and not too hot.
            consolidate = !(strain >= 0.7f && !charging) && conditions.thermal != ThermalState.Critical,
            embedBatch = if (strain >= 0.5f) EMBED_BATCH_STRAINED else EMBED_BATCH_FULL,
            why = why,
        )
    }
}

/**
 * The device's current levers. Platform code reports conditions; a lever changes only after the same answer [AGREE] times running, so a
 * reading that flickers does not make the world rebuild or the memory work start and stop.
 */
object DeviceResources {
    private val settings by lazy { Settings() }

    /** Whether the app adjusts itself. On by default; off leaves every option at what the keeper set. */
    var auto: Boolean by mutableStateOf(settings.getBoolean(AUTO_KEY, true))
        private set

    /** What the options should be now. The defaults while [auto] is off. */
    var levers: ResourceLevers by mutableStateOf(ResourceLevers())
        private set

    private var candidate: ResourceLevers = ResourceLevers()
    private var agreed = 0

    fun updateAuto(on: Boolean) {
        auto = on
        settings.putBoolean(AUTO_KEY, on)
        if (!on) { candidate = ResourceLevers(); agreed = 0; levers = ResourceLevers() }
    }

    /** One reading of the device. */
    fun report(conditions: DeviceConditions) {
        if (!auto) return
        val next = ResourcePolicy.decide(conditions)
        if (next == levers) { candidate = next; agreed = 0; return }
        if (next == candidate) agreed++ else { candidate = next; agreed = 1 }
        if (agreed >= AGREE) { levers = next; agreed = 0 }
    }

    /** What the platform knows (battery, thermal, saver); set once by each platform's entry point. The heap headroom is filled in here when it is missing. */
    var source: () -> DeviceConditions = { DeviceConditions() }

    /** Reads the device every [POLL_MILLIS] for as long as it is collected. Cheap: a few system calls. */
    suspend fun poll() {
        while (true) {
            val read = runCatching(source).getOrDefault(DeviceConditions())
            report(if (read.heapHeadroomBytes == null) read.copy(heapHeadroomBytes = freeHeapBytes()) else read)
            kotlinx.coroutines.delay(POLL_MILLIS)
        }
    }

    /** The motion ceiling in force: 1 when nothing is straining the device or the app is not adjusting itself. */
    val motionCeiling: Float get() = if (auto) levers.motionCeiling else 1f

    private const val AUTO_KEY = "aive.resources.auto.v1"
    private const val AGREE = 3
    private const val POLL_MILLIS = 10_000L
}

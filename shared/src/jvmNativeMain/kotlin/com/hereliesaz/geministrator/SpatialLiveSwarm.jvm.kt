package com.hereliesaz.geministrator

import uniffi.aive_ffi.LightBodyRecord
import uniffi.aive_ffi.LightBurstRecord
import uniffi.aive_ffi.LightLinkRecord
import uniffi.aive_ffi.LightPulseRecord
import uniffi.aive_ffi.LightSporeRecord
import uniffi.aive_ffi.LightUseRecord
import uniffi.aive_ffi.LightValueRecord
import uniffi.aive_ffi.NativeLiveSwarm
import uniffi.aive_ffi.PointRecord
import uniffi.aive_ffi.SwarmCreatureRecord
import uniffi.aive_ffi.SwarmParse
import uniffi.aive_ffi.SwarmRunRecord
import uniffi.aive_ffi.SwarmStepRecord
import uniffi.aive_ffi.SwarmTaskPhase
import uniffi.aive_ffi.SwarmTaskRecord

private fun SpatialPoint.record() = PointRecord(x, y, z)

private fun List<LightValueRecord>.byId(): Map<String, Float> = associateTo(LinkedHashMap()) { it.id to it.value }

private fun SwarmTaskFacts.record() = SwarmTaskRecord(
    when (phase) {
        SwarmPhase.Working -> SwarmTaskPhase.WORKING
        SwarmPhase.Completed -> SwarmTaskPhase.COMPLETED
        SwarmPhase.Idle -> SwarmTaskPhase.IDLE
    },
    progress,
    when (parse) {
        ContextParse.Unbanked -> SwarmParse.UNBANKED
        ContextParse.Parsing -> SwarmParse.PARSING
        ContextParse.Parsed -> SwarmParse.PARSED
        null -> null
    },
)

private class NativeLiveSwarmHandle : LiveSwarm {
    private var handle: NativeLiveSwarm? = null

    override fun step(nowEpochMillis: Long, seconds: Float, reduced: Boolean, world: SwarmWorld): SwarmSnapshot {
        NativeCore.require()
        val swarm = handle ?: NativeLiveSwarm.open().also { handle = it }
        val frame = world.frame
        val made = swarm.step(
            SwarmStepRecord(
                nowEpochMillis, seconds, reduced, world.editingCopy, world.motionScale, world.settingUp, world.queenId,
                world.run?.let { SwarmRunRecord(it.keeperPaused, it.live) },
                // The bodies go in the frame's order, which is the order the lights are added in (it decides ties).
                frame.bodies.map {
                    SwarmCreatureRecord(
                        LightBodyRecord(it.id, it.position.record(), it.radius, it.form == "Nucleus", SPATIAL_MARK_INSANE in it.marks, SPATIAL_MARK_SURFACE in it.marks),
                        world.tasks[it.id]?.record(),
                    )
                },
                frame.spores.map { LightSporeRecord(it.id, it.position.record(), it.radius) },
                world.connections.map { LightLinkRecord(it.from, it.to) },
                world.signals.uses.map { LightUseRecord(it.sporeId, it.atEpochMillis) },
                world.signals.pulses.map { LightPulseRecord(it.from.value, it.to.value, it.atEpochMillis) },
                world.signals.bursts.map { LightBurstRecord(it.task.value, it.atEpochMillis) },
            ),
        )
        return SwarmSnapshot(
            made.motionPhase, made.rates.byId(), made.phases.byId(), made.pulseRates.byId(), made.blue.byId(),
            made.lights.map { SpatialLight(SpatialPoint(it.at.x, it.at.y, it.at.z), it.radius, it.red, it.green, it.blue, it.strength) },
        )
    }

    override fun close() {
        handle?.close()
        handle = null
    }
}

internal actual fun openLiveSwarm(): LiveSwarm = NativeLiveSwarmHandle()

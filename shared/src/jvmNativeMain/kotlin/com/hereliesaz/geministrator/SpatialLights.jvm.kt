package com.hereliesaz.geministrator

import uniffi.aive_ffi.LightBodyRecord
import uniffi.aive_ffi.LightBurstRecord
import uniffi.aive_ffi.LightLinkRecord
import uniffi.aive_ffi.LightPulseRecord
import uniffi.aive_ffi.LightSporeRecord
import uniffi.aive_ffi.LightUseRecord
import uniffi.aive_ffi.LightValueRecord
import uniffi.aive_ffi.PointRecord
import uniffi.aive_ffi.buildSpatialLights

private fun SpatialPoint.record() = PointRecord(x, y, z)

private fun Map<String, Float>.records() = map { (id, value) -> LightValueRecord(id, value) }

internal actual fun spatialLights(
    nowEpochMillis: Long, scene: SpatialHiveScene, frame: SpatialRenderFrame,
    uses: List<SporeUse>, pulses: List<TransferPulse>, rates: Map<String, Float>, phases: Map<String, Float>,
    bursts: List<CompletionBurst>, pulseRates: Map<String, Float>,
): List<SpatialLight> {
    NativeCore.require()
    // The maps are sent in their iteration order, which is the order the lights are added in (it decides ties).
    return buildSpatialLights(
        nowEpochMillis,
        frame.bodies.map {
            LightBodyRecord(it.id, it.position.record(), it.radius, it.form == "Nucleus", SPATIAL_MARK_INSANE in it.marks, SPATIAL_MARK_SURFACE in it.marks)
        },
        frame.spores.map { LightSporeRecord(it.id, it.position.record(), it.radius) },
        scene.connections.map { LightLinkRecord(it.from, it.to) },
        uses.map { LightUseRecord(it.sporeId, it.atEpochMillis) },
        pulses.map { LightPulseRecord(it.from.value, it.to.value, it.atEpochMillis) },
        rates.records(), phases.records(), pulseRates.records(),
        bursts.map { LightBurstRecord(it.task.value, it.atEpochMillis) },
    ).map { SpatialLight(SpatialPoint(it.at.x, it.at.y, it.at.z), it.radius, it.red, it.green, it.blue, it.strength) }
}

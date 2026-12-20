package com.hereliesaz.geministrator

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun spatialLights(
    nowEpochMillis: Long, scene: SpatialHiveScene, frame: SpatialRenderFrame,
    uses: List<SporeUse>, pulses: List<TransferPulse>, rates: Map<String, Float>, phases: Map<String, Float>,
    bursts: List<CompletionBurst>, pulseRates: Map<String, Float>,
): List<SpatialLight> = spatialLightsInKotlin(nowEpochMillis, scene, frame, uses, pulses, rates, phases, bursts, pulseRates)

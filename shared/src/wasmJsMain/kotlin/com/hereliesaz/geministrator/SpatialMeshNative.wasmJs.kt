package com.hereliesaz.geministrator

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md): the caller builds the strands.
internal actual fun buildMyceliumNative(
    cords: List<SpatialRenderCord>,
    keepEvery: Int,
    cinematic: Boolean,
    sink: (SpatialMycelium) -> Unit,
): Boolean = false

internal actual fun buildAntagonistNative(body: SpatialRenderBody, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean = false

internal actual fun buildTardigradeNative(body: SpatialRenderBody, collecting: Boolean, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean = false

internal actual fun buildQueenNative(body: SpatialRenderBody, keepEvery: Int, opaque: (FloatArray, Int) -> Unit, glass: (FloatArray, Int) -> Unit): Boolean = false

internal actual fun buildAgentNative(body: SpatialRenderBody, cinematic: Boolean, keepEvery: Int, opaque: (FloatArray, Int) -> Unit, glass: (FloatArray, Int) -> Unit): Boolean = false

internal actual fun buildMarkerNative(body: SpatialRenderBody, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean = false

internal actual fun buildSporeBeadNative(body: SpatialRenderBody, color: SpatialPoint, opaque: (FloatArray, Int) -> Unit, glass: (FloatArray, Int) -> Unit): Boolean = false

internal actual fun substrateLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, sink: (List<SubstrateCell>) -> Unit): Boolean = false

internal actual fun substrateDeepLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, quality: SpatialQuality, sink: (List<SubstrateCell>) -> Unit): Boolean = false

internal actual fun substrateBokehNative(quality: SpatialQuality, launchSeed: Int, sink: (List<SubstrateBokeh>) -> Unit): Boolean = false

internal actual fun buildTissueCordsNative(cords: List<SpatialRenderCord>, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean = false

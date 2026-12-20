package com.hereliesaz.geministrator

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun spatialFrameParts(
    scene: SpatialHiveScene, branches: List<SpatialTissueBranch>, previewStrand: Pair<String, String>?, focus: SpatialPoint?,
): SpatialFrameParts = spatialFramePartsInKotlin(scene, branches, previewStrand, focus)

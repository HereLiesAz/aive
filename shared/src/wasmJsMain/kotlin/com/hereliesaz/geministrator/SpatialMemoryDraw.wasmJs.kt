package com.hereliesaz.geministrator

// The browser cannot load a native library; the Rust crate has no wasm32 binding yet (docs/NATIVE-LIBRARIES.md).
internal actual fun drawnMemory(
    spores: List<SpatialSpore>,
    associations: List<SpatialAssociation>,
    focus: SpatialPoint?,
    maxSpores: Int,
    maxAssociations: Int,
): DrawnMemory = drawnMemoryInKotlin(spores, associations, focus, maxSpores, maxAssociations)

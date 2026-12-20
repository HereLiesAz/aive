package com.hereliesaz.geministrator

import uniffi.aive_ffi.AssociationRecord
import uniffi.aive_ffi.PointRecord
import uniffi.aive_ffi.SporeRecord
import uniffi.aive_ffi.drawnMemoryIndices

internal actual fun drawnMemory(
    spores: List<SpatialSpore>,
    associations: List<SpatialAssociation>,
    focus: SpatialPoint?,
    maxSpores: Int,
    maxAssociations: Int,
): DrawnMemory {
    // Nothing to choose from: the answer is empty by definition, so the boundary is not crossed.
    if (spores.isEmpty()) return DrawnMemory(emptyList(), emptyList())
    NativeCore.require()
    val chosen = drawnMemoryIndices(
        spores.map { SporeRecord(it.id, it.weight, it.position.x, it.position.y, it.position.z) },
        associations.map { AssociationRecord(it.id, it.from, it.to, it.weight) },
        focus?.let { PointRecord(it.x, it.y, it.z) },
        maxSpores.coerceAtLeast(0).toUInt(),
        maxAssociations.coerceAtLeast(0).toUInt(),
    )
    return DrawnMemory(chosen.spores.map { spores[it.toInt()] }, chosen.associations.map { associations[it.toInt()] })
}

package com.hereliesaz.geministrator

/** What the world draws of the memory network: the spores and the links whose two ends are both drawn. */
internal data class DrawnMemory(val spores: List<SpatialSpore>, val associations: List<SpatialAssociation>)

/**
 * What the world draws of the memory network: which of a memory's spores and links are drawn when there are more than the budget
 * ([maxSpores], [maxAssociations]).
 *
 * Without a [focus] (nothing selected) the strongest are drawn. With one (the selected creature, or the note a keeper is looking at) three
 * fifths of the budget goes to what lies nearest it, so the part of the network being looked at is whole and the rest thins, and the
 * strongest across the whole network still fill the remainder so its overall shape holds. Links are kept only when both ends are drawn,
 * strongest first. Deterministic: ties break on id.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::memory_draw::drawn_memory` through `rust/crates/aive-ffi`):
 * the whole memory goes across in one batch and indices come back; if the native library cannot be loaded it throws
 * [NativeCoreUnavailable] and does not fall back.
 */
internal expect fun drawnMemory(
    spores: List<SpatialSpore>,
    associations: List<SpatialAssociation>,
    focus: SpatialPoint?,
    maxSpores: Int = SPATIAL_MAX_SPORES,
    maxAssociations: Int = SPATIAL_MAX_ASSOCIATIONS,
): DrawnMemory

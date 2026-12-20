package com.hereliesaz.geministrator

/** What the world draws of the memory network: the spores and the links whose two ends are both drawn. */
internal data class DrawnMemory(val spores: List<SpatialSpore>, val associations: List<SpatialAssociation>)

/** The share of the spore budget given to what lies nearest the focus; the rest goes to the strongest anywhere, which keeps the network's shape. */
internal const val SPATIAL_NEAR_FOCUS_SHARE = 3f / 5f

/**
 * What the world draws of the memory network ([drawnMemoryInKotlin] says how it chooses).
 *
 * On Android and the desktop this is one call into Rust (`aive_core::memory_draw::drawn_memory` through `rust/crates/aive-ffi`):
 * the whole memory goes across in one batch and indices come back; if the native library cannot be loaded it throws
 * [NativeCoreUnavailable] and does not fall back. The browser has no native library (docs/NATIVE-LIBRARIES.md), so there it is
 * [drawnMemoryInKotlin]. `NativeCoreParityTest` keeps them equal.
 */
internal expect fun drawnMemory(
    spores: List<SpatialSpore>,
    associations: List<SpatialAssociation>,
    focus: SpatialPoint?,
    maxSpores: Int = SPATIAL_MAX_SPORES,
    maxAssociations: Int = SPATIAL_MAX_ASSOCIATIONS,
): DrawnMemory

/**
 * The Kotlin rule, kept for the web build and as the oracle the Rust port is tested against. Which of a memory's spores and links are drawn when there are more than the budget ([maxSpores], [maxAssociations]).
 *
 * Without a [focus] (nothing selected) the strongest are drawn, as before. With one (the selected creature, or the note a
 * keeper is looking at) most of the budget goes to what lies nearest it, so the part of the network being looked at is whole and
 * the rest thins, and the strongest across the whole network still fill the remainder so its overall shape holds. Links are kept
 * only when both ends are drawn, strongest first. Deterministic: ties break on id.
 */
internal fun drawnMemoryInKotlin(
    spores: List<SpatialSpore>,
    associations: List<SpatialAssociation>,
    focus: SpatialPoint?,
    maxSpores: Int = SPATIAL_MAX_SPORES,
    maxAssociations: Int = SPATIAL_MAX_ASSOCIATIONS,
): DrawnMemory {
    val strongestFirst = compareByDescending<SpatialSpore> { it.weight }.thenBy { it.id }
    val chosen = LinkedHashMap<String, SpatialSpore>()
    if (focus != null && spores.size > maxSpores) {
        val nearShare = (maxSpores * SPATIAL_NEAR_FOCUS_SHARE).toInt()
        spores.sortedWith(compareBy<SpatialSpore> { squaredDistance(it.position, focus) }.thenBy { it.id })
            .take(nearShare).forEach { chosen[it.id] = it }
    }
    for (spore in spores.sortedWith(strongestFirst)) {
        if (chosen.size >= maxSpores) break
        chosen.putIfAbsent(spore.id, spore)
    }
    val drawn = chosen.values.sortedWith(strongestFirst).take(maxSpores)
    val ids = drawn.mapTo(HashSet()) { it.id }
    val links = associations.filter { it.from in ids && it.to in ids }
        .sortedWith(compareByDescending<SpatialAssociation> { it.weight }.thenBy { it.id }).take(maxAssociations)
    return DrawnMemory(drawn, links)
}

private fun squaredDistance(a: SpatialPoint, b: SpatialPoint): Float {
    val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
    return dx * dx + dy * dy + dz * dz
}

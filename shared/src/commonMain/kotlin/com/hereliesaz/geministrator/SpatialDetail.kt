package com.hereliesaz.geministrator

/** How much of one body the world builds: everything, most of it, or a third of the decoration (tube points and hairs). */
internal enum class SpatialDetail { Full, Reduced, Sparse }

/** The most creatures a Lean (phone) world builds in full detail at once: the ones being looked at or at work. A few, so the heap holds the rebuild. */
internal const val SPATIAL_LEAN_FULL_DETAIL = 3

/** Past this many creatures a Balanced or Cinematic world builds the least relevant ones Reduced, so a very large hive stays a bounded mesh. */
internal const val SPATIAL_FULL_CROWD = 40

/** A creature this near the focus (world units) is the one being looked at. */
internal const val SPATIAL_AT_FOCUS = 1.2f

private val LIVE_STATES = setOf("Running", "Planning", "Verifying", "Retrying", "AwaitingApproval")

/** What a world of [quality] builds each body with unless it is given more: Full on a computer, Reduced on a phone, Sparse on a phone's crowd. */
internal fun spatialBaselineDetail(quality: SpatialQuality, crowded: Boolean): SpatialDetail = when {
    quality != SpatialQuality.Lean -> SpatialDetail.Full
    crowded -> SpatialDetail.Sparse
    else -> SpatialDetail.Reduced
}

/**
 * The detail each body of the world is built with, by what matters now, instead of one level for every body.
 *
 * The bodies that matter are the one nearest the [focus] (the creature the keeper selected, or a note), then those at work. On a
 * Lean world the first [SPATIAL_LEAN_FULL_DETAIL] of them are built Full, the rest at the baseline, so where you look is whole at about
 * the cost the uniform cut had. On a Balanced or Cinematic world everything is Full until the hive passes [SPATIAL_FULL_CROWD]
 * creatures; then the ones that matter least are built Reduced. Only bodies that differ from [baseline] are in the result.
 * With nothing selected and nothing at work, a Lean world is built exactly as before.
 */
internal fun spatialDetails(
    bodies: List<SpatialRenderBody>,
    quality: SpatialQuality,
    crowded: Boolean,
    focus: SpatialPoint?,
): Map<String, SpatialDetail> {
    val baseline = spatialBaselineDetail(quality, crowded)
    val creatures = bodies.filter { it.form == "Creature" || it.form == "ProgrammaticNeuron" || it.form == "Nucleus" }
    fun atFocus(b: SpatialRenderBody) = focus != null && squaredDistance(b.position, focus) <= SPATIAL_AT_FOCUS * SPATIAL_AT_FOCUS
    fun live(b: SpatialRenderBody) = b.state in LIVE_STATES
    // The most relevant first: at the focus, then at work, then nearest the focus (or first in the hive's order when there is none).
    val ranked = creatures.sortedWith(
        compareBy<SpatialRenderBody> { if (atFocus(it)) 0 else if (live(it)) 1 else 2 }
            .thenBy { if (focus == null) 0f else squaredDistance(it.position, focus) }
            .thenBy { it.id },
    )
    return if (quality == SpatialQuality.Lean) {
        ranked.filter { atFocus(it) || live(it) }.take(SPATIAL_LEAN_FULL_DETAIL).associate { it.id to SpatialDetail.Full }
    } else {
        ranked.drop(SPATIAL_FULL_CROWD).associate { it.id to SpatialDetail.Reduced }
    }.filterValues { it != baseline }
}

private fun squaredDistance(a: SpatialPoint, b: SpatialPoint): Float {
    val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
    return dx * dx + dy * dy + dz * dz
}

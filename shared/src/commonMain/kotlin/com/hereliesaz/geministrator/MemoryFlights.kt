package com.hereliesaz.geministrator

/** The form of a memory clerk's body in the render frame. */
internal const val TARDIGRADE_FORM = "Tardigrade"

/** How long a clerk takes to walk the length of a strand of the network, once: slowly. */
internal const val PATROL_MILLIS = 45_000L

/** How long a clerk takes to go to a finished creature for its spores and come back with them. */
internal const val COLLECT_MILLIS = 8_000L

/** The most clerks there are, and how many spores each tends: one for about every ten, from one to four. */
internal const val MAX_CLERKS = 4
internal const val SPORES_PER_CLERK = 10

private fun lerp(a: SpatialPoint, b: SpatialPoint, t: Float) = a + (b - a) * t

/** What a memory clerk is doing: the state flag the workflow's memory layer sets and the app reads to pick the animation. */
internal enum class ClerkState { Collecting, Patrolling }

/**
 * A memory clerk. Its [state] is read from the workflow (a finished creature's spores to collect, or nothing to collect), and the app
 * plays the animation for that state: each is a function of the clock alone. The body is built once, at the origin, and the renderer places
 * it every frame with [positionAt]. Nothing about its walking rebuilds or re-sends the world.
 */
internal sealed interface SpatialMover {
    val id: String
    val seed: Int
    val state: ClerkState
    /** The form it is built as, and how big. */
    val form: String get() = TARDIGRADE_FORM
    val radius: Float get() = .2f
    fun positionAt(nowEpochMillis: Long): SpatialPoint
}

/** Walking up and down the mycelium network when it has nothing to collect: slowly, along one strand and back, over and over. */
internal data class PatrollingClerk(override val id: String, override val seed: Int, val strand: List<SpatialPoint>, val phaseMillis: Long) : SpatialMover {
    override val state get() = ClerkState.Patrolling
    override fun positionAt(nowEpochMillis: Long): SpatialPoint {
        val cycle = ((nowEpochMillis + phaseMillis).mod(2 * PATROL_MILLIS)).toFloat() / PATROL_MILLIS
        return pointAlong(strand, if (cycle < 1f) cycle else 2f - cycle) + SpatialPoint(0f, .14f, 0f)
    }
}

/** Collecting a finished creature's spores: from the network to the creature and back. */
internal data class CollectingClerk(override val id: String, override val seed: Int, val startMillis: Long, val creature: SpatialPoint, val network: SpatialPoint) : SpatialMover {
    override val state get() = ClerkState.Collecting
    override fun positionAt(nowEpochMillis: Long): SpatialPoint {
        val t = ((nowEpochMillis - startMillis).coerceAtLeast(0L).toFloat() / COLLECT_MILLIS).coerceAtMost(1f)
        return lerp(network, creature, if (t < .5f) t * 2f else 2f - t * 2f)
    }
}

/**
 * The clerks at [nowEpochMillis], as a pure function of the recorded bursts and the network: one collecting for each burst still being
 * collected (the creature has to be in the scene and its spores in the network), and the rest walking the strands (about one clerk for
 * every ten spores, one to four; none where there is no network). It depicts what the layer did; it records nothing.
 * [creatures] are where the creatures are by task id, [placed] where each spore rests in the network by web node id, [strands] the hyphae.
 */
internal fun moverPlan(
    nowEpochMillis: Long, bursts: List<CompletionBurst>, creatures: Map<String, SpatialPoint>, placed: Map<String, SpatialPoint>,
    strands: List<SpatialAssociation>,
): List<SpatialMover> {
    val clerks = mutableListOf<SpatialMover>()
    for (burst in bursts.sortedBy { it.task.value }) {
        val points = burst.spores.filter { it in placed }.map { placed.getValue(it) }
        val creature = creatures[burst.task.value]
        if (points.isEmpty() || creature == null || nowEpochMillis - burst.atEpochMillis !in 0 until COLLECT_MILLIS) continue
        val network = SpatialPoint(points.map { it.x }.average().toFloat(), points.map { it.y }.average().toFloat(), points.map { it.z }.average().toFloat())
        clerks += CollectingClerk("clerk:" + burst.task.value, spatialSeed("clerk:" + burst.task.value), burst.atEpochMillis, creature, network)
    }
    val walkable = strands.filter { it.points.size >= 2 }.sortedBy { it.id }
    if (walkable.isNotEmpty() && placed.isNotEmpty()) {
        for (i in 0 until ((placed.size / SPORES_PER_CLERK).coerceIn(1, MAX_CLERKS) - clerks.size).coerceAtLeast(0)) {
            // A different strand and a different phase each, so they are never in step.
            clerks += PatrollingClerk("clerk:patrol:$i", spatialSeed("clerk:patrol:$i"), walkable[(i * 7 + 3) % walkable.size].points, i * PATROL_MILLIS * 2L / MAX_CLERKS)
        }
    }
    return clerks
}

/** The ring about the creature the keeper selected: three crossed rings, built once and set on the creature, so it shows on every surface. */
internal data class SelectionMarker(override val id: String, override val seed: Int, val at: SpatialPoint, override val radius: Float) : SpatialMover {
    override val state get() = ClerkState.Patrolling
    override val form get() = SELECTION_MARKER_FORM
    override fun positionAt(nowEpochMillis: Long): SpatialPoint = at
}

internal const val SELECTION_MARKER_FORM = "Marker"

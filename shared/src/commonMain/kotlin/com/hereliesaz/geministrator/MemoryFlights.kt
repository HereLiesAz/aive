package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** How long a finished creature's spores float beside it, waiting for a clerk. */
internal const val SPORE_RELEASE_MILLIS = 2_500L

/** How long a tardigrade clerk takes to carry them from the creature to the network at the pole. */
internal const val SPORE_CARRY_MILLIS = 6_000L

/** How long the clerk stays at the network afterwards, tending the hyphae, before it is gone from the picture. */
internal const val CLERK_TEND_MILLIS = 3_000L

/** The world changes shape this often while a clerk is at work, and never otherwise (the mesh is rebuilt per change). */
internal const val FLIGHT_STEP_MILLIS = 500L

/** The form of a memory clerk's body in the render frame. */
internal const val TARDIGRADE_FORM = "Tardigrade"

/** A tardigrade clerk in the frame: [position] now, and a stable [seed] from the task whose spores it is collecting. */
internal data class ClerkFlight(val id: String, val position: SpatialPoint, val seed: Int)

/**
 * Where the memory spores and clerks are at one moment: [spores] are the positions of spores that are not at rest (by web node id),
 * and every spore not named is at its place in the network. Empty means everything is at rest, and the frame is exactly the static one.
 */
internal data class MemoryFlights(val spores: Map<String, SpatialPoint> = emptyMap(), val clerks: List<ClerkFlight> = emptyList()) {
    val isAtRest: Boolean get() = spores.isEmpty() && clerks.isEmpty()
}

/** [nowEpochMillis] rounded down to a flight step, so a scene is rebuilt per step and not per animation frame. */
internal fun flightClock(nowEpochMillis: Long): Long = nowEpochMillis - Math.floorMod(nowEpochMillis, FLIGHT_STEP_MILLIS)

/** True while any of [bursts] has a clerk at work at [nowEpochMillis] (so the world is worth rebuilding on the clock). */
internal fun flightsActive(nowEpochMillis: Long, bursts: List<CompletionBurst>): Boolean = bursts.any {
    it.spores.isNotEmpty() && nowEpochMillis - it.atEpochMillis in 0 until SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS + CLERK_TEND_MILLIS
}

private fun lerp(a: SpatialPoint, b: SpatialPoint, t: Float) = a + (b - a) * t

/** A curved road over the world, so a clerk travels along the hive's tissue and not through the middle of it. */
private fun road(from: SpatialPoint, to: SpatialPoint, t: Float): SpatialPoint {
    val control = lerp(from, to, .5f) + SpatialPoint(0f, 1.6f, 0f)
    val u = 1f - t
    return from * (u * u) + control * (2f * u * t) + to * (t * t)
}

/**
 * The spores a finished creature releases and the clerk that collects them, as a pure function of the recorded burst and the time:
 * the spores float beside the creature (the clerk comes to it), the clerk carries them to the network at the pole, they settle at
 * their places in the web, and the clerk tends the hyphae a while. Before the burst, and once all that is over, nothing is in flight,
 * so a run opened later shows the network at rest. It depicts the transport of memory the layer really made; it records nothing.
 * [creatures] are where the creatures are by task id, [placed] where each spore rests in the network by web node id.
 */
internal fun memoryFlights(
    nowEpochMillis: Long, bursts: List<CompletionBurst>, creatures: Map<String, SpatialPoint>, placed: Map<String, SpatialPoint>,
): MemoryFlights {
    val spores = mutableMapOf<String, SpatialPoint>()
    val clerks = mutableListOf<ClerkFlight>()
    for (burst in bursts) {
        val ids = burst.spores.filter { it in placed }.sorted()
        val home = creatures[burst.task.value]
        if (ids.isEmpty() || home == null) continue
        val dt = nowEpochMillis - burst.atEpochMillis
        if (dt < 0 || dt >= SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS + CLERK_TEND_MILLIS) continue
        val network = ids.map { placed.getValue(it) }.let { pts -> SpatialPoint(pts.sumOf { it.x.toDouble() }.toFloat() / pts.size,
            pts.sumOf { it.y.toDouble() }.toFloat() / pts.size, pts.sumOf { it.z.toDouble() }.toFloat() / pts.size) }
        val seed = spatialSeed("clerk:" + burst.task.value)
        val clerk = when {
            dt < SPORE_RELEASE_MILLIS -> road(network, home + SpatialPoint(.9f, .5f, 0f), dt.toFloat() / SPORE_RELEASE_MILLIS)
            dt < SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS -> road(home + SpatialPoint(.9f, .5f, 0f), network,
                (dt - SPORE_RELEASE_MILLIS).toFloat() / SPORE_CARRY_MILLIS)
            else -> {
                // Tending: a slow circle at the network.
                val turn = (dt - SPORE_RELEASE_MILLIS - SPORE_CARRY_MILLIS).toFloat() / CLERK_TEND_MILLIS * 2f * PI.toFloat()
                network + SpatialPoint(cos(turn) * .6f, .35f, sin(turn) * .6f)
            }
        }
        clerks += ClerkFlight("clerk:" + burst.task.value, clerk, seed)
        ids.forEachIndexed { i, id ->
            val rest = placed.getValue(id)
            when {
                dt < SPORE_RELEASE_MILLIS -> {
                    // Floating beside the creature, slowly turning.
                    val angle = i * 2f * PI.toFloat() / ids.size + dt * .002f
                    spores[id] = home + SpatialPoint(cos(angle) * .95f, .55f + .12f * sin(angle * 2f), sin(angle) * .95f)
                }
                dt < SPORE_RELEASE_MILLIS + SPORE_CARRY_MILLIS -> {
                    val f = (dt - SPORE_RELEASE_MILLIS).toFloat() / SPORE_CARRY_MILLIS
                    // Trailing the clerk along the same road, then easing into place over the last of the way.
                    val trailing = road(home + SpatialPoint(.9f, .5f, 0f), network, (f - .05f * (i + 1)).coerceAtLeast(0f))
                    spores[id] = if (f > .85f) lerp(trailing, rest, (f - .85f) / .15f) else trailing
                }
                else -> Unit // at rest in the network
            }
        }
    }
    return MemoryFlights(spores, clerks)
}

/** How long a clerk takes to walk the length of a strand of the network, once, when it is not collecting: slowly. */
internal const val PATROL_MILLIS = 45_000L

/** How often the picture of the patrolling clerks is moved on; their pace is slow enough that it reads as continuous. */
internal const val PATROL_STEP_MILLIS = 1_000L

/** [nowEpochMillis] rounded down to a patrol step. */
internal fun patrolClock(nowEpochMillis: Long): Long = nowEpochMillis - Math.floorMod(nowEpochMillis, PATROL_STEP_MILLIS)

/** The most clerks there are, and how many spores each tends: one for about every ten, from one to four. */
internal const val MAX_CLERKS = 4
internal const val SPORES_PER_CLERK = 10

/**
 * The clerks that are not collecting, going slowly up and down the strands of the network: its upkeep. There are as many clerks as the
 * network needs (about one for every ten spores, one to four), less the ones that are busy collecting, and each walks one strand to its
 * end and back, a different strand and phase each, so they are never in step. A pure function of the time and the network: no network, no
 * clerk. It depicts upkeep; it records nothing.
 */
internal fun patrollingClerks(nowEpochMillis: Long, strands: List<SpatialAssociation>, sporeCount: Int, busy: Int): List<ClerkFlight> {
    val walkable = strands.filter { it.points.size >= 2 }.sortedBy { it.id }
    if (walkable.isEmpty() || sporeCount <= 0) return emptyList()
    val wanted = (sporeCount / SPORES_PER_CLERK).coerceIn(1, MAX_CLERKS)
    return (0 until (wanted - busy).coerceAtLeast(0)).map { i ->
        val strand = walkable[(i * 7 + 3) % walkable.size]
        // Out along the strand and back: a triangle wave over two traverses, each clerk a different way through it.
        val cycle = ((nowEpochMillis + i * PATROL_MILLIS * 2L / MAX_CLERKS) % (2 * PATROL_MILLIS)).toFloat() / PATROL_MILLIS
        val along = if (cycle < 1f) cycle else 2f - cycle
        ClerkFlight("clerk:patrol:$i", pointAlong(strand.points, along) + SpatialPoint(0f, .14f, 0f), spatialSeed("clerk:patrol:$i"))
    }
}

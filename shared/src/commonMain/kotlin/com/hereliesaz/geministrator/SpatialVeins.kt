package com.hereliesaz.geministrator

import kotlin.math.atan2
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/*
 * The capillaries (docs/Creature-Art-Spec.md, "Veins"): one sparse, wandering vein tree for each Source, entering from outside the world and
 * passing by each creature the Source feeds. The trees are grown by the native core (`aive_core::mesh::veins`) from where the layout put
 * the creatures, which never move for them, and from the Source's own seed, so a tree keeps its shape. Here: what they are grown from, the
 * pulses that travel them, and where a Source's name goes.
 */

/** Which part of its tree a vessel is (`aive_core::mesh::veins::Part`). */
internal enum class SpatialVesselPart { Trunk, Limb, Twig, Deep }

/** One vessel of a tree: its path from root to tip and its radius at each point. */
@Serializable
internal data class SpatialVessel(
    val points: List<SpatialPoint>,
    val radii: List<Float>,
    val part: SpatialVesselPart,
    /** The Source whose tree it is in; null for the faint vessels behind everything. */
    val providerId: String? = null,
    /** The vessel a limb grows from, by index into the whole list, and the point of it the limb starts at. */
    val parent: Int? = null,
    val parentAt: Int = 0,
    /** Its Source has finished: drawn dim. */
    val finished: Boolean = false,
)

/** A creature, or the queen, as the trees see it: where it is, and the room it is given. */
internal data class SpatialVeinBody(val position: SpatialPoint, val radius: Float)

/** One Source to grow a tree for: [fed] are indices into the plan's bodies; [slot] decides which way its trunk comes in. */
internal data class SpatialVeinSource(val providerId: String, val seed: Int, val slot: Int, val fed: List<Int>)

/** Everything the trees' shapes come from: equal for as long as the trees are. */
internal data class SpatialVeinPlan(val bodies: List<SpatialVeinBody>, val sources: List<SpatialVeinSource>, val seed: Int)

/**
 * The room the trees give the queen and a creature. One size for every creature, whatever its body is now, so that an egg hatching does not
 * reshape the trees.
 */
private const val VEIN_QUEEN_RADIUS = .42f
private const val VEIN_CREATURE_RADIUS = .35f

/** Which way a Source's trunk comes in: its place in the catalog, so it does not change when another Source arrives. */
internal fun veinSlot(providerId: String): Int {
    val catalog = ProviderCatalog.builtInEntries
    val at = catalog.indexOfFirst { it.id == providerId }
    return if (at >= 0) at else catalog.size + spatialSeed(providerId).mod(97)
}

/** What this scene's trees are grown from; null when no Source feeds a creature that is in the world. The Antagonist is no part of it. */
internal fun SpatialHiveScene.veinPlan(): SpatialVeinPlan? {
    if (veins.isEmpty()) return null
    val bodies = listOf(nucleus) + creatures.filter { it.form != SpatialForm.Antagonist }
    val indexOf = bodies.withIndex().associate { (index, body) -> body.id to index }
    val sources = veins.mapNotNull { vein ->
        val fed = vein.fed.mapNotNull(indexOf::get)
        if (fed.isEmpty()) null
        else SpatialVeinSource(vein.providerId, spatialSeed("vein ${vein.providerId}"), veinSlot(vein.providerId), fed)
    }
    if (sources.isEmpty()) return null
    return SpatialVeinPlan(
        bodies.map { SpatialVeinBody(it.position, if (it.form == SpatialForm.Nucleus) VEIN_QUEEN_RADIUS else VEIN_CREATURE_RADIUS) },
        sources, spatialSeed(workflowId),
    )
}

/** The trees of [plan], from the native core; throws [NativeCoreUnavailable] where the library cannot be loaded. */
internal expect fun growVeinsNative(plan: SpatialVeinPlan): List<SpatialVessel>

/** Keeps the last trees grown, so that a frame rebuilt for some other reason does not grow them again. */
internal class SpatialVeinGrower(private val grow: (SpatialVeinPlan) -> List<SpatialVessel> = ::growVeinsNative) {
    private var plan: SpatialVeinPlan? = null
    private var grown: List<SpatialVessel> = emptyList()

    fun vessels(of: SpatialVeinPlan): List<SpatialVessel> {
        if (of != plan) {
            grown = grow(of)
            plan = of
        }
        return grown
    }
}

/** These vessels, with those of the Sources that have finished dimmed. The shapes are untouched. */
internal fun List<SpatialVessel>.dimmedFor(veins: List<TissueCapillary>): List<SpatialVessel> {
    val finished = veins.filter { it.flow == VeinFlow.Finished }.mapTo(hashSetOf()) { it.providerId }
    if (finished.isEmpty()) return this
    return map { if (it.providerId in finished) it.copy(finished = true) else it }
}

/**
 * The way from outside the world to the creature at [to] in [providerId]'s tree: along the trunk and the limbs to where a limb passes
 * nearest. Empty when the Source has no tree.
 */
internal fun veinRoute(vessels: List<SpatialVessel>, providerId: String, to: SpatialPoint): List<SpatialPoint> {
    var best: SpatialVessel? = null
    var bestAt = 0
    var shortest = Float.MAX_VALUE
    for (vessel in vessels) {
        if (vessel.providerId != providerId || vessel.part == SpatialVesselPart.Twig) continue
        vessel.points.forEachIndexed { index, point ->
            val distance = (point - to).length()
            if (distance < shortest) {
                shortest = distance
                best = vessel
                bestAt = index
            }
        }
    }
    var vessel = best ?: return emptyList()
    var route = vessel.points.subList(0, bestAt + 1).toList()
    // A limb grows from an earlier vessel, so the walk back to the trunk ends.
    var steps = 0
    while (steps++ < vessels.size) {
        val parent = vessel.parent?.let(vessels::getOrNull) ?: break
        route = parent.points.subList(0, vessel.parentAt.coerceIn(0, parent.points.lastIndex)) + route
        vessel = parent
    }
    return route
}

/** The last [length] of a line, by length: the part of a route near enough for a pulse on it to be seen. */
internal fun routeTail(route: List<SpatialPoint>, length: Float): List<SpatialPoint> {
    var remaining = length
    var from = route.lastIndex
    while (from > 0 && remaining > 0f) {
        remaining -= (route[from] - route[from - 1]).length()
        from--
    }
    return if (from <= 0) route else route.subList(from, route.size)
}

private const val VEIN_PULSE_REACH = 11f
private const val VEIN_PULSE_PERIOD_MILLIS = 9_000L
private const val VEIN_PULSES_A_ROUTE = 3

/** The most pulses lit at once, out of the [MAX_SPATIAL_LIGHTS] the whole world has. */
internal const val MAX_VEIN_PULSES = 18

/** The routes pulses travel: to each creature a Source is feeding with work that is running now. None when no work runs. */
internal fun veinPulseRoutes(
    vessels: List<SpatialVessel>, veins: List<TissueCapillary>, positions: Map<String, SpatialPoint>,
): List<List<SpatialPoint>> = veins.filter { it.flow == VeinFlow.Feeding }.flatMap { vein ->
    vein.working.mapNotNull { id ->
        positions[id]?.let { routeTail(veinRoute(vessels, vein.providerId, it), VEIN_PULSE_REACH) }?.takeIf { it.size > 1 }
    }
}

/** Short bright pulses travelling [routes] toward their creatures at [nowMillis]. With [reduced] motion nothing travels, so there are none. */
internal fun veinPulseLights(nowMillis: Long, routes: List<List<SpatialPoint>>, reduced: Boolean): List<SpatialLight> {
    if (reduced || routes.isEmpty()) return emptyList()
    val shown = routes.take(MAX_VEIN_PULSES)
    val each = (MAX_VEIN_PULSES / shown.size).coerceIn(1, VEIN_PULSES_A_ROUTE)
    val beat = (nowMillis % VEIN_PULSE_PERIOD_MILLIS).toFloat() / VEIN_PULSE_PERIOD_MILLIS
    return buildList {
        shown.forEachIndexed { r, route ->
            repeat(each) { pulse ->
                val along = (beat + (pulse + r * .37f) / each) % 1f
                add(SpatialLight(pointAlong(route, along), .3f, 1f, .52f, .43f, .95f))
            }
        }
    }
}

/** Where a Source's name goes: [at] on its vein, [x], [y] as fractions of the world's box, turned by [degrees]. */
internal data class SpatialVeinNamePlace(val at: SpatialPoint, val x: Float, val y: Float, val degrees: Float)

/** How far inside the world's box a name's middle must be for its words to be on the screen and clear of the bars. */
private val VEIN_NAME_ACROSS = .14f..0.86f
private val VEIN_NAME_DOWN = .14f..0.82f

/**
 * Where the name of the vein along [route] (from outside the world inward) sits: where the vein enters the view, turned to run along it and
 * never upside down. [screenOf] places a point as fractions of a box [aspect] wide for its height. Null when none of the route is in view.
 */
internal fun veinNamePlace(
    route: List<SpatialPoint>, aspect: Float, screenOf: (SpatialPoint) -> Pair<Float, Float>?,
): SpatialVeinNamePlace? {
    for (index in 0 until route.lastIndex step 2) {
        val (x, y) = screenOf(route[index]) ?: continue
        if (x !in VEIN_NAME_ACROSS || y !in VEIN_NAME_DOWN) continue
        // The course is taken over a short stretch, so that the vein's small crooks do not tip the name about.
        val (x2, y2) = screenOf(route[minOf(index + 8, route.lastIndex)]) ?: continue
        val across = (x2 - x) * aspect
        val down = y2 - y
        val degrees = if (sqrt(across * across + down * down) < .000_01f) 0f
            else atan2(down, across) * (180f / kotlin.math.PI.toFloat())
        return SpatialVeinNamePlace(route[index], x, y, capillaryLabelAngle(degrees))
    }
    return null
}

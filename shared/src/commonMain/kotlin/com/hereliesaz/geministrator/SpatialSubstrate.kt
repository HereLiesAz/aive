package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The peripheral biosphere: purely decorative cells, with luminous organs and swept tendrils, scattered through the volume around the
 * colony. They are no agent, no memory and no link; they give the water depth and something out of focus to see through. Layout, anatomy
 * and fringe are deterministic from a seed, ported from the colony prototype's `substrateLayout.ts`.
 */
internal fun substrateNoise(seed: Int): Float {
    val x = sin(seed.toDouble() * 999.0) * 43758.5453
    return (x - floor(x)).toFloat()
}

/** A cell of the biosphere. [hue] (an index into [DEEP_HUES]) is set only for the deep field; -1 leaves it to the cell's id. */
internal data class SubstrateCell(val id: Int, val position: SpatialPoint, val size: Float, val hue: Int = -1)

private const val GOLDEN_ANGLE = 2.399963f

/**
 * The near cells' layout, built by the native core (`aive_core::mesh::substrate` through `rust/crates/aive-ffi`) and handed to [sink] once.
 * If the native library cannot be loaded it throws [NativeCoreUnavailable].
 */
internal expect fun substrateLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, sink: (List<SubstrateCell>) -> Unit)

/** Cells spread through the volume, not on a shell, skipping any that would touch something real in [exclusions]. */
internal fun substrateLayout(exclusions: List<SpatialPoint>, launchSeed: Int = 0): List<SubstrateCell> {
    var made: List<SubstrateCell>? = null
    substrateLayoutNative(exclusions, launchSeed) { made = it }
    return checkNotNull(made)
}

/** The near cells a world of this [quality] is built with: [SpatialQuality.Lean] takes every other one. */
internal fun nearCells(exclusions: List<SpatialPoint>, launchSeed: Int, quality: SpatialQuality): List<SubstrateCell> =
    substrateLayout(exclusions, launchSeed).let { near -> if (quality == SpatialQuality.Lean) near.filterIndexed { i, _ -> i % 2 == 0 } else near }

internal data class SubstrateOrgan(val direction: SpatialPoint, val radius: Float, val ember: Boolean)
internal data class SubstrateAnatomy(val family: Int, val axes: SpatialPoint, val phase: Float, val organs: List<SubstrateOrgan>)

/** Four body families, each with a different number of embedded organs, mostly ember-coloured. */
internal fun substrateAnatomy(id: Int): SubstrateAnatomy {
    val family = id % 4
    val axes = listOf(SpatialPoint(1.12f, .76f, .91f), SpatialPoint(.81f, 1.26f, .91f), SpatialPoint(.93f, .96f, 1.13f), SpatialPoint(1.23f, .88f, .73f))[family]
    val phase = substrateNoise(id * 89 + 1201) * 2f * PI.toFloat()
    val count = listOf(2, 4, 1, 5)[family]
    val organs = List(count) { j ->
        val y = 1f - 2f * (j + .5f) / count
        val a = phase + j * GOLDEN_ANGLE
        val radial = sqrt(1f - y * y)
        SubstrateOrgan(SpatialPoint(radial * cos(a), y, radial * sin(a)),
            (if (j == 0) .30f else .13f) + substrateNoise(id * 83 + j * 7 + 1204) * .14f, j == 0 || (id + j) % 4 != 0)
    }
    return SubstrateAnatomy(family, axes, phase, organs)
}

/** The radial surface shared by the body, its organs and its fringe, so they stay attached to one another. */
internal fun substrateSurface(id: Int, d: SpatialPoint, anatomy: SubstrateAnatomy = substrateAnatomy(id)): SpatialPoint {
    val r = 1f + .15f * sin(d.x * 5f + d.z * 4f + anatomy.phase) * cos(d.y * 5f - anatomy.phase) +
        .09f * cos(d.y * 9f + d.z * 6f + anatomy.family) * sin(d.x * 7f + anatomy.phase)
    return SpatialPoint(d.x * r * anatomy.axes.x, d.y * r * anatomy.axes.y, d.z * r * anatomy.axes.z)
}

internal enum class SubstratePigment { Coral, Violet, Teal }
internal data class SubstrateTendril(val points: List<SpatialPoint>, val radius: Float, val tipRadius: Float, val pigment: SubstratePigment)

/**
 * Swept trunks leaving a cell, long, bent and tapered. The balanced tier keeps four; the placement test pads a control-point box
 * around [exclusions]; it keeps fringe off real things and is not collision detection.
 */
internal fun substrateFringe(cell: SubstrateCell, exclusions: List<SpatialPoint>, trunks: Int = 4): List<SubstrateTendril> {
    val (id, position, size) = cell
    val flow = SpatialPoint(cos(id * .73f), .3f * sin(id * .41f), sin(id * .73f)).unit()
    val pigment = { key: Int -> when (key % 3) { 0 -> SubstratePigment.Coral; 1 -> SubstratePigment.Violet; else -> SubstratePigment.Teal } }
    val bands = listOf(0, 7, 3, 4, 1, 6, 2, 5)
    val result = mutableListOf<SubstrateTendril>()
    for (j in 0 until trunks) {
        val key = id * 137 + j * 11 + 901
        val y = 1f - 2f * (bands[j] + .5f) / bands.size
        val angle = j * GOLDEN_ANGLE + id * .9f
        val radial = sqrt(1f - y * y)
        val d = SpatialPoint(radial * cos(angle), y, radial * sin(angle))
        val side = d.cross(if (abs(d.y) > .9f) SpatialPoint(1f, 0f, 0f) else SpatialPoint(0f, 1f, 0f)).unit()
        val root = position + substrateSurface(id, d) * (size * .72f)
        val length = size * (.85f + 2.9f * substrateNoise(key).pow(1.35f))
        val radius = size * (.029f + .068f * substrateNoise(key + 1))
        val bend = (substrateNoise(key + 2) - .5f) * length * .65f
        val points = listOf(
            root,
            root + d * (length * .35f) + side * (bend * .35f),
            root + d * (length * .67f) + flow * (length * .27f) + side * bend,
            root + d * (length * .84f) + flow * (length * .63f) + side * (bend * .42f),
        )
        val padding = .72f + radius + .15f * points.zipWithNext { a, b -> (b - a).length() }.max()
        val clear = exclusions.all { p ->
            listOf({ q: SpatialPoint -> q.x }, { q: SpatialPoint -> q.y }, { q: SpatialPoint -> q.z }).any { axis ->
                val values = points.map(axis)
                axis(p) < values.min() - padding || axis(p) > values.max() + padding
            }
        }
        if (clear) result += SubstrateTendril(points, radius, radius * .085f, pigment(id + j))
    }
    return result
}

/** A smooth curve through [points] (Catmull-Rom), [perSegment] samples between each pair. */
internal fun catmullRom(points: List<SpatialPoint>, perSegment: Int = 5): List<SpatialPoint> {
    if (points.size < 3) return points
    val out = mutableListOf<SpatialPoint>()
    for (i in 0 until points.size - 1) {
        val p0 = points[max(i - 1, 0)]; val p1 = points[i]; val p2 = points[i + 1]; val p3 = points[min(i + 2, points.lastIndex)]
        for (s in 0 until perSegment) {
            val t = s.toFloat() / perSegment; val t2 = t * t; val t3 = t2 * t
            out += (p1 * 2f + (p2 - p0) * t + (p0 * 2f - p1 * 5f + p2 * 4f - p3) * t2 + (p1 * 3f - p0 - p2 * 3f + p3) * t3) * .5f
        }
    }
    out += points.last()
    return out
}

/** A speck of suspended debris: where it hangs and whether it glows ember or aqua. */
internal data class SubstrateMote(val position: SpatialPoint, val ember: Boolean)

/** How big a mote of each band is. */
internal val SUBSTRATE_MOTE_RADII = floatArrayOf(.03f, .07f, .14f)

/** Three size bands of suspended motes (prototype `substrateMotes`): many small, few large; the world's own sway drifts them. */
internal fun substrateMotes(band: Int, quality: SpatialQuality = SpatialQuality.Balanced): List<SubstrateMote> {
    val count = (when (quality) { SpatialQuality.Cinematic -> intArrayOf(430, 110, 40); SpatialQuality.Lean -> intArrayOf(64, 18, 8); else -> intArrayOf(190, 50, 18) })[band]
    return List(count) { i ->
        val key = 3100 + band * 10000 + i * 19
        SubstrateMote(
            SpatialPoint((substrateNoise(key) - .5f) * 24f, (substrateNoise(key + 1) - .5f) * 18f, (substrateNoise(key + 2) - .5f) * 22f),
            substrateNoise(key + 6) < (if (band == 2) .7f else if (band == 1) .55f else .45f),
        )
    }
}

/**
 * The hues the far water is made of, after the keeper's references, and as saturated as theirs: deep teal, electric blue, violet, magenta,
 * hot coral, amber, cyan, green teal, indigo and rose. [deepHue] darkens most of them and lets a few burn.
 */
internal val DEEP_HUES = listOf(
    SpatialPoint(.10f, .42f, .46f), SpatialPoint(.14f, .34f, .86f), SpatialPoint(.46f, .24f, .76f),
    SpatialPoint(.86f, .20f, .60f), SpatialPoint(.96f, .40f, .20f), SpatialPoint(.94f, .70f, .20f),
    SpatialPoint(.16f, .78f, .86f), SpatialPoint(.14f, .62f, .40f), SpatialPoint(.30f, .20f, .66f),
    SpatialPoint(.94f, .38f, .62f),
)

/** One cell's own brightness, from .42 (a dark body in the deep) to about 1.5 (a body that burns): mostly dim, a few brilliant. */
internal fun deepBrightness(id: Int): Float = .42f + 1.1f * substrateNoise(id * 71 + 9).pow(2.4f)

/** A colour with its brightness scaled and no channel past full: a bright one saturates toward its own hue and then toward white. */
internal fun glowing(color: SpatialPoint, scale: Float): SpatialPoint {
    val raw = color * scale
    val over = max(0f, max(raw.x, max(raw.y, raw.z)) - 1f)
    // What passes full is spread to the other channels, so a burning orange turns gold and then pale, not a flat clamp.
    return SpatialPoint(min(1f, raw.x + over * .35f), min(1f, raw.y + over * .35f), min(1f, raw.z + over * .35f))
}

/** The colour of one far cell: the hue it was given (else one by its id), at the cell's own brightness. */
internal fun deepHue(cell: SubstrateCell): SpatialPoint =
    glowing(DEEP_HUES[if (cell.hue >= 0) cell.hue % DEEP_HUES.size else (substrateNoise(cell.id * 53 + 17) * DEEP_HUES.size).toInt().coerceIn(0, DEEP_HUES.lastIndex)], deepBrightness(cell.id))

/**
 * The deep field: many cells, far out, of every size and hue, mixed overall, in pockets where most are the same few things, and around a few
 * big hollows where there is almost nothing. They are drawn with little detail (the optics blur
 * them a great deal), and give the water the layers of soft shapes the keeper's references have behind their subject. Deterministic from the
 * seed; ids start past the near cells', and a pocket's body family is chosen through the id (the family is the id modulo four).
 */
internal fun substrateDeepLayout(exclusions: List<SpatialPoint>, launchSeed: Int = 0, quality: SpatialQuality = SpatialQuality.Balanced): List<SubstrateCell> {
    var made: List<SubstrateCell>? = null
    substrateDeepLayoutNative(exclusions, launchSeed, quality) { made = it }
    return checkNotNull(made)
}

/**
 * The deep layout built by the native core (`aive_core::mesh::substrate::deep_layout`), handed to [sink] once. Throws
 * [NativeCoreUnavailable] if the library cannot be loaded.
 */
internal expect fun substrateDeepLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, quality: SpatialQuality, sink: (List<SubstrateCell>) -> Unit)

/** A soft round light out of focus: where it hangs, how big, which hue, and how brightly it burns (1 is the hue as it is). */
internal data class SubstrateBokeh(val position: SpatialPoint, val radius: Float, val hue: Int, val glow: Float = 1f)

/**
 * Large defocused discs of orange, rose, violet, teal, blue and gold, spread wider than the motes: the bokeh that fills the references'
 * backgrounds. They gather in the same pockets as the cells (taking a pocket's own colours) and keep out of the same hollows.
 */
internal fun substrateBokeh(quality: SpatialQuality = SpatialQuality.Balanced, launchSeed: Int = 0): List<SubstrateBokeh> {
    var made: List<SubstrateBokeh>? = null
    substrateBokehNative(quality, launchSeed) { made = it }
    return checkNotNull(made)
}

/**
 * The bokeh built by the native core (`aive_core::mesh::substrate::bokeh`), handed to [sink] once. Throws [NativeCoreUnavailable] if the
 * library cannot be loaded.
 */
internal expect fun substrateBokehNative(quality: SpatialQuality, launchSeed: Int, sink: (List<SubstrateBokeh>) -> Unit)

/** The lights, saturated: orange, magenta, violet, cyan, electric blue, gold, hot red, lime teal, pink and a deep blue. One for each of [DEEP_HUES]. */
internal val BOKEH_COLORS = listOf(
    SpatialPoint(1f, .50f, .22f), SpatialPoint(.95f, .20f, .62f), SpatialPoint(.56f, .30f, .96f),
    SpatialPoint(.14f, .86f, .94f), SpatialPoint(.16f, .40f, 1f), SpatialPoint(1f, .76f, .20f),
    SpatialPoint(1f, .22f, .16f), SpatialPoint(.30f, .92f, .62f), SpatialPoint(1f, .46f, .74f),
    SpatialPoint(.20f, .26f, .90f),
)

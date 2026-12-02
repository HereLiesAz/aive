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

internal data class SubstrateCell(val id: Int, val position: SpatialPoint, val size: Float)

private val SUBSTRATE_ZONES = listOf(Triple(19, 2.0f, 4.8f), Triple(25, 4.8f, 7.1f), Triple(24, 7.1f, 10.5f))
private const val GOLDEN_ANGLE = 2.399963f

/** Cells spread through the volume, not on a shell, skipping any that would touch something real in [exclusions]. */
internal fun substrateLayout(exclusions: List<SpatialPoint>, launchSeed: Int = 0): List<SubstrateCell> {
    val cells = mutableListOf<SubstrateCell>()
    val salt = launchSeed and 0xFFFF
    var id = 0
    for ((count, min, max) in SUBSTRATE_ZONES) {
        for (i in 0 until count) {
            val key = id++
            val y = 1f - 2f * (i + .5f) / count
            val theta = key * GOLDEN_ANGLE + .38f * substrateNoise(key + 91) +
                if (salt != 0) 2f * PI.toFloat() * substrateNoise(salt) + .8f * (substrateNoise(salt * 31 + key + 7) - .5f) else 0f
            val r = min + (max - min) * (if (salt != 0) substrateNoise(salt * 17 + key + 411) else substrateNoise(key + 411))
            val radial = sqrt(1f - y * y)
            val position = SpatialPoint(radial * cos(theta) * r, y * r, radial * sin(theta) * r)
            val size = .12f + substrateNoise(key + 712).pow(1.7f) * .40f
            if (exclusions.any { (it - position).length() < 1.05f + size }) continue
            cells += SubstrateCell(key, position, size)
        }
    }
    return cells
}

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

/** Three size bands of suspended motes (prototype `substrateMotes`): many small, few large; the world's own sway drifts them. */
internal fun substrateMotes(band: Int, quality: SpatialQuality = SpatialQuality.Balanced): List<SubstrateMote> {
    val count = (if (quality == SpatialQuality.Cinematic) intArrayOf(430, 110, 40) else intArrayOf(190, 50, 18))[band]
    return List(count) { i ->
        val key = 3100 + band * 10000 + i * 19
        SubstrateMote(
            SpatialPoint((substrateNoise(key) - .5f) * 24f, (substrateNoise(key + 1) - .5f) * 18f, (substrateNoise(key + 2) - .5f) * 22f),
            substrateNoise(key + 6) < (if (band == 2) .7f else if (band == 1) .55f else .45f),
        )
    }
}

/** The hues the far water is made of, after the keeper's references: teal, violet, rose, coral, deep blue and a green teal. */
internal val DEEP_HUES = listOf(
    SpatialPoint(.133f, .369f, .447f), SpatialPoint(.36f, .27f, .55f), SpatialPoint(.66f, .31f, .47f),
    SpatialPoint(.81f, .44f, .36f), SpatialPoint(.20f, .38f, .62f), SpatialPoint(.15f, .52f, .45f),
)

/** The colour of one far cell, by its id. */
internal fun deepHue(id: Int): SpatialPoint = DEEP_HUES[(substrateNoise(id * 53 + 17) * DEEP_HUES.size).toInt().coerceIn(0, DEEP_HUES.lastIndex)]

/**
 * The deep field: many more cells, far out, of every size and hue, at every depth beyond the near biosphere. They are drawn with little
 * detail (the optics blur them a great deal, so detail would be wasted) and give the water the layers of soft shapes the keeper's
 * references have behind their subject. Deterministic from the seed; ids start past the near cells' so their anatomy differs.
 */
internal fun substrateDeepLayout(exclusions: List<SpatialPoint>, launchSeed: Int = 0, quality: SpatialQuality = SpatialQuality.Balanced): List<SubstrateCell> {
    val count = if (quality == SpatialQuality.Cinematic) 180 else 120
    val salt = launchSeed and 0xFFFF
    val cells = mutableListOf<SubstrateCell>()
    for (i in 0 until count) {
        val key = 1000 + i
        val n = { k: Int -> substrateNoise(key * 7 + k + salt * 13) }
        val y = 2f * n(1) - 1f
        val theta = 2f * PI.toFloat() * n(2)
        val r = 11f + 24f * n(3).pow(.8f)
        val radial = sqrt(1f - y * y)
        val position = SpatialPoint(radial * cos(theta) * r, y * r, radial * sin(theta) * r)
        // Bigger with distance, so what is far still reads as a body and not a speck; a few very large ones, the way the references have.
        val size = (.5f + 2.2f * n(4).pow(1.8f)) * (.7f + r / 28f)
        if (exclusions.any { (it - position).length() < 1.05f + size }) continue
        cells += SubstrateCell(key, position, size)
    }
    return cells
}

/** A soft round light out of focus: where it hangs, how big, and which hue. */
internal data class SubstrateBokeh(val position: SpatialPoint, val radius: Float, val hue: Int)

/** Large defocused discs of orange, rose, violet, teal and blue, spread wider than the motes: the bokeh that fills the references' backgrounds. */
internal fun substrateBokeh(quality: SpatialQuality = SpatialQuality.Balanced): List<SubstrateBokeh> {
    val count = if (quality == SpatialQuality.Cinematic) 110 else 70
    return List(count) { i ->
        val key = 7100 + i * 23
        SubstrateBokeh(
            SpatialPoint((substrateNoise(key) - .5f) * 56f, (substrateNoise(key + 1) - .5f) * 34f, (substrateNoise(key + 2) - .5f) * 56f),
            .3f + .9f * substrateNoise(key + 3).pow(1.6f),
            (substrateNoise(key + 4) * BOKEH_COLORS.size).toInt().coerceIn(0, BOKEH_COLORS.lastIndex),
        )
    }
}

internal val BOKEH_COLORS = listOf(
    SpatialPoint(.93f, .58f, .43f), SpatialPoint(.90f, .36f, .62f), SpatialPoint(.50f, .34f, .78f),
    SpatialPoint(.32f, .72f, .78f), SpatialPoint(.30f, .46f, .86f), SpatialPoint(.93f, .70f, .36f),
)

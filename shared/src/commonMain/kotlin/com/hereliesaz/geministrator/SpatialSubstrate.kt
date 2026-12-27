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

private val SUBSTRATE_ZONES = listOf(Triple(19, 2.0f, 4.8f), Triple(25, 4.8f, 7.1f), Triple(24, 7.1f, 10.5f))
private const val GOLDEN_ANGLE = 2.399963f

/**
 * The layout of [substrateLayoutInKotlin], built by the native core (`aive_core::mesh::substrate` through `rust/crates/aive-ffi`) and handed to
 * [sink] once. Returns true. If the native library cannot be loaded it throws [NativeCoreUnavailable]; there is no Kotlin fallback on Android
 * or the desktop.
 */
internal expect fun substrateLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, sink: (List<SubstrateCell>) -> Unit): Boolean

/** Cells spread through the volume, not on a shell, skipping any that would touch something real in [exclusions]. Built natively where there is a core. */
internal fun substrateLayout(exclusions: List<SpatialPoint>, launchSeed: Int = 0): List<SubstrateCell> {
    var made: List<SubstrateCell>? = null
    if (substrateLayoutNative(exclusions, launchSeed) { made = it }) return checkNotNull(made)
    return substrateLayoutInKotlin(exclusions, launchSeed)
}

/** The near cells a world of this [quality] is built with: [SpatialQuality.Lean] takes every other one. */
internal fun nearCells(exclusions: List<SpatialPoint>, launchSeed: Int, quality: SpatialQuality): List<SubstrateCell> =
    substrateLayout(exclusions, launchSeed).let { near -> if (quality == SpatialQuality.Lean) near.filterIndexed { i, _ -> i % 2 == 0 } else near }

/** The layout in Kotlin: the oracle the native layout is held to (`jvm_substrate_parity.rs`, `NativeCoreParityTest`). */
internal fun substrateLayoutInKotlin(exclusions: List<SpatialPoint>, launchSeed: Int = 0): List<SubstrateCell> {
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

/** A place where most of what hangs is the same few things: a handful of hues and body families, of one size. */
internal data class DeepPocket(val center: SpatialPoint, val radius: Float, val hues: List<Int>, val families: List<Int>, val sizeScale: Float)

/** A great hollow where there is very little of anything. */
internal data class DeepVoid(val center: SpatialPoint, val radius: Float)

/** How the deep water is arranged: mixed overall, with pockets of the same few things and a few big voids. Deterministic from the seed. */
internal data class DeepField(val pockets: List<DeepPocket>, val voids: List<DeepVoid>) {
    fun inVoid(p: SpatialPoint): Boolean = voids.any { (it.center - p).length() < it.radius }
}

internal fun deepField(launchSeed: Int = 0): DeepField {
    val salt = launchSeed and 0xFFFF
    fun n(k: Int) = substrateNoise(k * 37 + salt * 11 + 5)
    fun spot(k: Int, minR: Float, maxR: Float): SpatialPoint {
        val y = 2f * n(k) - 1f
        val theta = 2f * PI.toFloat() * n(k + 1)
        val r = minR + (maxR - minR) * n(k + 2)
        val radial = sqrt(1f - y * y)
        return SpatialPoint(radial * cos(theta) * r, y * r, radial * sin(theta) * r)
    }
    val pockets = List(9) { i ->
        val k = 100 + i * 10
        val first = (n(k + 3) * DEEP_HUES.size).toInt().coerceIn(0, DEEP_HUES.lastIndex)
        val second = (first + 1 + (n(k + 4) * (DEEP_HUES.size - 1)).toInt().coerceIn(0, DEEP_HUES.size - 2)) % DEEP_HUES.size
        val family = (n(k + 5) * 4).toInt().coerceIn(0, 3)
        DeepPocket(
            spot(k, 13f, 32f), 4.5f + 5.5f * n(k + 6), listOf(first, second),
            if (n(k + 7) < .4f) listOf(family, (family + 2) % 4) else listOf(family), .6f + 1.0f * n(k + 8),
        )
    }
    val voids = List(3) { i ->
        val k = 400 + i * 10
        val radius = 9f + 6f * n(k + 3)
        // Far enough out that the hollow never swallows the colony or the camera.
        DeepVoid(spot(k, radius + 9f, 36f), radius)
    }
    return DeepField(pockets, voids)
}

/**
 * The deep field: many cells, far out, of every size and hue, with the arrangement of [deepField]: mixed overall, in pockets where most
 * are the same few things, and around a few big hollows where there is almost nothing. They are drawn with little detail (the optics blur
 * them a great deal), and give the water the layers of soft shapes the keeper's references have behind their subject. Deterministic from the
 * seed; ids start past the near cells', and a pocket's body family is chosen through the id (the family is the id modulo four).
 */
internal fun substrateDeepLayout(exclusions: List<SpatialPoint>, launchSeed: Int = 0, quality: SpatialQuality = SpatialQuality.Balanced): List<SubstrateCell> {
    var made: List<SubstrateCell>? = null
    if (substrateDeepLayoutNative(exclusions, launchSeed, quality) { made = it }) return checkNotNull(made)
    return substrateDeepLayoutInKotlin(exclusions, launchSeed, quality)
}

/**
 * The deep layout built by the native core (`aive_core::mesh::substrate::deep_layout`), handed to [sink] once. Returns true; throws
 * [NativeCoreUnavailable] if the library cannot be loaded.
 */
internal expect fun substrateDeepLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, quality: SpatialQuality, sink: (List<SubstrateCell>) -> Unit): Boolean

/** The deep layout in Kotlin: the oracle the native one is held to (`jvm_substrate_deep_parity.rs`, `NativeCoreParityTest`). */
internal fun substrateDeepLayoutInKotlin(exclusions: List<SpatialPoint>, launchSeed: Int = 0, quality: SpatialQuality = SpatialQuality.Balanced): List<SubstrateCell> {
    val want = when (quality) { SpatialQuality.Cinematic -> 180; SpatialQuality.Lean -> 48; else -> 120 }
    val salt = launchSeed and 0xFFFF
    val field = deepField(launchSeed)
    val cells = mutableListOf<SubstrateCell>()
    var attempt = 0
    while (cells.size < want && attempt < want * 6) {
        val i = attempt++
        val n = { k: Int -> substrateNoise((1000 + i) * 7 + k + salt * 13) }
        val clustered = n(1) < .62f
        val pocket = if (clustered) field.pockets[(n(2) * field.pockets.size).toInt().coerceIn(0, field.pockets.lastIndex)] else null
        val position = if (pocket != null) {
            // Three uniforms summed lean toward the middle of the pocket, so it is dense there and thins at the edge.
            val dx = (n(3) + n(4) + n(5) - 1.5f) / 1.5f; val dy = (n(6) + n(7) + n(8) - 1.5f) / 1.5f; val dz = (n(9) + n(10) + n(11) - 1.5f) / 1.5f
            pocket.center + SpatialPoint(dx, dy, dz) * pocket.radius
        } else {
            val y = 2f * n(12) - 1f
            val theta = 2f * PI.toFloat() * n(13)
            val r = 11f + 24f * n(14).pow(.8f)
            val radial = sqrt(1f - y * y)
            SpatialPoint(radial * cos(theta) * r, y * r, radial * sin(theta) * r)
        }
        val distance = position.length()
        if (distance < 10.5f || distance > 38f) continue
        if (field.inVoid(position) && n(15) < .93f) continue
        val dialect = pocket != null && n(16) < .8f
        val hue = if (dialect) pocket!!.hues[(n(17) * pocket.hues.size).toInt().coerceIn(0, pocket.hues.lastIndex)] else (n(18) * DEEP_HUES.size).toInt().coerceIn(0, DEEP_HUES.lastIndex)
        val family = if (dialect) pocket!!.families[(n(19) * pocket.families.size).toInt().coerceIn(0, pocket.families.lastIndex)] else (n(20) * 4).toInt().coerceIn(0, 3)
        val key = 1000 + i * 4 + family
        // Bigger with distance, so what is far still reads as a body and not a speck; the ones in a pocket are alike in size.
        val spread = (.5f + 2.2f * n(21).pow(1.8f)) * (.7f + distance / 28f)
        val size = if (dialect) spread * (.3f + .7f * pocket!!.sizeScale) else spread
        if (exclusions.any { (it - position).length() < 1.05f + size }) continue
        cells += SubstrateCell(key, position, size, hue)
    }
    return cells
}

/** A soft round light out of focus: where it hangs, how big, which hue, and how brightly it burns (1 is the hue as it is). */
internal data class SubstrateBokeh(val position: SpatialPoint, val radius: Float, val hue: Int, val glow: Float = 1f)

/**
 * Large defocused discs of orange, rose, violet, teal, blue and gold, spread wider than the motes: the bokeh that fills the references'
 * backgrounds. They gather in the same pockets as the cells (taking a pocket's own colours) and keep out of the same hollows.
 */
internal fun substrateBokeh(quality: SpatialQuality = SpatialQuality.Balanced, launchSeed: Int = 0): List<SubstrateBokeh> {
    var made: List<SubstrateBokeh>? = null
    if (substrateBokehNative(quality, launchSeed) { made = it }) return checkNotNull(made)
    return substrateBokehInKotlin(quality, launchSeed)
}

/**
 * The bokeh built by the native core (`aive_core::mesh::substrate::bokeh`), handed to [sink] once. Returns true; throws
 * [NativeCoreUnavailable] if the library cannot be loaded.
 */
internal expect fun substrateBokehNative(quality: SpatialQuality, launchSeed: Int, sink: (List<SubstrateBokeh>) -> Unit): Boolean

/** The bokeh in Kotlin: the oracle the native one is held to (`jvm_substrate_deep_parity.rs`, `NativeCoreParityTest`). */
internal fun substrateBokehInKotlin(quality: SpatialQuality = SpatialQuality.Balanced, launchSeed: Int = 0): List<SubstrateBokeh> {
    val want = when (quality) { SpatialQuality.Cinematic -> 110; SpatialQuality.Lean -> 24; else -> 70 }
    val salt = launchSeed and 0xFFFF
    val field = deepField(launchSeed)
    val discs = mutableListOf<SubstrateBokeh>()
    var attempt = 0
    while (discs.size < want && attempt < want * 6) {
        val i = attempt++
        val key = 7100 + i * 23 + salt
        val n = { k: Int -> substrateNoise(key + k) }
        val pocket = if (n(5) < .55f) field.pockets[(n(6) * field.pockets.size).toInt().coerceIn(0, field.pockets.lastIndex)] else null
        val position = if (pocket != null) {
            pocket.center + SpatialPoint(n(7) + n(8) - 1f, n(9) + n(10) - 1f, n(11) + n(12) - 1f) * (pocket.radius * 1.3f)
        } else {
            SpatialPoint((n(0) - .5f) * 56f, (n(1) - .5f) * 34f, (n(2) - .5f) * 56f)
        }
        if (field.inVoid(position) && n(13) < .96f) continue
        val hue = if (pocket != null && n(14) < .8f) pocket.hues[(n(15) * pocket.hues.size).toInt().coerceIn(0, pocket.hues.lastIndex)] % BOKEH_COLORS.size
        else (n(4) * BOKEH_COLORS.size).toInt().coerceIn(0, BOKEH_COLORS.lastIndex)
        // Most are dim, as the far lights of the references are; a few burn well past the colour they are.
        discs += SubstrateBokeh(position, .3f + .9f * n(3).pow(1.6f), hue, .5f + 1.2f * n(16).pow(2.2f))
    }
    return discs
}

/** The lights, saturated: orange, magenta, violet, cyan, electric blue, gold, hot red, lime teal, pink and a deep blue. One for each of [DEEP_HUES]. */
internal val BOKEH_COLORS = listOf(
    SpatialPoint(1f, .50f, .22f), SpatialPoint(.95f, .20f, .62f), SpatialPoint(.56f, .30f, .96f),
    SpatialPoint(.14f, .86f, .94f), SpatialPoint(.16f, .40f, 1f), SpatialPoint(1f, .76f, .20f),
    SpatialPoint(1f, .22f, .16f), SpatialPoint(.30f, .92f, .62f), SpatialPoint(1f, .46f, .74f),
    SpatialPoint(.20f, .26f, .90f),
)

package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Portable vertex: XYZ, normal, RGB, optical anchor XYZ, blur multiplier, roughness, transmission, emission. */
internal const val SPATIAL_VERTEX_FLOATS = 16
/**
 * Half-height of the field at unit distance (tan of half the vertical FOV). .24 is about 27 degrees: a long macro lens (about 85mm
 * on full frame), not the earlier wide .52 (about 54). The framing distance (fitDistance) and the picking ray derive from it, so a narrower field stands
 * the camera farther back and flattens perspective rather than cropping the world.
 */
internal const val SPATIAL_FOCAL_SCALE = .24f

/** The portrait roster. Additional forms use reserved slots within their closest families. */
internal enum class SpatialNeuronModel {
    Pear, Saucer, Cluster, TwinEye, Eyestalk, ManyEye, Plumed, Sail, Fan;

    companion object {
        fun forSeed(seed: Int): SpatialNeuronModel {
            val slot = (seed.toUInt() % 32u).toInt()
            return when (slot) {
                21 -> Sail
                22 -> Fan
                else -> legacySlot(slot % 16)
            }
        }

        private fun legacySlot(slot: Int): SpatialNeuronModel = when (slot) {
            13 -> Eyestalk
            14 -> ManyEye
            15 -> Plumed
            else -> entries[slot % 4]
        }
    }
}

private fun SpatialNeuronModel.bulbTop(): Float = when (this) {
    SpatialNeuronModel.Pear -> .79f
    SpatialNeuronModel.Saucer -> .35f
    SpatialNeuronModel.Cluster -> 1.68f
    SpatialNeuronModel.TwinEye -> 2.05f
    SpatialNeuronModel.Eyestalk -> .60f
    SpatialNeuronModel.ManyEye -> 1.33f
    SpatialNeuronModel.Plumed -> 0f
    SpatialNeuronModel.Sail -> 1.39f
    SpatialNeuronModel.Fan -> 1.08f
}

private fun SpatialNeuronModel.bulbHeight(): Float = when (this) {
    SpatialNeuronModel.Pear -> 1.52f
    SpatialNeuronModel.Saucer -> .72f
    SpatialNeuronModel.Cluster -> 3.18f
    SpatialNeuronModel.TwinEye -> 3.27f
    SpatialNeuronModel.Eyestalk -> 1.58f
    SpatialNeuronModel.ManyEye -> 2.46f
    SpatialNeuronModel.Plumed -> 0f
    SpatialNeuronModel.Sail -> 2.80f
    SpatialNeuronModel.Fan -> 2.42f
}

/**
 * How much of its old reach a creature's tail keeps. The tail is not the creature's: it is the root of the connecting tissue, which spans
 * from here to the queen and the others. The body keeps only this stub (a neck that tapers where the tissue emerges), and the tissue itself
 * is the cord, drawn between the two creatures' anchors.
 */
internal const val SPATIAL_TAIL_STUB = .14f

private data class NeuronTail(val length: Float, val bendX: Float, val bendZ: Float, val model: SpatialNeuronModel) {
    fun offset(radius: Float, s: Float): SpatialPoint {
        val pi = PI.toFloat()
        val shape = when (model) {
            SpatialNeuronModel.ManyEye -> SpatialPoint(-.83f * sin(2f * pi * s) - .52f * s, -length * s, .41f * sin(pi * s))
            SpatialNeuronModel.Plumed -> SpatialPoint(-.74f * s, -3.10f * s, .36f * s)
            SpatialNeuronModel.Sail -> SpatialPoint(-1.90f * s + .40f * sin(pi * s), -length * s, -.62f * sin(pi * s))
            SpatialNeuronModel.Fan -> {
                val curl = ((s - .58f) / .42f).coerceIn(0f, 1f)
                val turn = curl * pi * 1.85f
                val hook = sin(curl * pi * .81f)
                SpatialPoint(1.04f * s - .77f * sin(s * pi * 1.4f) + .76f * hook * (cos(turn) - 1f),
                    -length * s + .70f * hook * sin(turn), .62f * sin(s * pi * 2.3f) * sin(pi * s))
            }
            else -> SpatialPoint(bendX * sin(s * pi * 1.7f) * s * 1.6f, -length * s, bendZ * sin(s * pi * 1.2f) * s * 1.2f)
        }
        return shape * radius
    }
}

private fun SpatialRenderBody.neuronTail(model: SpatialNeuronModel): NeuronTail {
    val rng = Random(genome?.tailSeed ?: seed)
    val tailModel = genome?.let { SpatialNeuronModel.forSeed(it.tailSeed) } ?: model
    val manyEyed = tailModel == SpatialNeuronModel.ManyEye
    val length = (if (manyEyed) 3.25f else 2.4f) + 2.2f * rng.nextFloat()
    return NeuronTail(length, (rng.nextFloat() - .5f) * 2.2f, (rng.nextFloat() - .5f) * 2f, tailModel)
}

/** Outgoing tissue emerges from the end of the creature's short tail stub, never from the end of a long limb. */
internal fun SpatialRenderBody.outgoingTissueOrigin(): SpatialPoint {
    if (form != "Creature" && form != "ProgrammaticNeuron") return position
    val r = radius * 1.5f
    val model = SpatialNeuronModel.forSeed(seed)
    return when (model) {
        SpatialNeuronModel.Plumed -> neuronTail(model).let { tail ->
            if (tail.model == SpatialNeuronModel.Plumed) position + SpatialPoint(-.34f, -2.16f, .18f) * r
            else position + tail.offset(r, SPATIAL_TAIL_STUB)
        }
        SpatialNeuronModel.Eyestalk, SpatialNeuronModel.ManyEye, SpatialNeuronModel.Sail, SpatialNeuronModel.Fan -> position +
            SpatialPoint(0f, (model.bulbTop() - model.bulbHeight()) * r, 0f) + neuronTail(model).offset(r, SPATIAL_TAIL_STUB)
        else -> position
    }
}

/**
 * Whether an agent of this seed carries a honeycomb patch of pores on its flank: about a quarter of them, rolled apart from the body kind
 * and the veils (which use the seed's remainders), so the patch turns up on every kind and beside veils or without them.
 */
internal fun spatialAgentHasPores(seed: Int): Boolean = substrateNoise(seed * 31 + 17) < .25f

/** Whether an agent of this seed carries tiny armoured hitchhikers on its stalk: a little under a third of them. A Lean world draws none. */
internal fun spatialAgentHasHitchhikers(seed: Int): Boolean = substrateNoise(seed * 37 + 29) < .3f

/** Shared rendering basis and ray tests use the same perspective as all GPU backends. */
internal data class SpatialViewBasis(val eye: SpatialPoint, val forward: SpatialPoint, val right: SpatialPoint, val up: SpatialPoint)

internal fun SpatialRenderCamera.basis(): SpatialViewBasis {
    val forward = (gaze - eye).unit().takeUnless { it == SpatialPoint.Origin } ?: SpatialPoint(0f, 0f, -1f)
    val reference = if (abs(forward.y) > .999f) SpatialPoint(0f, 0f, 1f) else SpatialPoint(0f, 1f, 0f)
    val right = forward.cross(reference).unit()
    return SpatialViewBasis(eye, forward, right, right.cross(forward))
}

private fun dot(a: SpatialPoint, b: SpatialPoint): Float = a.x*b.x + a.y*b.y + a.z*b.z

/** Nearest positive intersection with a selectable organism's bounding sphere. */
internal fun SpatialRenderFrame.pick(camera: SpatialRenderCamera, x: Float, y: Float, aspect: Float): SpatialRenderBody? {
    if (!x.isFinite() || !y.isFinite() || !aspect.isFinite() || aspect <= 0f) return null
    val view = camera.basis()
    val ray = (view.forward + view.right*(x*aspect*camera.tanHalf) + view.up*(y*camera.tanHalf)).unit()
    var nearest = Float.POSITIVE_INFINITY
    var hit: SpatialRenderBody? = null
    val candidates = if (camera.memory) spores else bodies + spores
    for (body in candidates) {
        val d = spatialMotionPoint(body.position, camera.motionPhase) - view.eye
        val t = dot(d,ray)
        val radius = if (body.form == "Creature" || body.form == "ProgrammaticNeuron") body.radius * maxOf(spatialMorphology(body.seed).shape.x, spatialMorphology(body.seed).shape.y, spatialMorphology(body.seed).shape.z) else if (body.form == "Antagonist") body.radius * SPATIAL_ANTAGONIST_REACH else body.radius
        val disc = radius*radius - dot(d,d) + t*t
        if (disc < 0f) continue
        val near = t - sqrt(disc)
        val far = t + sqrt(disc)
        val at = if (near > 0f) near else far
        if (at > 0f && at < nearest) { nearest = at; hit = body }
    }
    return hit
}

/** The Antagonist is a long coil about its position, not a ball: it is picked and fitted by this many times its radius. */
internal const val SPATIAL_ANTAGONIST_REACH = 3.5f

/**
 * How many creatures a Lean (phone) world draws in full. A creature costs about 4 to 15 MB of vertices in a Lean world, and the world is built
 * again whenever the hive changes, with the old one still held until the new one is up: past this many the creatures are built sparse
 * (no pores or riders, half the hair, a third of the points on each decorative tube) so a growing hive does not run a phone out of memory.
 */
internal const val SPATIAL_CROWD = 8

/** Builds actual depth-tested world geometry, independent of camera, viewport and runtime. */
internal fun SpatialRenderFrame.triangles(): FloatArray = staticTriangles() + moverTriangles().vertices

/** Everything but the movers: the world, which only changes when the scene does. */
internal fun SpatialRenderFrame.staticTriangles(): FloatArray = staticMesh().vertices

/**
 * One run of the world's vertices, whole vertices, in the order the renderer draws them: either built on the Kotlin heap ([HeapSegment]) or
 * leased from the native core ([LeasedSegment] in `jvmNativeMain`), which a renderer uploads straight from native memory without a copy in between.
 */
internal abstract class WorldSegment {
    /** How many floats it has (a whole number of vertices). */
    abstract val floats: Int

    /** Writes every float into [out] from [at]. */
    abstract fun copyTo(out: FloatArray, at: Int)

    /** Lets go of the native memory behind it, if any; it must not be read after. The heap's is the collector's. */
    open fun release() {}
}

/** Floats built in Kotlin: the first [floats] of [array]. */
internal class HeapSegment(val array: FloatArray, override val floats: Int) : WorldSegment() {
    override fun copyTo(out: FloatArray, at: Int) { array.copyInto(out, at, 0, floats) }
}

/**
 * The world's vertices as [segments] (the cell templates, then the opaque vertices, then the translucent [glassFloats] last: a surface draws those
 * after everything, added to what is behind). A renderer uploads the segments one after another, so the native part of the world is never copied
 * onto the Kotlin heap; [vertices] is the one array of them all (a copy, made once) for what needs it (tests, a single creature's body view).
 * Native segments are freed with their owner when nothing holds the mesh any more, or at [vertices]; a renderer must never be handed a released one.
 */
internal class SpatialWorldMesh(parts: List<WorldSegment>, val glassFloats: Int, val instances: SpatialInstances = SpatialInstances.None) {
    @Volatile var segments: List<WorldSegment> = parts
        private set

    /** How many floats the world has in all. */
    val floats: Int = parts.sumOf { it.floats }

    /** Every vertex in one array; makes it on the first call, and frees the native segments, after which the world is this array alone. */
    val vertices: FloatArray
        @Synchronized get() {
            val only = segments.singleOrNull()
            if (only is HeapSegment && only.array.size == only.floats) return only.array
            val out = FloatArray(floats)
            var at = 0
            for (segment in segments) { segment.copyTo(out, at); at += segment.floats }
            segments.forEach { it.release() }
            segments = listOf(HeapSegment(out, out.size))
            return out
        }

    companion object {
        /** A world that is [vertices] alone. */
        fun of(vertices: FloatArray, glassFloats: Int = 0, instances: SpatialInstances = SpatialInstances.None) =
            SpatialWorldMesh(listOf(HeapSegment(vertices, vertices.size)), glassFloats, instances)
    }
}

/**
 * The memory network's mycelium for [cords] (all of kind `Memory`), built in one batch by the native core (`aive_core::mesh::mycelium`
 * through `rust/crates/aive-ffi`) as instances, not vertices (see [SpatialMycelium]), and handed to [sink] once. Returns true. If the native
 * library cannot be loaded it throws [NativeCoreUnavailable]; there is no Kotlin fallback on Android or the desktop.
 * [keepEvery] is the builder's detail
 * (1, 2 or 3) and [cinematic] the quality's spacing.
 */
internal expect fun buildMyceliumNative(cords: List<SpatialRenderCord>, keepEvery: Int, cinematic: Boolean, sink: (SpatialMycelium) -> Unit): Boolean

/**
 * The tissue between the bodies, every cord of [cords] (none of kind `Memory`) in order, built in one batch by the native core
 * (`aive_core::mesh::cords` through `rust/crates/aive-ffi`, Kotlin's [SpatialMeshBuilder.cord] for these kinds) and handed to [sink] a chunk at
 * a time as opaque vertices. Returns true. If the native library cannot be loaded it throws [NativeCoreUnavailable]; there is no Kotlin
 * fallback on Android or the desktop. [keepEvery] is the builder's detail (1, 2 or 3).
 */
internal expect fun buildTissueCordsNative(cords: List<SpatialRenderCord>, keepEvery: Int, sink: FloatChunks): Boolean

/**
 * What the memory network's strands are, as instances of three small templates the renderer holds once ([SpatialInstances]): [tubes] and
 * [tufts] are [SPATIAL_SEGMENT_FLOATS] floats a segment of a tube (the strand's own, and the fine hairs along it), [beads] four floats a bead
 * (x, y, z, radius). Built as vertices these were about a hundred megabytes (110 to 169 at the world's budget); as instances, 5 to 9.
 */
internal class SpatialMycelium(val tubes: FloatArray, val tufts: FloatArray, val beads: FloatArray)

/** Floats in a tube segment: two rings, each a centre and radius, a right and an up, as six `vec4`s (the shader's `iSeg0` to `iSeg5`). */
internal const val SPATIAL_SEGMENT_FLOATS = 24

/** Sides of the tube a segment is a piece of: the template is a three-sided prism. */
internal const val SPATIAL_SEGMENT_SIDES = 3

/**
 * A decorative tube as segments, [SPATIAL_SEGMENT_FLOATS] floats for each pair of neighbouring rings pushed onto [out]: the same rings
 * `SpatialMeshBuilder.tube` would build (the points it keeps, the frame it carries along them), as a centre, a radius
 * (`width * profile(u)`), and the right and up its points run along. The shader puts each vertex of the prism template on its ring, at
 * `centre + (right * cos a + up * sin a) * radius`, which is the vertex the tube would have had. Mirrored by `aive_core::mesh::tube_segments`.
 */
internal fun spatialTubeSegments(points: List<SpatialPoint>, width: Float, keepEvery: Int, out: FloatList, profile: (Float) -> Float = { 1f }) {
    if (width <= 0f || !width.isFinite()) return
    val thin = keepEvery > 1
    val source = if (thin && points.size > 8) points.filterIndexed { i, _ -> i % keepEvery == 0 || i == points.lastIndex } else points
    val path = ArrayList<SpatialPoint>(source.size)
    for (p in source) if (p.finite() && (path.isEmpty() || (p - path.last()).length() > .00001f)) path += p
    if (path.size < 2) return
    val last = path.lastIndex
    var right = SpatialPoint.Origin
    // The previous ring's, kept to write a segment when the next is known.
    var before: FloatArray? = null
    for ((i, p) in path.withIndex()) {
        val incoming = if (i > 0) (p - path[i - 1]).unit() else SpatialPoint.Origin
        val outgoing = if (i < last) (path[i + 1] - p).unit() else SpatialPoint.Origin
        val tangent = (incoming + outgoing).unit().takeUnless { it == SpatialPoint.Origin } ?: outgoing
        val projected = (right - tangent * (right.x * tangent.x + right.y * tangent.y + right.z * tangent.z)).unit()
        right = if (projected != SpatialPoint.Origin) projected else tangent.cross(
            if (abs(tangent.y) > .9f) SpatialPoint(1f, 0f, 0f) else SpatialPoint(0f, 1f, 0f)).unit()
        val up = right.cross(tangent)
        val ring = floatArrayOf(p.x, p.y, p.z, width * profile(i.toFloat() / last) * 1f, right.x, right.y, right.z, 0f, up.x, up.y, up.z, 0f)
        before?.let { out.add(it); out.add(ring) }
        before = ring
    }
}

/**
 * The Antagonist [body] built by the native core (`aive_core::mesh::antagonist`, the only builder of it), opaque, written into [sink] (the
 * builder's own chunks, so the native memory is copied once and no further) like [buildMyceliumNative]. Throws [NativeCoreUnavailable] where
 * the library cannot be loaded. [keepEvery] is the builder's detail.
 */
internal expect fun buildAntagonistNative(body: SpatialRenderBody, keepEvery: Int, sink: FloatChunks)

/**
 * The memory clerk [body] built by the native core (`aive_core::mesh::tardigrade`), opaque, in the order [SpatialMeshBuilder.tardigrade] would
 * have built it, written into [sink]. [collecting] is whether it carries spores. Throws [NativeCoreUnavailable] where the library
 * cannot be loaded.
 */
internal expect fun buildTardigradeNative(body: SpatialRenderBody, collecting: Boolean, keepEvery: Int, sink: FloatChunks): Boolean

/** The selection marker [body] (three crossed rings) built by the native core. */
internal expect fun buildMarkerNative(body: SpatialRenderBody, keepEvery: Int, sink: FloatChunks): Boolean

/**
 * The agent [body] (every model, plumed or not) built by the native core (`aive_core::mesh::agent`, the only builder of it): the opaque
 * vertices to [opaque], the translucent ones (veils, the sail's and fan's glass, the hitchhikers' rims) to
 * [glass], each a chunk at a time. [cinematic] is whether the world is built at Cinematic quality (more hitchhikers) and [keepEvery] the body's
 * detail. Throws [NativeCoreUnavailable] where the library cannot be loaded.
 */
internal expect fun buildAgentNative(body: SpatialRenderBody, cinematic: Boolean, keepEvery: Int, opaque: FloatChunks, glass: FloatChunks)

/**
 * The spore bead [body] of [color] built by the native core (`aive_core::mesh::beads`), in the order [SpatialMeshBuilder.sporeBead] would have
 * built it: the bead to [opaque], its halo to [glass]. Throws [NativeCoreUnavailable] where the library cannot be loaded.
 */
internal expect fun buildSporeBeadNative(body: SpatialRenderBody, color: SpatialPoint, opaque: FloatChunks, glass: FloatChunks): Boolean

/**
 * The queen [body] built by the native core (`aive_core::mesh::queen`), in the order [SpatialMeshBuilder.queen] would have built it: the opaque
 * vertices to [opaque], the translucent ones to [glass], each a chunk at a time. Throws [NativeCoreUnavailable] where the library cannot be
 * loaded.
 */
internal expect fun buildQueenNative(body: SpatialRenderBody, keepEvery: Int, opaque: FloatChunks, glass: FloatChunks): Boolean

/**
 * The far water's cells are many but of few shapes, so each shape is built once and drawn at every place it is wanted, instead of once
 * per cell (the cells were about two thirds of the world's 40 MB). The first [templateFloats] floats of the world's vertices are the shapes,
 * one after another at the origin and size 1, in a template's own units; [places] is four floats an instance (x, y, z and size, which is
 * its scale), grouped by shape in [table]'s order; [table] is three ints a shape: its first vertex, how many vertices it has, and how many
 * instances. The vertex shader puts each vertex at `vertex * size + place` ([SPATIAL_VERTEX_SHADER], attribute `iPlace`).
 * The shapes from [glassFrom] on are translucent (the mycelium): a renderer draws them in the glass pass, after the opaque ones. Those from
 * [segmentFrom] on are not placed by a point and a size but are tube segments ([SPATIAL_SEGMENT_FLOATS] floats an instance, [spatialTubeSegments]):
 * their template is a prism whose vertices are (0 or 1 for the near or far ring, cos a, sin a), and the vertex shader, told so by `segmentMode`,
 * puts each on its ring.
 */
internal class SpatialInstances(
    val templateFloats: Int, val places: FloatArray, val table: IntArray,
    val glassFrom: Int = table.size / 3, val segmentFrom: Int = table.size / 3,
) {
    val shapes: Int get() = table.size / 3
    val instanceCount: Int get() = (0 until shapes).sumOf { table[it * 3 + 2] }

    companion object { val None = SpatialInstances(0, FloatArray(0), IntArray(0)) }
}

/** The far water's cells, collected as shapes and places: see [SpatialInstances]. */
private class SpatialCellInstances(private val quality: SpatialQuality, crowded: Boolean) {
    private val shapes = SpatialMeshBuilder(quality, crowded).apply { beginCells() }
    private class Shape(val first: Int, val vertices: Int) { val places = ArrayList<Float>() }
    private class Extra(val floats: FloatArray, val perInstance: Int, val template: (SpatialMeshBuilder) -> Unit)
    private val built = LinkedHashMap<String, Shape>()
    private var mycelium: SpatialMycelium? = null

    private fun shape(key: String, build: SpatialMeshBuilder.() -> Unit): Shape = built.getOrPut(key) {
        val first = shapes.vertexCount()
        shapes.build()
        Shape(first, shapes.vertexCount() - first)
    }

    private fun place(shape: Shape, cell: SubstrateCell) { shape.places += cell.position.x; shape.places += cell.position.y; shape.places += cell.position.z; shape.places += cell.size }

    /**
     * The nearer cells, with their organs and tendrils: one shape for each of the four body families at each of three levels of detail
     * (by how far out of focus the cell lies), so a cell is its family's shape at its own place and size.
     */
    fun zone(cells: List<SubstrateCell>) {
        for (cell in cells) {
            val scale = spatialDetailScale(spatialTypicalBlur(cell.position.length()))
            val bucket = if (scale >= .85f) 0 else if (scale >= .6f) 1 else 2
            val family = cell.id % 4
            val bucketScale = floatArrayOf(1f, .72f, .45f)[bucket]
            // The shape is a unit cell of the family's own anatomy; no exclusions, so its tendrils do not shy from the colony as an individual cell's did.
            val shape = shape("z$family/$bucket") { substrateCell(SubstrateCell(family + SHAPE_ID_BASE, SpatialPoint.Origin, 1f), emptyList(), bucketScale) }
            place(shape, cell)
        }
    }

    /** The deep field: one shape for each hue and body family. */
    fun deep(cells: List<SubstrateCell>) {
        for (cell in cells) {
            val family = cell.id % 4
            val shape = shape("d${cell.hue}/$family") { deepCell(SubstrateCell(family + SHAPE_ID_BASE, SpatialPoint.Origin, 1f, cell.hue)) }
            place(shape, cell)
        }
    }

    /** The mycelium's strands: a bead, a strand's tube and a tuft's tube, each one translucent shape (see [SpatialInstances]). */
    fun mycelium(parts: SpatialMycelium) { mycelium = parts }

    /** The shapes' vertices, and how they are placed. Empty when no cell and no part of the mycelium was added. */
    fun finish(): Pair<FloatArray, SpatialInstances> {
        val parts = mycelium
        // The mycelium's shapes come last: the beads, then the strands' tubes, then the tufts'; each is built once, and placed by its own floats.
        val extras = ArrayList<Extra>()
        if (parts != null) {
            if (parts.beads.isNotEmpty()) extras += Extra(parts.beads, 4) { it.beadTemplate() }
            if (parts.tubes.isNotEmpty()) extras += Extra(parts.tubes, SPATIAL_SEGMENT_FLOATS) { it.segmentTemplate(MYCELIUM_GOLD) }
            if (parts.tufts.isNotEmpty()) extras += Extra(parts.tufts, SPATIAL_SEGMENT_FLOATS) { it.segmentTemplate(MYCELIUM_FUZZ) }
        }
        if (built.isEmpty() && extras.isEmpty()) return FloatArray(0) to SpatialInstances.None
        val extraFirst = IntArray(extras.size); val extraCount = IntArray(extras.size)
        extras.forEachIndexed { i, extra ->
            extraFirst[i] = shapes.vertexCount()
            extra.template(shapes)
            extraCount[i] = shapes.vertexCount() - extraFirst[i]
        }
        val vertices = shapes.finish()
        val places = FloatArray(built.values.sumOf { it.places.size } + extras.sumOf { it.floats.size })
        val table = IntArray((built.size + extras.size) * 3)
        var at = 0
        built.values.forEachIndexed { i, shape ->
            for (k in shape.places.indices) places[at + k] = shape.places[k]
            at += shape.places.size
            table[i * 3] = shape.first; table[i * 3 + 1] = shape.vertices; table[i * 3 + 2] = shape.places.size / 4
        }
        extras.forEachIndexed { e, extra ->
            extra.floats.copyInto(places, at)
            at += extra.floats.size
            val i = built.size + e
            table[i * 3] = extraFirst[e]; table[i * 3 + 1] = extraCount[e]; table[i * 3 + 2] = extra.floats.size / extra.perInstance
        }
        val segmentFrom = built.size + extras.count { it.perInstance == 4 }
        return vertices to SpatialInstances(vertices.size, places, table, built.size, segmentFrom)
    }

    private companion object {
        /** A template's id is its family plus this, far from any real cell's, only so its shape is its own. */
        const val SHAPE_ID_BASE = 28
    }
}

internal fun SpatialRenderFrame.staticMesh(): SpatialWorldMesh {
    // A phone's world gets lighter again once the hive is a crowd: every creature is built with less (see [SPATIAL_CROWD]).
    val sparse = quality == SpatialQuality.Lean && bodies.count { it.form == "Creature" || it.form == "ProgrammaticNeuron" } > SPATIAL_CROWD
    // Each body is built with the detail it earns (the one being looked at and those at work get the most), not one level for the whole world.
    val details = spatialDetails(bodies, quality, sparse, focus)
    val baseline = spatialBaselineDetail(quality, sparse)
    val cells = SpatialCellInstances(quality, sparse)
    val builder = SpatialMeshBuilder(quality, sparse).apply {
        // The memory network's strands are most of the world's vertices, and all translucent: they are built together (natively where there is a
        // core), first of the translucent range as they always were; the rest of the cords are opaque and built in order. A strand built
        // apart still leaves the builder as it was left, so what comes after reads the same state.
        memoryCords(cords.filter { it.kind == "Memory" })
        tissueCords(cords.filter { it.kind != "Memory" })
        // The builder is left holding what the last cord left it (its optics and material), however the cords were built.
        cords.lastOrNull()?.let { beginCord(it) }
        (bodies + spores).forEach { body -> detail = details[body.id] ?: baseline; organism(body) }
        substrateSeed?.let { seed ->
            val at = (bodies + spores).map { it.position }
            sky()
            // The far water's cells are shapes drawn at many places (SpatialInstances), not built once each.
            cells.zone(nearCells(at, seed, quality))
            cells.deep(substrateDeepLayout(at, seed, quality))
            motes(seed)
        }
    }
    cells.mycelium(builder.myceliumParts())
    val (templates, instances) = cells.finish()
    // The shapes first, then the world's own opaque vertices, then the translucent last: a renderer draws the shapes once for each place.
    return builder.finishWorld(templates, instances)
}

/** The movers' vertices, one body after another, and how many vertices each has (for the renderer to draw each at its own place). */
/**
 * [counts] is two halves, one entry for each mover in each: how many opaque vertices it has, then how many translucent. The vertices are
 * every mover's opaque ones, then every mover's translucent ones, so a renderer draws the first half in the opaque pass and the second in the glass pass.
 */
internal class SpatialMoverMesh(val vertices: FloatArray, val counts: IntArray)

/** The movers, then the riders ([SpatialRenderFrame.riders]), each built at the origin: a few thousand triangles each, built when the set of movers changes and never as they move. */
internal fun SpatialRenderFrame.moverTriangles(): SpatialMoverMesh {
    val builder = SpatialMeshBuilder()
    val opaque = ArrayList<Int>(); val translucent = ArrayList<Int>()
    fun build(body: SpatialRenderBody) {
        val before = builder.vertexCount(); val glassBefore = builder.glassVertexCount()
        builder.organism(body)
        opaque += builder.vertexCount() - before; translucent += builder.glassVertexCount() - glassBefore
    }
    movers.forEach(::build)
    // A rider is a creature of the world: it is built with the detail it would have had standing in it.
    if (riders.isNotEmpty()) {
        val details = spatialDetails(bodies, quality, false, focus)
        for (body in riderBodies()) {
            builder.detail = details[body.id] ?: spatialBaselineDetail(quality, false)
            build(body.copy(position = SpatialPoint.Origin))
        }
    }
    return SpatialMoverMesh(builder.finish(), (opaque + translucent).toIntArray())
}

private fun rgb(r: Float, g: Float, b: Float) = SpatialPoint(r,g,b)

/** The mycelium's colours: of the one octahedron every bead is an instance of, of a strand's tube segments and of a tuft's. */
private val MYCELIUM_BEAD = rgb(.45f,.24f,.05f)
private val MYCELIUM_GOLD = rgb(.6f,.26f,.03f)
private val MYCELIUM_FUZZ = rgb(.22f,.08f,.22f)

/** A growing list of floats: the mycelium's instances, collected a part at a time. */
internal class FloatList {
    private var array = FloatArray(0)
    private var size = 0

    fun add(a: Float, b: Float, c: Float, d: Float) {
        grow(4)
        array[size++] = a; array[size++] = b; array[size++] = c; array[size++] = d
    }

    fun add(floats: FloatArray) { grow(floats.size); floats.copyInto(array, size); size += floats.size }

    private fun grow(by: Int) { if (size + by > array.size) array = array.copyOf(maxOf(size + by, array.size * 2, 64)) }

    fun toArray(): FloatArray = array.copyOf(size)
}

private val warmGlow = rgb(1.12f, .82f, .025f)

private val bodyPalette = listOf(rgb(.12f,.62f,.57f),rgb(.28f,.42f,.85f),rgb(.55f,.24f,.75f),rgb(.12f,.67f,.83f),rgb(.8f,.39f,.2f))

/** Functional pigment follows declared agent function, not cosmetic ownership or a task label. */
private fun signalTint(signal: SpatialCellSignal): SpatialPoint = when(signal) {
    SpatialCellSignal.Excitatory -> rgb(.88f,.26f,.10f)
    SpatialCellSignal.Inhibitory -> rgb(.24f,.35f,.86f)
    SpatialCellSignal.Modulatory -> rgb(.10f,.67f,.59f)
    SpatialCellSignal.Unclassified -> rgb(.36f,.48f,.48f)
}

private fun bodyTint(b: SpatialRenderBody): SpatialPoint = when {
    b.form == "Nucleus" -> rgb(.29f,.22f,.39f)
    b.form == "Spore" -> when (b.state) {
        "Source" -> rgb(.32f,.66f,.8f)
        "Context" -> rgb(.1f,.85f,.65f)
        "Tag" -> rgb(.95f,.6f,.18f)
        "Phrase" -> rgb(.57f,.36f,.9f)
        "Summary" -> rgb(.4f,.7f,.95f)
        "Category" -> rgb(.9f,.36f,.3f)
        "Generalization" -> rgb(.9f,.7f,.32f)
        "Contrast" -> rgb(.95f,.28f,.55f)
        "Keeper" -> rgb(.95f,.85f,.53f)
        "Habit" -> rgb(.2f,.9f,.4f)
        "Procedure" -> rgb(.28f,.7f,.95f)
        else -> rgb(.2f,.7f,.65f)
    }
    b.state == "Failed" || b.form == "WitheredEgg" -> rgb(.5f,.12f,.18f)
    b.state == "Gate" -> rgb(.9f,.55f,.15f)
    b.genome != null -> signalTint(b.genome.pigment)
    else -> bodyPalette[(b.seed.toUInt() % bodyPalette.size.toUInt()).toInt()]
}

private fun cordTint(kind: String): SpatialPoint = when (kind) {
    "Neural" -> rgb(.15f,.54f,.62f)
    "Exploratory" -> rgb(.2f,.48f,.37f)
    "Reticulate" -> rgb(.32f,.3f,.62f)
    "Cord" -> rgb(.7f,.27f,.16f)
    "Memory" -> rgb(.28f,.58f,.34f)
    "Dependency" -> rgb(.18f,.36f,.5f)
    "Transfer" -> rgb(1f,.55f,.18f)
    // Tissue under attack by the Antagonist: inflamed; and burrowed into: swollen and dark.
    // A tether that waits for failure, or for any outcome, rather than success.
    "ConditionalFailure" -> rgb(.82f,.25f,.25f)
    "ConditionalAny" -> rgb(.95f,.8f,.25f)
    // One agent consulted another: no dependency, so a colour no tether has.
    "Consultation" -> rgb(.58f,.4f,.9f)
    "Attacked" -> rgb(.62f,.1f,.1f)
    "Burrowed" -> rgb(.3f,.03f,.09f)
    else -> rgb(.15f,.5f,.46f)
}

internal const val SPATIAL_HAIR_ROUGHNESS = .38f
private const val NEURON_SKIN_ROUGHNESS = .17f
private const val SAIL_SKIN_ROUGHNESS = .158f
private const val FAN_SKIN_ROUGHNESS = .184f
private const val FRILL_ROUGHNESS = .201f
private const val CLERK_GEL_ROUGHNESS = .19f
private const val PLUMED_SKIN_ROUGHNESS = .86f
private const val VEIL_ROUGHNESS = .21f
private const val QUEEN_HALO_ROUGHNESS = .95f

/**
 * The least radius of a mycelium strand, in world units: about 4 px across in the memory overview (a pixel there is about 2 * SPATIAL_FOCAL_SCALE * range / height
 * = .006 units at 20 from a 1600 px screen). A strand's own radius is a fraction of its weight (.003 to .014), which is a pixel or less at that distance,
 * and a faint additive line that thin does not read on a phone while the spores beside it (a tenth of a unit across and more) do.
 */
internal const val SPATIAL_MYCELIUM_MIN_RADIUS = .012f

internal fun spatialMyceliumRadius(width: Float): Float = maxOf(width * .22f, SPATIAL_MYCELIUM_MIN_RADIUS)

/** The mycelium's roughness, distinct from every other material's by more than the shader's .002 tolerance: the glass shader marks its pixels sharp by it. */
internal const val SPATIAL_MYCELIUM_ROUGHNESS = .805f


/** How strongly translucent geometry is added to the scene (the shader's `glassGain`). */
internal const val SPATIAL_GLASS_GAIN = .6f

/** Artist-tuned optical response, not task health, activity or agent identity. */
internal data class SpatialMaterial(val roughness: Float, val transmission: Float, val emission: Float)

internal object SpatialMaterials {
    val Solid = SpatialMaterial(.58f,0f,0f)
    val Membrane = SpatialMaterial(.23f,.72f,0f)
    val Tissue = SpatialMaterial(.27f,.58f,0f)
    /**
     * A creature's skin. Its third value is not light: on the skin it is how much of the stalk's teal the shader protects from the amber
     * under-light (0 on the body, 1 at the stalk's top; `skin_material` in `aive_core::mesh::agent`), so the skin never glows by it.
     */
    val NeuronSkin = SpatialMaterial(NEURON_SKIN_ROUGHNESS,.86f,0f)
    val PlumedSkin = SpatialMaterial(PLUMED_SKIN_ROUGHNESS, .08f, 0f)
    val QueenCore = SpatialMaterial(.28f, .08f, 1.27f)
    val QueenRay = SpatialMaterial(.25f, .26f, .26f)
    val QueenHalo = SpatialMaterial(QUEEN_HALO_ROUGHNESS, 0f, 0f)
    val ClerkGel = SpatialMaterial(CLERK_GEL_ROUGHNESS,.27f,0f)
    val EmberFuzz = SpatialMaterial(SPATIAL_HAIR_ROUGHNESS,0f,1.3f)
    val Cornea = SpatialMaterial(.09f,.16f,0f)
    /** A glowing iris: wet, and lit from within a little. */
    val Iris = SpatialMaterial(.12f,.1f,.55f)
    /** Hair is the one material of this roughness, which the vertex shader reads to let its tips lag behind the body's sway. */
    val Hair = SpatialMaterial(SPATIAL_HAIR_ROUGHNESS,.22f,0f)
    val Organelle = SpatialMaterial(.29f,.24f,2.1f)
    val Spore = SpatialMaterial(.32f,.32f,.35f)
    val Transfer = SpatialMaterial(.28f,.28f,.85f)
    /** The mycelium's faint glow. */
    val Mycelium = SpatialMaterial(SPATIAL_MYCELIUM_ROUGHNESS,0f,.05f)
    /** The bright highlight on a glassy eye. */
    val Catchlight = SpatialMaterial(.1f,0f,1.6f)
    /** The sky: one huge dome behind everything, which the shader paints with the water's haze instead of lighting. */
    val Sky = SpatialMaterial(.97f,0f,0f)
    /** A hitchhiker's shell: hard, dark and a little wet. */
    val Armour = SpatialMaterial(.19f,.06f,0f)
    /** The floor of a pore: duller and more shadowed than the skin around it. */
    val Pore = SpatialMaterial(.42f,.18f,0f)
}

internal class SpatialMeshBuilder(private val quality: SpatialQuality = SpatialQuality.Balanced, crowded: Boolean = false) {
    /** How much of the body now being built is kept: set by the caller for each body ([spatialDetails]); the world's baseline until it is. */
    var detail: SpatialDetail = spatialBaselineDetail(quality, crowded)
    private val sparse: Boolean get() = detail == SpatialDetail.Sparse
    private val lean: Boolean get() = detail != SpatialDetail.Full

    /** How many of a decorative tube's points are kept: all, every second one in a Lean world, every third in a crowd. */
    internal val keepEvery: Int get() = if (sparse) 3 else if (lean) 2 else 1

    /** [count] hairs, or a share of them when the world is Lean (two thirds) or a crowd (a third). */
    private fun hairs(count: Int): Int = if (sparse) (count + 2) / 3 else if (lean) (count * 2 + 2) / 3 else count

    private var chunks = FloatChunks()
    private val beadPlaces = FloatList()
    private val tubeSegments = FloatList()
    private val tuftSegments = FloatList()

    /**
     * The mycelium's strands built so far, as instances (see [SpatialMycelium]): a bead is one small octahedron ([beadTemplate]) drawn at a
     * place and a radius, a tube is a three-sided prism ([segmentTemplate]) drawn once for each segment, put on its rings by the shader. Nothing
     * of the mycelium is a vertex.
     */
    fun myceliumParts() = SpatialMycelium(tubeSegments.toArray(), tuftSegments.toArray(), beadPlaces.toArray())

    /** The bead's octahedron at the origin, size 1: what an instance's place and radius turn into the bead [speck] builds there. */
    fun beadTemplate() = speck(SpatialPoint.Origin, 1f, MYCELIUM_BEAD)

    /**
     * The prism a tube segment is an instance of, in [color]: for each of [SPATIAL_SEGMENT_SIDES] sides, two triangles between the near ring (x 0)
     * and the far (x 1), in the order `tube` writes them. A vertex is (ring, cos a, sin a) of its angle, not a place: the shader (`segmentMode`)
     * turns it into `centre + (right * cos a + up * sin a) * radius` of that ring, and the normal into the direction in the parentheses.
     */
    fun segmentTemplate(color: SpatialPoint) {
        fun corner(ring: Int, j: Int): Sample { val angle = 2f * pi * j / SPATIAL_SEGMENT_SIDES; return Sample(SpatialPoint(ring.toFloat(), cos(angle), sin(angle)), SpatialPoint.Origin) }
        for (j in 0 until SPATIAL_SEGMENT_SIDES) {
            val k = (j + 1) % SPATIAL_SEGMENT_SIDES
            val a = corner(0, j); val b = corner(1, j); val c = corner(1, k); val d = corner(0, k)
            triangle(a, b, c, color, SpatialMaterials.Mycelium); triangle(a, c, d, color, SpatialMaterials.Mycelium)
        }
    }

    /** A decorative tube built as vertices, the way `tube` writes it: what [spatialTubeSegments] and [segmentTemplate] must reproduce. */
    internal fun plainTube(points: List<SpatialPoint>, width: Float, color: SpatialPoint, profile: (Float) -> Float = { 1f }) {
        tube(points, width, color, SPATIAL_SEGMENT_SIDES, SpatialMaterials.Mycelium, profile = profile)
    }

    /** Translucent geometry (shells, haze, motes) is kept apart and joined after the opaque, so a surface can draw it last, glowing and unwritten to depth. */
    private var glassChunks = FloatChunks()
    private var glass = false
    /** How many floats at the end of the finished array are translucent. */
    var glassFloats = 0
        private set
    private val pi = PI.toFloat()
    private var opticalAnchor: SpatialPoint? = null
    private var opticalMultiplier = 1f
    private var surfaceMaterial = SpatialMaterials.Solid

    /**
     * The vertices as one array, exactly (the movers', and what a test reads). The native segments are copied in and freed here, since nothing
     * will read them again.
     */
    fun finish(head: FloatArray = FloatArray(0)): FloatArray {
        // The [head] (the cell templates) is written into the one array, so the world is not copied again to put them in front.
        val out = FloatArray(head.size + chunks.size + glassChunks.size)
        head.copyInto(out)
        chunks.copyInto(out, head.size)
        glassChunks.copyInto(out, head.size + chunks.size)
        glassFloats = glassChunks.size
        chunks.release(); glassChunks.release()
        chunks = FloatChunks(); glassChunks = FloatChunks()
        return out
    }

    /**
     * The world as [SpatialWorldMesh] segments, nothing copied: the [head] (the cell templates), then the opaque, then the translucent, each
     * kept as the heap pieces and the leased native chunks it was built from. The builder lets go of them, so the world is held once.
     */
    fun finishWorld(head: FloatArray, instances: SpatialInstances): SpatialWorldMesh {
        val segments = ArrayList<WorldSegment>()
        if (head.isNotEmpty()) segments += HeapSegment(head, head.size)
        segments += chunks.segments()
        segments += glassChunks.segments()
        glassFloats = glassChunks.size
        chunks = FloatChunks(); glassChunks = FloatChunks()
        return SpatialWorldMesh(segments, glassFloats, instances)
    }

    /**
     * The memory network's strands ([cords] must all be [SpatialRenderCord.kind] `Memory`), built all at once: by the native core where
     * there is one ([buildMyceliumNative], which throws [NativeCoreUnavailable] rather than fall back); [cord] is the Kotlin builder the native one is held to.
     */
    fun memoryCords(cords: List<SpatialRenderCord>) {
        if (cords.isEmpty()) return
        require(cords.all { it.kind == "Memory" })
        if (!buildMyceliumNative(cords, keepEvery, quality == SpatialQuality.Cinematic) { made ->
                tubeSegments.add(made.tubes); tuftSegments.add(made.tufts); beadPlaces.add(made.beads)
            }) {
            cords.forEach { cord(it) }
        }
    }

    /**
     * The tissue ([cords] must none be [SpatialRenderCord.kind] `Memory`), built all at once, in order: by the native core where there is one
     * ([buildTissueCordsNative], which throws [NativeCoreUnavailable] rather than fall back); [cord] is the Kotlin builder the native one is held to.
     */
    fun tissueCords(cords: List<SpatialRenderCord>) {
        if (cords.isEmpty()) return
        require(cords.none { it.kind == "Memory" })
        if (!buildTissueCordsNative(cords, keepEvery, chunks)) cords.forEach { cord(it) }
    }

    /** Builds [block] into the translucent range: added to what is behind, never written to depth. */
    private inline fun glassly(block: () -> Unit) { val before = glass; glass = true; block(); glass = before }

    /** How many vertices have been built so far. */
    fun vertexCount(): Int = chunks.size / SPATIAL_VERTEX_FLOATS

    /** How many translucent vertices have been built so far. */
    fun glassVertexCount(): Int = glassChunks.size / SPATIAL_VERTEX_FLOATS

    private fun vertex(p: SpatialPoint, n: SpatialPoint, c: SpatialPoint, material: SpatialMaterial) {
        val anchor = opticalAnchor ?: p
        if (glass) {
            val at = glassChunks.reserve(SPATIAL_VERTEX_FLOATS)
            writeVertex(glassChunks.array, at, p, n, c, anchor, material)
        } else {
            val at = chunks.reserve(SPATIAL_VERTEX_FLOATS)
            writeVertex(chunks.array, at, p, n, c, anchor, material)
        }
    }

    private fun writeVertex(a: FloatArray, at: Int, p: SpatialPoint, n: SpatialPoint, c: SpatialPoint, anchor: SpatialPoint, material: SpatialMaterial) {
        var i = at
        a[i++] = p.x; a[i++] = p.y; a[i++] = p.z
        a[i++] = n.x; a[i++] = n.y; a[i++] = n.z
        a[i++] = c.x; a[i++] = c.y; a[i++] = c.z
        a[i++] = anchor.x; a[i++] = anchor.y; a[i++] = anchor.z
        a[i++] = opticalMultiplier
        a[i++] = material.roughness; a[i++] = material.transmission; a[i] = material.emission
    }

    private fun triangle(a: Sample,b: Sample,c: Sample,color: SpatialPoint,material: SpatialMaterial = surfaceMaterial) {
        vertex(a.p,a.n,a.tint ?: color,a.material ?: material); vertex(b.p,b.n,b.tint ?: color,b.material ?: material); vertex(c.p,c.n,c.tint ?: color,c.material ?: material)
    }

    private data class Sample(val p: SpatialPoint,val n: SpatialPoint,val tint: SpatialPoint? = null,val material: SpatialMaterial? = null)

    /**
     * Sculpted closed soma. The same directional function anchors its roots and sockets.
     * Cache grid vertices; finite-difference tangents follow the actual displaced surface,
     * including folds, rather than shading a smooth ellipsoid underneath the sculpt.
     */
    private fun sphere(center: SpatialPoint,radius: Float,color: SpatialPoint,seed: Int,form: String,
        detail: Int = 18,material: SpatialMaterial = surfaceMaterial,
        roots: List<SpatialPoint> = emptyList(),sockets: List<SpatialPoint> = emptyList(),
        stretch: SpatialPoint? = null,
    ) {
        val phase=(seed.toUInt()%628u).toFloat()/100f
        val morph=spatialMorphology(seed)
        val shaped=form in listOf("Nucleus","Creature","ProgrammaticNeuron")
        val axes=if(shaped && form!="Nucleus") morph.shape else SpatialPoint(1f,1f,1f)
        val lobes=if(form=="Nucleus") 7 else morph.lobes
        val relief=if(form=="Nucleus") .26f else morph.relief
        fun offset(d: SpatialPoint) = when {
            shaped -> spatialSomaOffset(d, axes, lobes, relief, phase, roots, sockets)
            stretch != null -> SpatialPoint(d.x * stretch.x, d.y * stretch.y, d.z * stretch.z)
            else -> d
        }
        fun sample(i: Int,j: Int): Sample {
            val phi=pi*i/detail
            val theta=pi*j/detail
            val d=when(i) {
                0 -> SpatialPoint(0f,1f,0f)
                detail -> SpatialPoint(0f,-1f,0f)
                else -> SpatialPoint(sin(phi)*cos(theta),cos(phi),sin(phi)*sin(theta))
            }
            val pos=offset(d)
            val normal = if (stretch != null) {
                SpatialPoint(d.x / stretch.x, d.y / stretch.y, d.z / stretch.z).unit()
            } else if (!shaped) d else {
                val side=d.cross(if(abs(d.y)>.9f) SpatialPoint(1f,0f,0f) else SpatialPoint(0f,1f,0f)).unit()
                val up=d.cross(side).unit()
                val du=offset((d+side*.002f).unit())-offset((d-side*.002f).unit())
                val dv=offset((d+up*.002f).unit())-offset((d-up*.002f).unit())
                du.cross(dv).unit().let { if(it==SpatialPoint.Origin) d else if(dot(it,d)<0f) it*(-1f) else it }
            }
            val warm=if(shaped) ((.12f-d.y)*.72f).coerceIn(0f,.78f) else 0f
            val grain=if(shaped) .88f+.12f*sin(d.x*19f+d.z*11f+phase)*sin(d.y*17f) else 1f
            val tint=(color*(1f-warm)+rgb(.97f,.29f,.105f)*warm)*grain
            return Sample(center+pos*radius,normal,tint)
        }
        val rings=List(detail+1) { i -> List(detail*2) { j -> sample(i,j) } }
        for(i in 0 until detail) for(j in 0 until detail*2) {
            val k=(j+1)%(detail*2)
            val a=rings[i][j];val b=rings[i+1][j];val c=rings[i+1][k];val d=rings[i][k]
            triangle(a,b,c,color,material);triangle(a,c,d,color,material)
        }
    }

    /** Transport one ring frame along the whole curve, sharing joints rather than leaving cracks. */
    private fun tube(points: List<SpatialPoint>, width: Float, color: SpatialPoint, sides: Int = 7, material: SpatialMaterial = surfaceMaterial, tintAt: ((Float) -> SpatialPoint)? = null,
        followProfileNormals: Boolean = false,
        radialShape: ((Int, Float) -> Float)? = null,
        lateralOffset: ((Int) -> SpatialPoint)? = null,
        radialTint: ((Int, Int) -> SpatialPoint)? = null,
        materialAt: ((Float) -> SpatialMaterial)? = null,
        /** False when the caller reads the returned rings by index or joins them to another tube's: such a tube is never thinned. */
        thinnable: Boolean = true,
        profile: (Float) -> Float = { 1f },
    ): List<List<Sample>> {
        if (width <= 0f || !width.isFinite()) return emptyList()
        // A decorative tube (no per-ring shape, tint or material, none of its rings read back) keeps fewer points, and fewer sides if it has many, when the world is Lean.
        val thin = thinnable && keepEvery > 1 && radialShape == null && radialTint == null && materialAt == null && lateralOffset == null && !followProfileNormals
        val sides = if (thin && sides > 6) maxOf(5, sides / 2) else sides
        val path = mutableListOf<SpatialPoint>()
        val source = if (thin && points.size > 8) points.filterIndexed { i, _ -> i % keepEvery == 0 || i == points.lastIndex } else points
        for (p in source) if (p.finite() && (path.isEmpty() || (p-path.last()).length() > .00001f)) path += p
        if (path.size < 2) return emptyList()
        var right = SpatialPoint.Origin
        val samples = path.mapIndexed { i,p ->
            val incoming = if (i > 0) (p-path[i-1]).unit() else SpatialPoint.Origin
            val outgoing = if (i < path.lastIndex) (path[i+1]-p).unit() else SpatialPoint.Origin
            val tangent = (incoming+outgoing).unit().takeUnless { it == SpatialPoint.Origin } ?: outgoing
            val projected = (right-tangent*dot(right,tangent)).unit()
            right = if (projected != SpatialPoint.Origin) projected else tangent.cross(
                if (abs(tangent.y) > .9f) SpatialPoint(1f,0f,0f) else SpatialPoint(0f,1f,0f)).unit()
            val up = right.cross(tangent)
            val center = p + (lateralOffset?.invoke(i) ?: SpatialPoint.Origin)
            List(sides) { j ->
                val angle = 2f*pi*j/sides
                val n = right*cos(angle)+up*sin(angle)
                val scale = radialShape?.invoke(i, angle) ?: 1f
                val tint = radialTint?.invoke(i, j) ?: tintAt?.invoke(i.toFloat() / path.lastIndex)
                Sample(center+n*(width*profile(i.toFloat()/path.lastIndex)*scale),n,tint,materialAt?.invoke(i.toFloat()/path.lastIndex))
            }
        }
        val rings = if (!followProfileNormals) samples else samples.mapIndexed { i, ring ->
            val previous = samples[(i - 1).coerceAtLeast(0)]
            val next = samples[(i + 1).coerceAtMost(samples.lastIndex)]
            ring.mapIndexed { j, sample ->
                val along = next[j].p - previous[j].p
                val around = ring[(j + 1) % sides].p - ring[(j + sides - 1) % sides].p
                val normal = around.cross(along).unit()
                when {
                    normal == SpatialPoint.Origin -> sample
                    dot(normal, sample.n) < 0f -> sample.copy(n = normal * -1f)
                    else -> sample.copy(n = normal)
                }
            }
        }
        for (i in 1 until rings.size) for (j in 0 until sides) {
            val k = (j+1)%sides
            val a = rings[i-1][j]; val b = rings[i][j]; val c = rings[i][k]; val d = rings[i-1][k]
            triangle(a,b,c,color,material); triangle(a,c,d,color,material)
        }
        return rings
    }

    /**
     * The deep field: far cells of every size and hue, with little detail (the optics blur them a great deal) and no fringe, a few embers
     * in each, so the water behind the colony is layered with soft shapes. See [substrateDeepLayout].
     */
    /** Readies the builder for cells built as shapes: each vertex is lit and blurred by its own depth, as a cell's always was. */
    fun beginCells() { opticalAnchor = null; opticalMultiplier = 1f }

    fun deepSubstrate(cells: List<SubstrateCell>) {
        opticalAnchor = null; opticalMultiplier = 1f
        for (cell in cells) deepCell(cell)
    }

    /** One deep cell, at [cell]'s place and size (a cell at the origin with size 1 is a template to place by an instance's own offset and scale). */
    fun deepCell(cell: SubstrateCell) {
        val lean = quality == SpatialQuality.Lean
        val detail = if (lean) 3 else 6
        val anatomy = substrateAnatomy(cell.id)
        val body = deepHue(cell)
        fun at(d: SpatialPoint) = cell.position + substrateSurface(cell.id, d, anatomy) * cell.size
        fun dir(i: Int, j: Int): SpatialPoint {
            val phi = pi * i / detail; val theta = pi * j / detail
            return when (i) { 0 -> SpatialPoint(0f,1f,0f); detail -> SpatialPoint(0f,-1f,0f); else -> SpatialPoint(sin(phi)*cos(theta), cos(phi), sin(phi)*sin(theta)) }
        }
        val rings = List(detail + 1) { i -> List(detail * 2) { j -> val d = dir(i, j); Sample(at(d), d, body) } }
        for (i in 0 until detail) for (j in 0 until detail * 2) {
            val k = (j + 1) % (detail * 2)
            val a = rings[i][j]; val b = rings[i + 1][j]; val c = rings[i + 1][k]; val d = rings[i][k]
            triangle(a, b, c, body, SpatialMaterials.Membrane); triangle(a, c, d, body, SpatialMaterials.Membrane)
        }
        for (organ in anatomy.organs.take(if (lean) 1 else 3)) {
            val center = cell.position + substrateSurface(cell.id, organ.direction, anatomy) * (cell.size * .96f)
            sphere(center, cell.size * organ.radius, if (organ.ember) rgb(1f,.608f,.408f) else rgb(.396f,.757f,.831f), cell.id * 7, "Pocket", if (lean) 3 else 6, SpatialMaterials.Organelle)
        }
    }

    /**
     * The water, after the keeper's references: suspended motes in three size bands, each a small glowing octahedron, the smallest sharp
     * (sparks), and the larger ones soft, round and out of focus (orange bokeh). Nothing is wrapped round anything: no bubbles, no shells.
     */
    fun motes(seed: Int = 0) {
        opticalMultiplier = 1f; glass = true
        val ember = rgb(.93f,.58f,.43f); val aqua = rgb(.50f,.73f,.75f); val violet = rgb(.30f,.18f,.50f)
        val radii = SUBSTRATE_MOTE_RADII
        val blur = floatArrayOf(0f, 1.6f, 3.2f)
        for (band in 0..2) for (mote in substrateMotes(band, quality)) {
            val r = radii[band]; val c = mote.position
            opticalAnchor = if (band == 0) null else c
            opticalMultiplier = blur[band].coerceAtLeast(1f)
            if (band == 2) { sphere(c, r, (if (mote.ember) ember else violet) * .75f, mote.position.x.toInt() + 3, "Eye", 8, SpatialMaterials.Organelle); continue }
            val top = Sample(c + SpatialPoint(0f,r,0f), SpatialPoint(0f,1f,0f)); val bottom = Sample(c + SpatialPoint(0f,-r,0f), SpatialPoint(0f,-1f,0f))
            val ring = List(4) { k -> val a = pi / 2f * k; val d = SpatialPoint(cos(a), 0f, sin(a)); Sample(c + d * r, d) }
            for (k in 0 until 4) {
                val a = ring[k]; val b = ring[(k + 1) % 4]
                triangle(top, a, b, if (mote.ember) ember else aqua, SpatialMaterials.Organelle)
                triangle(bottom, b, a, if (mote.ember) ember else aqua, SpatialMaterials.Organelle)
            }
        }
        // Large soft discs of colour, far and wide: the bokeh that fills the references' backgrounds. The widest blur there is.
        for (disc in substrateBokeh(quality, seed)) {
            opticalAnchor = disc.position; opticalMultiplier = 4f
            val colour = glowing(BOKEH_COLORS[disc.hue], disc.glow)
            sphere(disc.position, disc.radius, colour, disc.hue * 31 + disc.position.x.toInt(), "Eye", 6, SpatialMaterials.Organelle)
            // A light that burns has a hot heart, paler and smaller, as the orange discs of the references do.
            if (disc.glow > 1.05f) sphere(disc.position, disc.radius * .5f, glowing(colour, 1.5f), disc.hue * 17 + disc.position.y.toInt(), "Eye", 6, SpatialMaterials.Organelle)
        }
        glass = false
    }

    /**
     * The water behind everything: a huge dome, never lit or fogged. The shader paints it from the view direction (teal above, a violet and
     * pink haze below, in soft blotches), so the far water is not one flat colour.
     */
    fun sky() {
        opticalAnchor = null; opticalMultiplier = 0f
        surfaceMaterial = SpatialMaterials.Sky
        sphere(SpatialPoint.Origin, 160f, rgb(.06f, .23f, .27f), 1, "Eye", 12, SpatialMaterials.Sky)
    }

    /** The peripheral biosphere (SpatialSubstrate.kt): cells with luminous organs and swept tendrils, far out and out of focus. */
    fun substrate(cells: List<SubstrateCell>, exclusions: List<SpatialPoint>) {
        opticalAnchor = null; opticalMultiplier = 1f
        for (cell in cells) substrateCell(cell, exclusions, spatialDetailScale(spatialTypicalBlur(cell.position.length())))
    }

    /**
     * One cell, at [cell]'s place and size, with the detail [scale] gives (see [spatialDetailScale]). A cell at the origin with size 1 is a
     * template: everything here is relative to the cell's place and proportional to its size, so an instance puts it anywhere at any size.
     */
    fun substrateCell(cell: SubstrateCell, exclusions: List<SpatialPoint>, scale: Float) {
        val teal = rgb(.133f,.369f,.447f); val pink = rgb(.659f,.310f,.471f)
        val fringe = mapOf(SubstratePigment.Teal to rgb(.22f,.553f,.60f), SubstratePigment.Coral to rgb(.812f,.443f,.361f), SubstratePigment.Violet to rgb(.459f,.333f,.678f))
        val cinematic = quality == SpatialQuality.Cinematic
        val lean = quality == SpatialQuality.Lean
        val baseDetail = if (cinematic) 14 else if (lean) 4 else 10
        // Out of the focal plane the cell is a blur of colour: fewer rings, simpler normals, fewer organs and tendrils (spatialDetailScale).
        val detail = (baseDetail * scale).roundToInt().coerceAtLeast(3)
        val simple = scale < .7f
        val anatomy = substrateAnatomy(cell.id)
        fun at(d: SpatialPoint) = cell.position + substrateSurface(cell.id, d, anatomy) * cell.size
        fun dir(i: Int, j: Int): SpatialPoint {
            val phi = pi * i / detail; val theta = pi * j / detail
            return when (i) { 0 -> SpatialPoint(0f,1f,0f); detail -> SpatialPoint(0f,-1f,0f); else -> SpatialPoint(sin(phi)*cos(theta), cos(phi), sin(phi)*sin(theta)) }
        }
        val rings = List(detail + 1) { i -> List(detail * 2) { j ->
            val d = dir(i, j)
            // A dissolved cell is lit by its radial normal: the four surface evaluations per vertex that sharpen it are invisible under the blur.
            val n = if (simple) d else {
                val side = d.cross(if (abs(d.y) > .9f) SpatialPoint(1f,0f,0f) else SpatialPoint(0f,1f,0f)).unit()
                val up = d.cross(side).unit()
                val du = at((d + side * .002f).unit()) - at((d - side * .002f).unit())
                val dv = at((d + up * .002f).unit()) - at((d - up * .002f).unit())
                du.cross(dv).unit().let { if (it == SpatialPoint.Origin) d else if (dot(it, d) < 0f) it * (-1f) else it }
            }
            val warmth = (max(0f, -d.y) * .55f + .18f * sin(d.x * 8f + d.z * 5f + anatomy.phase).let { it * it }).coerceIn(0f, 1f)
            Sample(at(d), n, teal * (1f - warmth) + pink * warmth)
        } }
        for (i in 0 until detail) for (j in 0 until detail * 2) {
            val k = (j + 1) % (detail * 2)
            val a = rings[i][j]; val b = rings[i + 1][j]; val c = rings[i + 1][k]; val d = rings[i][k]
            triangle(a, b, c, teal, SpatialMaterials.Membrane); triangle(a, c, d, teal, SpatialMaterials.Membrane)
        }
        for (organ in anatomy.organs.take(if (simple) 2 else anatomy.organs.size)) {
            val center = cell.position + substrateSurface(cell.id, organ.direction, anatomy) * (cell.size * .96f)
            sphere(center, cell.size * organ.radius, if (organ.ember) rgb(1f,.608f,.408f) else rgb(.396f,.757f,.831f), cell.id * 7, "Pocket", ((if (lean) 4 else 8) * scale).roundToInt().coerceAtLeast(3), SpatialMaterials.Organelle)
        }
        for (tendril in substrateFringe(cell, exclusions, ((if (cinematic) 6 else if (lean) 2 else 4) * scale).roundToInt().coerceAtLeast(1))) {
            val color = teal * .5f + fringe.getValue(tendril.pigment) * .5f
            val ratio = tendril.tipRadius / tendril.radius
            tube(catmullRom(tendril.points, if (lean) 2 else 4), tendril.radius, color, if (lean) 3 else 5, SpatialMaterials.Tissue) { t -> 1f - t * (1f - ratio) }
        }
    }

    /**
     * A functional link as a stalk, like the ones the creatures hang from in the keeper's references: one thin, seamless tube that flares
     * into a funnel where it joins each creature, thins to a thread between them, and runs from teal at the dependency's start to orange
     * at its end (a transfer, which carries something, is orange throughout). Nothing is wrapped around it.
     */
    private fun axon(c: SpatialRenderCord) {
        val phase = (c.points.firstOrNull()?.let { it.x*2f+it.z*3f } ?: 0f)
        val teal = rgb(.12f,.55f,.54f); val warm = rgb(.78f,.30f,.14f)
        val transfer = c.kind == "Transfer"
        tube(c.points,c.width,cordTint(c.kind),12,if (transfer) SpatialMaterials.Transfer else SpatialMaterials.Membrane,{ u ->
            when {
                transfer -> mix(warm, rgb(1f, .55f, .18f), u)
                c.startsAtTail -> mix(warm, teal, sin(pi * u))
                else -> mix(teal, warm, ease(.35f, 1f, u))
            }
        }) { u ->
            val ends = (1f - sin(pi*u).coerceAtLeast(0f).pow(.5f))
            val flare = if (c.startsAtTail) ease(.45f, 1f, u) else 1f
            .42f + 2.6f * ends * ends * flare + .08f * sin(u * 9f + phase)
        }
    }

    /**
     * The memory network, after the keeper's references: thin orange-gold hyphae that follow each real association (so the web has the
     * shape of the data), beaded where they bend, with a violet-pink fuzz of fine hairs along them and a few glowing beads that sit in the
     * background. No spore is drawn in it. Added light, never solid.
     */
    private fun mycelium(c: SpatialRenderCord) {
        if (c.points.size < 2) return
        spatialTubeSegments(c.points, spatialMyceliumRadius(c.width), keepEvery, tubeSegments)
        val cinematic = quality == SpatialQuality.Cinematic
        val every = if (cinematic) .4f else .7f
        val seed = (c.points.first().x * 977f + c.points.first().z * 131f).toInt()
        // Beaded joints, where the hypha bends.
        for (p in c.points.drop(1).dropLast(1)) beadPlaces.add(p.x, p.y, p.z, .012f + c.width * .1f)
        var carried = (substrateNoise(seed) * every)
        var count = 0
        for ((a, b) in c.points.zipWithNext()) {
            val span = (b - a).length()
            var at = every - carried
            while (at < span) {
                val k = at / span
                val n = (seed + (at * 100f).toInt())
                val here = a + (b - a) * k
                // A tuft of fine violet-pink hairs leaning off the strand, on every other stop.
                if (count++ % 6 == 0) {
                    val d = SpatialPoint(substrateNoise(n) - .5f, substrateNoise(n + 1) - .5f, substrateNoise(n + 2) - .5f).unit()
                    spatialTubeSegments(listOf(here, here + d * .07f + SpatialPoint(0f, .02f, 0f), here + d * .13f), c.width * .05f, keepEvery, tuftSegments) { 1f - it * .8f }
                } else if (substrateNoise(n + 4) > .93f) {
                    beadPlaces.add(here.x, here.y, here.z, .008f + c.width * .07f)
                }
                at += every * (.6f + .8f * substrateNoise(n + 3))
            }
            carried = (carried + span) % every
        }
    }

    /** A single small octahedron of light. */
    internal fun speck(c: SpatialPoint, r: Float, color: SpatialPoint) {
        val top = Sample(c + SpatialPoint(0f,r,0f), SpatialPoint(0f,1f,0f)); val bottom = Sample(c + SpatialPoint(0f,-r,0f), SpatialPoint(0f,-1f,0f))
        val ring = List(4) { k -> val a = pi / 2f * k; val d = SpatialPoint(cos(a), 0f, sin(a)); Sample(c + d * r, d) }
        for (k in 0 until 4) {
            val a = ring[k]; val b = ring[(k + 1) % 4]
            triangle(top, a, b, color, SpatialMaterials.Mycelium); triangle(bottom, b, a, color, SpatialMaterials.Mycelium)
        }
    }

    /**
     * What a cord leaves the builder holding (its optics and material) before it adds a vertex. A strand built apart by [memoryCords]
     * still sets it, so whatever is built next, a queen who reads the material, finds what it always did.
     */
    fun beginCord(c: SpatialRenderCord) {
        opticalAnchor = null
        opticalMultiplier = spatialBlurScale(c.blurScale)
        surfaceMaterial = when(c.kind) {
            "Transfer" -> SpatialMaterials.Transfer
            "Dependency", "Memory" -> SpatialMaterials.Solid
            "Attacked", "Burrowed" -> SpatialMaterials.Membrane
            else -> SpatialMaterials.Tissue
        }
    }

    /** Decorative tissue is sculpted independently of logical dependency and transfer overlays. */
    fun cord(c: SpatialRenderCord) {
        beginCord(c)
        if (c.kind == "Memory") {
            mycelium(c)
            return
        }
        if (c.kind == "Dependency" || c.kind == "Transfer") {
            axon(c)
            return
        }
        if (c.kind == "ConditionalFailure" || c.kind == "ConditionalAny") {
            // Dashed: every other stretch of the strand, in the colour of what it waits for.
            for (i in 0 until c.points.size - 1 step 2) tube(listOf(c.points[i], c.points[i + 1]), c.width * 1.15f, cordTint(c.kind), 6)
            return
        }
        if (c.kind == "Attacked") {
            // Inflamed: thicker, uneven where it has been bitten.
            tube(c.points,c.width*2.4f,cordTint(c.kind),10) { u -> 1f+.35f*sin(pi*u*5f)*sin(pi*u) }
            return
        }
        if (c.kind == "Burrowed") {
            // Swollen where the Antagonist lies inside it.
            tube(c.points,c.width*2.6f,cordTint(c.kind),12) { u -> 1f+1.1f*sin(pi*u)*sin(pi*u) }
            return
        }
        val phase = (c.points.firstOrNull()?.let { it.x*2f+it.z*3f } ?: 0f)
        tube(c.points,c.width*2.1f,cordTint(c.kind),9) { spatialNeuriteProfile(it,phase) }
        if (c.points.size < 3) return
        for (strand in 0..1) {
            val path = c.points.mapIndexed { i,p ->
                val t = i.toFloat()/c.points.lastIndex
                val envelope = sin(pi*t)*c.width*.65f
                p+SpatialPoint(cos(t*19f+phase+strand*pi),sin(t*19f+phase+strand*pi),0f)*envelope
            }
            tube(path,c.width*.18f,if (strand==0) rgb(.72f,.22f,.09f) else rgb(.22f,.36f,.88f),5) { spatialNeuriteProfile(it,phase) }
        }
    }

    private fun direction(rng: Random): SpatialPoint {
        val y = rng.nextFloat()*2f-1f
        val angle = rng.nextFloat()*2f*pi
        val radial = sqrt((1f-y*y).coerceAtLeast(0f))
        return SpatialPoint(cos(angle)*radial,y,sin(angle)*radial)
    }

    private fun mix(a: SpatialPoint, b: SpatialPoint, t: Float) = a + (b - a) * t.coerceIn(0f, 1f)
    private fun ease(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    /** Three crossed rings about the origin, in the selection yellow; a mover sets them on the selected creature. */
    private fun marker(b: SpatialRenderBody) {
        val r = b.radius
        val yellow = rgb(.94f,.83f,.16f)
        for (axis in 0..2) {
            val ring = List(33) { i ->
                val a = 2f * pi * i / 32f
                when (axis) {
                    0 -> SpatialPoint(cos(a) * r, sin(a) * r, 0f)
                    1 -> SpatialPoint(cos(a) * r, 0f, sin(a) * r)
                    else -> SpatialPoint(0f, cos(a) * r, sin(a) * r)
                }
            }
            tube(ring, .022f, yellow, 5, SpatialMaterials.Organelle)
        }
    }

    /**
     * The queen, after the keeper's workspace mockups: not a body but a small luminous starburst where the links converge. A hot white-orange
     * core, and rays of added light that curve out from it, orange at the root and pink then violet at the tips, with a fine hair of
     * filaments between them and a few lit beads on the rays. Nothing is wrapped round it.
     */
    private fun queen(b: SpatialRenderBody) {
        val r = b.radius; val c = b.position
        val rng = Random(b.seed)
        // A warm bias keeps the starburst golden against the teal water.
        val gold = rgb(1.16f, .48f, .018f)
        val hot = gold * .65f
        val dim = gold * .24f
        val violet = rgb(.42f, .105f, .88f)
        val orchid = rgb(.65f, .13f, .77f)
        sphere(c, r * .42f, rgb(1.08f, .58f, .12f), b.seed, "Eye", 14, SpatialMaterials.QueenCore)
        val rays = 52
        glassly {
            sphere(c, r * 4.8f, gold, b.seed, "Eye", 20, SpatialMaterials.QueenHalo)
            // Short petals fade in away from the center, where several of them overlap.
            repeat(16) {
                val d = direction(rng)
                val side = d.cross(if (abs(d.y) > .9f) SpatialPoint(1f, 0f, 0f) else SpatialPoint(0f, 1f, 0f)).unit()
                val path = (0..6).map { k -> val t = k / 6f; c + d * (r * .2f + r * 1.0f * t) + side * (r * .25f * t * sin(it + t * 3f)) }
                tube(path, r * .105f, hot, 6, SpatialMaterials.Membrane, { t -> mix(dim, hot, ease(0f, .8f, t)) }) { t -> 1f - .85f * t }
            }
            repeat(rays) { i ->
                val d = direction(rng)
                val side = d.cross(if (abs(d.y) > .9f) SpatialPoint(1f, 0f, 0f) else SpatialPoint(0f, 1f, 0f)).unit()
                val reach = r * (1.1f + 2.1f * rng.nextFloat() * rng.nextFloat() + (if (i % 9 == 0) 1.2f else 0f))
                val curl = (rng.nextFloat() - .5f) * 1.4f; val phase = rng.nextFloat() * 2f * pi
                val path = (0..12).map { k ->
                    val t = k / 12f
                    c + d * (r * .22f + reach * t) + side * (reach * curl * .3f * t * sin(phase + t * 3f)) + SpatialPoint(0f, -reach * .08f * t * t, 0f)
                }
                val tail = if (i % 3 == 0) violet else orchid
                tube(path, r * (.045f + .038f * rng.nextFloat()), hot, 5, SpatialMaterials.QueenRay,
                    { t -> mix(mix(dim, hot, ease(.08f, .38f, t)), tail, ease(.34f, .92f, t)) }) { t -> 1f - .85f * t }
            }
        }
        // Fine hairs between the rays, and a few lit beads strung on some of them.
        repeat(46) {
            val d = direction(rng)
            val reach = r * (.8f + 1.3f * rng.nextFloat())
            val bend = direction(rng) * (reach * .25f)
            val path = (0..7).map { k -> val t = k / 7f; c + d * (r * .25f + reach * t) + bend * (t * t) }
            val rootTint = mix(hot, dim, rng.nextFloat())
            tube(path, r * .012f, rootTint, 3, SpatialMaterials.Hair,
                { t -> mix(rootTint, violet, ease(.40f, 1f, t)) }) { t -> 1f - .85f * t }
        }
        repeat(9) {
            val d = direction(rng)
            sphere(c + d * (r * (.55f + .9f * rng.nextFloat())), r * .06f, dim, b.seed + it, "Eye", 7, SpatialMaterials.Organelle)
        }
    }

    /** A single small, wet, glowing spore: a bead of light with a faint halo. Drawn only while it is flying or being pulled from. */
    private fun sporeBead(b: SpatialRenderBody, color: SpatialPoint) {
        sphere(b.position, b.radius, color, b.seed, "Eye", 9, SpatialMaterials.Organelle)
        glassly { sphere(b.position, b.radius * 2.4f, color * .35f, b.seed + 1, "Eye", 8, SpatialMaterials.Membrane) }
    }

    /** A six-legged gummy memory clerk with a soft belly, a blunt muzzle and neon-orange fuzz. */
    private fun tardigrade(b: SpatialRenderBody) {
        val r = b.radius
        val c = b.position
        val rng = Random(b.seed)
        val gel = rgb(.025f, .95f, .83f)
        val face = rgb(.018f, 1.03f, .93f)
        val paw = rgb(1.22f, .025f, .49f)
        fun at(x: Float, y: Float, z: Float) = c + SpatialPoint(x, y, z) * r
        fun gummy(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, tint: SpatialPoint, detail: Int = 16) {
            sphere(at(x, y, z), r, tint, b.seed, TARDIGRADE_FORM, detail, SpatialMaterials.ClerkGel,
                stretch = SpatialPoint(sx, sy, sz))
        }

        val back = SpatialPoint(-.46f, .03f, 0f)
        val neck = SpatialPoint(.79f, .23f, 0f)
        val head = SpatialPoint(1.45f, .18f, 0f)
        val backShape = SpatialPoint(1.66f, 1.10f, 1.03f)
        val neckShape = SpatialPoint(.87f, .89f, .87f)
        val headShape = SpatialPoint(.67f, .60f, .62f)
        gummy(back.x, back.y, back.z, backShape.x, backShape.y, backShape.z, gel, 22)
        gummy(neck.x, neck.y, neck.z, neckShape.x, neckShape.y, neckShape.z, gel, 20)
        gummy(head.x, head.y, head.z, headShape.x, headShape.y, headShape.z, face, 20)
        gummy(1.93f, .04f, 0f, .34f, .29f, .40f, face, 16)
        for (side in listOf(-1f, 1f)) {
            for (x in listOf(-1.34f, -.28f, .83f)) {
                val shoulder = at(x, -.43f, side * .60f)
                val ankle = at(x + .13f, -1.13f, side * .91f)
                val leg = List(9) { i ->
                    val t = i / 8f
                    mix(shoulder, ankle, t) + SpatialPoint(-.13f, 0f, side * .10f) * (r * sin(pi * t))
                }
                tube(leg, r * .29f, paw, 12, SpatialMaterials.ClerkGel) { t -> 1f - .77f * t }
                for (toe in -1..1) {
                    val root = ankle + SpatialPoint(toe * .047f, .015f, 0f) * r
                    val knuckle = root + SpatialPoint(.035f + toe * .025f, -.083f, side * .055f) * r
                    val tip = knuckle + SpatialPoint(.045f, -.020f, side * .032f) * r
                    tube(listOf(root, knuckle, tip), r * .023f, rgb(1.08f, .48f, .63f), 5, SpatialMaterials.ClerkGel) {
                        1f - .91f * it
                    }
                }
            }
            val eye = at(1.78f, .38f, side * .50f)
            sphere(eye, r * .105f, rgb(.014f, .035f, .069f), b.seed, "Eye", 10, SpatialMaterials.Cornea)
            sphere(eye + SpatialPoint(.04f, .045f, side * .078f) * r, r * .026f,
                rgb(.21f, .85f, 1f), b.seed, "Eye", 6, SpatialMaterials.Catchlight)
        }
        sphere(at(2.25f, .15f, 0f), r * .135f, rgb(.23f, .055f, .15f), b.seed, "Eye", 10, SpatialMaterials.Cornea,
            stretch = SpatialPoint(.72f, .77f, 1.45f))

        // Sample the same ellipsoids as the skin so the coat follows the back, neck and crown.
        fun coat(center: SpatialPoint, shape: SpatialPoint, count: Int, coverage: Float) {
            repeat(count) {
                val longitudinal = (rng.nextFloat() * 2f - 1f) * coverage
                val angle = (rng.nextFloat() - .5f) * 2.65f
                val ring = sqrt(1f - longitudinal * longitudinal)
                val local = SpatialPoint(longitudinal, ring * cos(angle), ring * sin(angle))
                val root = c + (center + SpatialPoint(local.x * shape.x, local.y * shape.y, local.z * shape.z)) * r
                val length = r * (.115f + .19f * rng.nextFloat())
                val tip = root + SpatialPoint(-.22f, cos(angle), sin(angle)) * length
                tube(listOf(root, tip), r * .0085f, warmGlow, 3, SpatialMaterials.EmberFuzz) { 1f - .72f * it }
            }
        }
        coat(back, backShape, 1700, .889f)
        coat(neck, neckShape, 490, .94f)
        coat(head, headShape, 550, .98f)
        // A clerk collecting carries the spores it is fetching: a small glowing bundle on its back.
        if (b.state == ClerkState.Collecting.name) repeat(5) { k ->
            val at = c + SpatialPoint(r * (.4f + .45f * k), r * (1.15f + .22f * (k % 2)), r * .22f * (k - 2))
            sphere(at, r * .2f, rgb(1.1f,.85f,.3f), b.seed + 31 * k, "Eye", 7, SpatialMaterials.Organelle)
        }
    }

    /**
     * What the old hive drew on a creature, as rings in the world: a held output is ringed in white; a fevered Echo wears a dashed warm
     * ring (it has stopped listening); one whose work failed is barred by two crossed dull red rings, and by one thin grey ring once
     * its recovery step has completed. One cut off from its provider wears half a cold blue ring; one that keeps failing and firing
     * again throws out short spikes; one driven by many unreviewed producers wears two close yellow rings; one with no place to run is
     * pressed between two short grey bars; a budget running out is five pale beads of ring; one whose provider is slow or failing wears one uneven ring of dull
     * ember, not dashed as a fevered Echo's is; one whose request was cut to fit has a tuft of grey threads below it that stop short of it; a sleeping hive's queen lies in a low indigo ring. A sick Echo and a creature waiting on the keeper are light, not geometry (`aive_core::lights::build_lights`, once a frame through `NativeLiveSwarm`; tested in Rust).
     */
    private fun marks(b: SpatialRenderBody) {
        val saved = surfaceMaterial
        surfaceMaterial = SpatialMaterials.Solid
        fun circle(radius: Float, tilt: Float, from: Float = 0f, to: Float = 2f * pi) = (0..24).map { i ->
            val a = from + (to - from) * i / 24f
            b.position + SpatialPoint(cos(a) * radius, sin(a) * radius * sin(tilt), sin(a) * radius * cos(tilt))
        }
        if (SPATIAL_MARK_HELD in b.marks) tube(circle(b.radius * 1.35f, .5f), b.radius * .06f, rgb(.95f,.95f,.95f), 6)
        if (SPATIAL_MARK_FEVERED in b.marks) {
            // Eight dashes round the creature, each a short arc.
            for (d in 0 until 8) {
                val start = d * 2f * pi / 8f
                tube(circle(b.radius * 1.5f, 1.1f, start, start + pi / 8f).take(8), b.radius * .065f, rgb(.85f,.46f,.16f), 6)
            }
        }
        if (SPATIAL_MARK_FAILED in b.marks) for (tilt in listOf(.8f, pi - .8f)) tube(circle(b.radius * 1.45f, tilt), b.radius * .07f, rgb(.62f,.05f,.04f), 6)
        if (SPATIAL_MARK_CLEARED in b.marks) tube(circle(b.radius * 1.45f, .8f), b.radius * .03f, rgb(.5f,.47f,.45f), 6)
        if (SPATIAL_MARK_CUT_OFF in b.marks) tube(circle(b.radius * 1.6f, .2f, 0f, pi), b.radius * .06f, rgb(.22f,.42f,.78f), 6)
        if (SPATIAL_MARK_REFIRING in b.marks) for (k in 0 until 10) {
            val a = 2f * pi * k / 10f
            val out = SpatialPoint(cos(a), sin(a) * sin(.35f), sin(a) * cos(.35f))
            tube(listOf(b.position + out * (b.radius * 1.4f), b.position + out * (b.radius * 1.8f)), b.radius * .045f, rgb(1f,.62f,.16f), 5)
        }
        if (SPATIAL_MARK_OVERDRIVEN in b.marks) for (reach in listOf(1.62f, 1.76f)) tube(circle(b.radius * reach, -.6f), b.radius * .035f, rgb(.95f,.84f,.2f), 6)
        if (SPATIAL_MARK_CROWDED in b.marks) for (edge in listOf(-1f, 1f)) {
            val middle = b.position + SpatialPoint(0f, edge * b.radius * 1.3f, 0f)
            val reach = SpatialPoint(b.radius * .8f, 0f, 0f)
            tube(listOf(middle + reach * -1f, middle + reach), b.radius * .07f, rgb(.55f,.56f,.58f), 6)
        }
        if (SPATIAL_MARK_LOW_BUDGET in b.marks) for (k in 0 until 5) {
            val start = k * 2f * pi / 5f
            tube(circle(b.radius * 1.9f, .05f, start, start + pi / 10f), b.radius * .05f, rgb(.7f,.86f,.95f), 6)
        }
        if (SPATIAL_MARK_SOURCE_FEVER in b.marks) tube((0..48).map { i ->
            val a = 2f * pi * i / 48f
            val reach = b.radius * (2f + .09f * sin(a * 7f))
            b.position + SpatialPoint(cos(a) * reach, sin(a) * reach * sin(-.25f), sin(a) * reach * cos(-.25f))
        }, b.radius * .04f, rgb(.58f,.4f,.33f), 6)
        if (SPATIAL_MARK_OVERFED in b.marks) for (k in -2..2) {
            val a = -pi / 2f + k * .2f
            val out = SpatialPoint(cos(a), sin(a), .12f * k)
            tube(listOf(b.position + out * (b.radius * 1.45f), b.position + out * (b.radius * (1.95f - .06f * k * k))), b.radius * .035f, rgb(.5f,.5f,.52f), 5)
        }
        if (SPATIAL_MARK_ASLEEP in b.marks) tube(circle(b.radius * 2.1f, 0f), b.radius * .05f, rgb(.3f,.27f,.66f), 6)
        surfaceMaterial = saved
    }

    /** [sporeBead] by the native core where there is one, else here. */
    private fun sporeBeadOf(b: SpatialRenderBody, color: SpatialPoint) {
        if (!buildSporeBeadNative(b, color, chunks, glassChunks)) sporeBead(b, color)
    }

    private fun sporeBeadTint(form: String): SpatialPoint = if (form == RELEASED_SPORE_FORM) rgb(1.1f,.8f,.3f) else rgb(.3f,.55f,1.3f)

    /** A queen, a clerk, the selection marker or a spore bead by the Kotlin builder: the oracle the native ones are held to (`RustFixtureTest`). */
    internal fun organismInKotlin(b: SpatialRenderBody) {
        opticalAnchor = b.position
        opticalMultiplier = spatialBlurScale(b.blurScale)
        when (b.form) {
            SpatialForm.Nucleus.name -> queen(b)
            TARDIGRADE_FORM -> { surfaceMaterial = SpatialMaterials.Membrane; tardigrade(b) }
            SELECTION_MARKER_FORM -> marker(b)
            RELEASED_SPORE_FORM, BLUE_BEAD_FORM -> sporeBead(b, sporeBeadTint(b.form))
            else -> error("no Kotlin builder of ${b.form}")
        }
    }

    fun organism(b: SpatialRenderBody) {
        opticalAnchor = b.position
        opticalMultiplier = spatialBlurScale(b.blurScale)
        if (b.form == "Antagonist") {
            surfaceMaterial = SpatialMaterials.Membrane
            buildAntagonistNative(b, keepEvery, chunks)
            return
        }
        if (b.form == TARDIGRADE_FORM) {
            surfaceMaterial = SpatialMaterials.Membrane
            if (!buildTardigradeNative(b, b.state == ClerkState.Collecting.name, keepEvery, chunks)) tardigrade(b)
            return
        }
        if (b.form == SELECTION_MARKER_FORM) {
            if (!buildMarkerNative(b, keepEvery, chunks)) marker(b)
            return
        }
        if (b.form == RELEASED_SPORE_FORM || b.form == BLUE_BEAD_FORM) { sporeBeadOf(b, sporeBeadTint(b.form)); return }
        if (b.marks.isNotEmpty()) marks(b)
        if (b.form == "Nucleus") {
            if (!buildQueenNative(b, keepEvery, chunks, glassChunks)) queen(b)
            return
        }
        val c = b.position; val color = bodyTint(b); val r = b.radius
        val organic = b.form in listOf("Nucleus","Creature","ProgrammaticNeuron")
        surfaceMaterial = when {
            organic -> SpatialMaterials.Membrane
            b.form == "Spore" -> SpatialMaterials.Spore
            b.form == "Egg" -> SpatialMaterials.Membrane
            else -> SpatialMaterials.Solid
        }
        if (organic && b.form != "Nucleus") {
            buildAgentNative(b, quality == SpatialQuality.Cinematic, keepEvery, chunks, glassChunks)
            return
        }
        if(!organic) {
            // A spore is not drawn: the mycelium is a cloud of faint strands (see [mycelium]); only a spore being collected is seen, on its clerk.
            if(b.form=="Spore") return
            sphere(c,r,color,b.seed,b.form,18)
            return
        }
    }

}

/** OpenGL ES 3 / WebGL2 share the same projection and material shaders. */
internal const val SPATIAL_VERTEX_SHADER = """#version 300 es
precision highp float;
in vec3 p; in vec3 n; in vec3 c; in vec4 optical; in vec3 material;
// An instance's place (xyz) and size (w): a shape built once at the origin and drawn at many places. Everything not instanced leaves this
// attribute disabled, so it keeps the default (0,0,0,1) and the vertex is where it was built.
in vec4 iPlace;
// A tube segment (segmentMode 1): the near ring's centre and radius, right and up, then the far ring's. A vertex of its prism template is
// (0 or 1 for the near or far ring, cos a, sin a) and goes where `centre + (right * cos a + up * sin a) * radius` puts it, with that direction as its normal.
in vec4 iSeg0; in vec4 iSeg1; in vec4 iSeg2; in vec4 iSeg3; in vec4 iSeg4; in vec4 iSeg5;
uniform float segmentMode;
uniform vec3 eye,forward,right,up;
uniform vec3 offset;
uniform float aspect,motionPhase,tanHalf;
out vec3 normal,color,world,rest,materialResponse,anchorRest;
${SPATIAL_MOTION_GLSL}
void main(){
    vec3 pw=p*iPlace.w+iPlace.xyz;
    vec3 aw=optical.xyz*iPlace.w+iPlace.xyz;
    vec3 nrm=n;
    if(segmentMode>.5){
        bool farRing=p.x>.5;
        vec4 c0=farRing?iSeg3:iSeg0; vec3 r0=farRing?iSeg4.xyz:iSeg1.xyz; vec3 u0=farRing?iSeg5.xyz:iSeg2.xyz;
        nrm=r0*p.y+u0*p.z;
        pw=c0.xyz+nrm*c0.w;
        aw=pw;
    }
    vec3 moved=deformSpatial(pw,motionPhase)+offset;
    // Hair tips lag the body's sway: nothing at the root, most at the tip, in a rhythm of their own.
    if(motionPhase!=0.&&abs(material.x-${SPATIAL_HAIR_ROUGHNESS})<.002){
        float w=clamp((length(pw-aw)-.45)*.9,0.,1.);w*=w;
        moved+=vec3(sin(motionPhase*9.+pw.y*3.),cos(motionPhase*7.+pw.x*3.),sin(motionPhase*8.+pw.z*3.))*.06*w;
    }
    vec3 d=moved-eye; float z=dot(d,forward);
    gl_Position=vec4(dot(d,right)/(tanHalf*aspect),dot(d,up)/tanHalf,1.0002*z-.20002,z);
    normal=nrm; color=c; world=moved; rest=pw; materialResponse=material; anchorRest=aw;
}"""

internal const val SPATIAL_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec3 normal,color,world,rest,materialResponse,anchorRest;
uniform vec4 highlight;
// The vertex shader's own: where a mover (built at the origin) stands; zero for the world.
uniform vec3 offset;
uniform vec3 eye;
uniform float glassGain;
uniform float motionPhase;
uniform int lightCount;
uniform vec4 lightPosition[${MAX_SPATIAL_LIGHTS}];
uniform vec4 lightColor[${MAX_SPATIAL_LIGHTS}];
out vec4 frag;
vec3 fluorescentPigment(float band){
    float index=floor(fract(band)*8.);
    if(index<1.) return vec3(1.,.89,.016);
    if(index<2.) return vec3(1.,.31,.008);
    if(index<3.) return vec3(1.,.024,.048);
    if(index<4.) return vec3(1.,.025,.36);
    if(index<5.) return vec3(.57,.045,1.);
    if(index<6.) return vec3(.030,.24,1.);
    if(index<7.) return vec3(.008,1.,.72);
    return vec3(.31,1.,.020);
}
void main(){
    vec3 n=normalize(normal),v=normalize(eye-world);
    if(abs(materialResponse.x-${QUEEN_HALO_ROUGHNESS})<.002){
        // A diffuse envelope with a smooth edge. Emit once per ray through the shell.
        float facing=dot(n,v);
        if(facing<=0.) discard;
        float haze=pow(facing,3.5)*.38*glassGain;
        frag=vec4(color*haze,1.);
        return;
    }
    bool portraitShell=abs(materialResponse.x-${SAIL_SKIN_ROUGHNESS})<.002||
        abs(materialResponse.x-${FAN_SKIN_ROUGHNESS})<.002;
    if(glassGain>0. && portraitShell && dot(n,v)<=0.) discard;
    float rough=clamp(materialResponse.x,.06,1.);
    float transmission=clamp(materialResponse.y,0.,1.);
    float emission=max(0.,materialResponse.z);
    // Wet patches: a slow field over the rest surface makes some tissue glossier, as the prototype's wetness map does.
    vec3 qw=rest*vec3(5.3,6.1,4.7);
    float wet=.5+.5*sin(qw.x+1.3*sin(qw.y+qw.z))*sin(qw.z*.8+1.1*sin(qw.x));
    rough=clamp(rough*(1.-.38*wet*transmission),.06,1.);
    // Fine membrane relief remains anchored to the undeformed geometry, rather than swimming
    // through the material as the creature sways. Derivatives are not needed for the pattern.
    vec3 q=rest*vec3(38.,47.,43.);
    float grain=sin(q.x+1.7*sin(q.y))*sin(q.z+.8*sin(q.x));
    vec3 bump=vec3(cos(q.x+1.7*sin(q.y)),cos(q.y+q.z*.7),cos(q.z+.8*sin(q.x)));
    n=normalize(n+(bump-n*dot(bump,n))*.055*transmission);
    // The prototype's rig: a sky and ground hemisphere, and three coloured lights (cyan from the upper front left,
    // ember from below right, violet from behind), so the creatures are lit in teal, coral and violet.
    vec3 l1=normalize(vec3(-5.,5.,7.)),l2=normalize(vec3(4.,-3.,2.)),l3=normalize(vec3(0.,4.,-7.));
    vec3 key=l1,fill=l3;
    vec3 under=normalize(vec3(-.28,-1.,.43));
    bool sailSkin=abs(materialResponse.x-${SAIL_SKIN_ROUGHNESS})<.002;
    bool fanSkin=abs(materialResponse.x-${FAN_SKIN_ROUGHNESS})<.002;
    bool portraitSkin=sailSkin||fanSkin;
    bool neuron=abs(materialResponse.x-${NEURON_SKIN_ROUGHNESS})<.002||portraitSkin;
    // The skin's third value is the teal a stalk keeps (skin_material in the Rust core): the amber under-light, which would bury it, is let off by that much.
    float teal=neuron?clamp(materialResponse.z,0.,1.):0.;
    float amberLet=1.-.94*teal;
    float underside=pow(max(0.,dot(n,under)),1.8)*amberLet;
    vec3 amberLight=vec3(1.,.25,.028);
    float ndv=max(.001,abs(dot(n,v)));
    float rim=pow(1.-ndv,2.4);
    float fresnel=.035+.965*pow(1.-ndv,5.);
    vec3 ambient=mix(vec3(.388,.196,.282),vec3(.608,.863,.859),.5+.5*n.y)*.40;
    vec3 direct=vec3(.329,.843,.925)*1.9*max(0.,dot(n,l1))+vec3(1.,.58,.42)*1.35*max(0.,dot(n,l2))+vec3(.51,.58,1.)*2.6*max(0.,dot(n,l3));
    direct+=amberLight*5.4*underside;
    float back=max(0.,dot(-n,l1))*.6+max(0.,dot(-n,l3))*.4;
    float gloss=mix(185.,16.,rough);
    float spec=pow(max(0.,dot(n,normalize(key+v))),gloss);
    float specFill=pow(max(0.,dot(n,normalize(fill+v))),gloss*.67);
    vec3 pigment=max(vec3(0.),color)*(.94+.06*grain*transmission);
    vec3 lit=pigment*(ambient*.32+direct*.17);
    // Thin tissue transmits more warm light at grazing angles and through backlit surfaces.
    // This approximates subsurface scattering; it does not sample geometry behind the membrane.
    vec3 transmitted=mix(pigment,vec3(1.,.30,.075),.44);
    lit+=transmitted*transmission*(.10+.36*back+.19*rim);
    lit+=vec3(.16,.56,.72)*rim*transmission*.43;
    lit+=vec3(.68,.88,1.)*(spec*1.30+specFill*.44)*(1.-rough*.6);
    lit+=vec3(.17,.43,.57)*fresnel*(1.-rough*.75);
    // Clearcoat: a second, finer normal over wet tissue, a reflection of a small studio-water environment (a sky-to-deep
    // gradient and two soft windows, the stand-in for the prototype's reflection map) and a tight second highlight.
    float coat=transmission*.55;
    vec3 coatBump=vec3(cos(rest.x*13.+rest.y*5.),cos(rest.y*11.+rest.z*7.),cos(rest.z*12.+rest.x*4.));
    vec3 nc=normalize(n+(coatBump-n*dot(coatBump,n))*.035);
    vec3 refl=reflect(-v,nc);
    float skyward=.5+.5*refl.y;
    vec3 env=mix(vec3(.05,.13,.17),vec3(.45,.82,.86),skyward*skyward)
        +vec3(1.,.9,.8)*pow(max(0.,dot(refl,normalize(vec3(-.4,.7,.6)))),24.)*.9
        +vec3(.8,.5,1.)*pow(max(0.,dot(refl,normalize(vec3(.5,.2,-.8)))),30.)*.5;
    lit+=env*(.03+fresnel)*coat*(1.-rough*.5);
    lit+=amberLight*pow(max(0.,dot(nc,normalize(under+v))),gloss)*(.73+coat*1.25)*amberLet;
    lit+=amberLight*underside*transmission*.86;
    lit+=vec3(.78,.93,1.)*pow(max(0.,dot(nc,normalize(l1+v))),190.)*coat*.8;
    // Luminous organs breathe: a slow pulse, each out of step with its neighbours.
    float pulse=1.+.22*sin(motionPhase*6.+rest.x*2.3+rest.z*1.7);
    bool frill=abs(materialResponse.x-${FRILL_ROUGHNESS})<.002;
    bool veil=abs(materialResponse.x-${VEIL_ROUGHNESS})<.002||frill;
    bool clerkGel=abs(materialResponse.x-${CLERK_GEL_ROUGHNESS})<.002;
    bool plumedSkin=abs(materialResponse.x-${PLUMED_SKIN_ROUGHNESS})<.002;
    if(plumedSkin){
        // Broad diffuse light on the matte tissue. The plume and lens keep their own materials.
        lit=pigment*(.69+ambient*.34+direct*.18);
        lit+=vec3(.019,.15,.17)*max(0.,n.y)*.73;
        lit+=amberLight*.095*underside;
    }else if(clerkGel){
        // Rich skin pigments sit under a thin gloss coat. The opaque pass keeps anatomy behind it occluded.
        vec3 local=rest-anchorRest;
        float ripple=sin(local.x*8.+1.7*sin(local.z*6.+local.y*4.));
        float pink=smoothstep(-.28,.57,local.y*1.10+ripple*.27+sin(local.z*7.)*.10);
        vec3 jelly=mix(pigment,vec3(1.27,.015,.54),pink);
        lit=jelly*(.48+ambient*.25+direct*.19+transmission*.22*back);
        lit+=vec3(.38,.68,.75)*(spec*.32+specFill*.21+fresnel*.25);
    }else if(neuron||veil){
        // Vary optical thickness across folds. A grazing view moves the same patch through different hues.
        float thickness=.55+.21*sin(qw.x*.71+qw.z*.65+1.4*sin(qw.y*.64));
        float angle=acos(clamp(ndv,0.,1.));
        float phase=8.4*thickness-5.6*angle+1.3*refl.y;
        vec3 film=.5+.5*cos(phase+vec3(0.,4.18879,2.09440));
        film=pow(film,vec3(2.7));
        float folds=pow(.5+.5*sin(qw.y*1.25+qw.z*.73+1.9*sin(qw.x*.62)),4.);
        float sheen=(.065+.64*rim+.58*specFill+.19*folds)*transmission;
        vec3 saturated=pow(pigment/max(.16,max(pigment.r,max(pigment.g,pigment.b))),vec3(1.35));
        lit=mix(lit,lit*saturated,.27)+film*sheen*(veil?2.55:1.98);
        lit+=vec3(.73,.93,1.)*pow(max(0.,dot(nc,normalize(l1+v))),105.)*.78;
        if(frill){
            // Keep colored tissue visible through the shiny interference film.
            float stripe=.5+.5*sin(qw.x*11.+qw.y*14.+2.8*sin(qw.z*8.));
            lit=lit*.41+pigment*(.85+.45*stripe)+film*(.04+.13*rim);
        }
        if(neuron){
            // Opaque, fluorescent markings follow the resting surface, interrupting its glossy film in small clusters.
            vec3 local=rest-anchorRest;
            float pigmentPatch=sin(local.x*6.+1.2*cos(local.y*5.2))*cos(local.z*6.8-local.y*4.1);
            float veins=abs(sin(local.y*45.+local.z*18.+2.6*sin(local.x*20.+local.z*9.)));
            float flecks=pow(max(0.,cos(local.x*25.)*sin(local.y*29.)*cos(local.z*22.)),5.);
            float clusterMask=smoothstep(.23,.59,pigmentPatch);
            float mask=clusterMask*max(1.-smoothstep(.15,.35,veins),smoothstep(.31,.65,flecks));
            vec3 accent=fluorescentPigment(.41+dot(local,vec3(.54,.35,.29))+dot(anchorRest,vec3(.021,.037,.19)));
            // A broad orange source below wraps onto the sides of the belly as well as the downward faces.
            float lowerSide=smoothstep(.08,.88,-local.y)*amberLet;
            float wash=smoothstep(-.22,.38,-n.y+.44*lowerSide)*amberLet;
            float relief=clamp(dot(lit,vec3(.299,.587,.114)),0.,.85);
            float glint=pow(max(0.,dot(nc,normalize(under+v))),70.)*amberLet;
            float orangeIntensity=.68+.55*underside+.24*lowerSide+.78*relief;
            vec3 orangeWash=vec3(1.,.285,.014)*orangeIntensity+vec3(.71,.36,.08)*glint;
            // Use the actual angle to the light across the belly. The coverage mask alone saturates too early.
            float exposure=clamp(underside*.84+relief*.23+glint*.43,0.,1.);
            vec3 ember=vec3(.41,.037,.016)*(.69+.43*relief);
            vec3 orange=vec3(1.13,.175,.012)*(.68+.42*relief);
            vec3 warm=mix(ember,orange,smoothstep(.03,.59,exposure));
            warm=mix(warm,orangeWash,smoothstep(.53,.89,exposure));
            // Red bounce carries into the neighboring shadow at the edge of the direct wash.
            float reflected=smoothstep(-.14,.05,-n.y+.44*lowerSide)*(1.-wash)*amberLet;
            vec3 shadow=mix(lit,lit*.35+ember*.48,reflected*.82);
            lit=mix(shadow,warm+lit*.13,wash);
            lit=mix(lit,accent*(1.23+.22*pulse+.22*underside),mask*.93*(1.-.73*wash));
            // A stalk's top is lit teal, as its belly is lit orange: its own pigment, brought up to a glow, over the film and the sheen.
            vec3 tealWash=pow(pigment/max(.16,max(pigment.r,max(pigment.g,pigment.b))),vec3(1.7))*(.5+.34*relief);
            if(portraitSkin){
                vec3 aqua=vec3(.038,.69,.72);
                vec3 blue=mix(vec3(.069,.24,.95),vec3(.055,.76,.98),.5+.46*sin(local.x*4.1+local.z*3.));
                vec3 crown=sailSkin?aqua:blue;
                float coolMask=(1.-wash)*smoothstep(-.90,.23,local.y+.46*n.y)*(1.-teal);
                float caustic=pow(.5+.5*sin(local.x*15.+local.z*12.+2.1*sin(local.y*16.)),5.);
                lit=mix(lit,lit*.53+crown*(.64+.43*max(0.,n.y)+.28*caustic),coolMask*.91);
                // The thicker skin carries the same interference colors as the membranes it grows into.
                vec3 filmColor=mix(pigment,film,.57);
                float wetFold=(.10+.42*rim+.25*caustic)*(.62+.38*specFill);
                lit+=filmColor*wetFold*(1.-teal)*(.8+.32*coolMask);
            }
            lit=mix(lit,tealWash+lit*.06,teal*.88);
        }
    }else if(abs(materialResponse.x-${SPATIAL_HAIR_ROUGHNESS})<.002 && emission>.8){
        // Strong color on the opaque filaments survives small pixel coverage and exposure.
        vec3 neon=pow(pigment/max(.06,max(pigment.r,max(pigment.g,pigment.b))),vec3(1.45));
        // Adjacent filaments brighten together and leave the darker parts of the arbor visible.
        vec3 local=rest-anchorRest;
        float cluster=smoothstep(.16,.68,sin(local.x*4.8+sin(local.y*4.1))*cos(local.z*4.6-local.y*2.8));
        if(emission>1.){
            lit=lit*.18+neon*emission*1.6*pulse;
        }else{
            vec3 accent=fluorescentPigment(.72+dot(local,vec3(.31,.23,.28))+dot(anchorRest,vec3(.021,.037,.19)));
            neon=mix(neon,accent,cluster*.79);
            lit=lit*.10+neon*emission*mix(.87,2.68,cluster)*pulse;
        }
    }else{
        lit+=pigment*emission*pulse;
    }
    // The run's own signals (SpatialLights.kt): soft additive lights near a point, none when the count is zero.
    for(int i=0;i<lightCount;i++){
        float reach=length(world-lightPosition[i].xyz)/max(lightPosition[i].w,.001);
        lit+=lightColor[i].rgb*exp(-reach*reach*2.4);
    }
    // The selected creature is highlighted, not the rest dimmed: brighter, with a warm rim.
    float picked=highlight.w*step(length(anchorRest+offset-highlight.xyz),.02);
    lit+=picked*(lit*.45+vec3(1.,.86,.4)*rim*.55+pigment*.12);
    lit=lit/(vec3(1.)+lit*.45);
    // Exponential-squared fog toward the prototype's teal haze (#103b45), so the far side of the colony sinks into the water.
    float fog=exp(-pow(length(eye-world)*.028,2.));
    // Translucent geometry (glassGain > 0) is added to what is behind it, faded by the same fog; the rest replaces it.
    // The pigmented shell adds wet color and reflections over the denser interior.
    float shellGain=portraitShell?mix(.81,1.13,rim):1.;
    vec3 shown=glassGain>0.?lit*fog*glassGain*shellGain:mix(vec3(.041,.145,.175),lit,fog);
    // The sky dome (roughness .97): the water's far haze from the view direction, not lit and not fogged.
    if(abs(materialResponse.x-.97)<.002){
        vec3 dir=normalize(world-eye);
        float low=smoothstep(.2,-.8,dir.y);
        float blotch=.5+.5*sin(dir.x*3.1+dir.y*2.3)*sin(dir.z*2.7-dir.x*1.9);
        vec3 teal=vec3(.043,.188,.220),violet=vec3(.17,.085,.24),pink=vec3(.24,.10,.15);
        shown=mix(teal,mix(violet,pink,blotch*.6),low*(.55+.35*blotch));
    }
    // Translucent strands do not write depth, so the lens below would take their blur from the water far behind them: the memory network, which the
    // camera focuses on, would be gathered into nothing. Its pixels carry a mark in alpha that says "in focus" (see SPATIAL_OPTICS_FRAGMENT_SHADER).
    float mark=(glassGain>0.&&abs(materialResponse.x-${SPATIAL_MYCELIUM_ROUGHNESS})<.002)?${SPATIAL_GLASS_SHARP_MARK}:1.;
    frag=vec4(shown,mark);
}"""


/**
 * Floats appended without ever copying what is already there. The world's vertices were kept in one array that grew by half each time it filled,
 * and every growth copied it (a 40 MB world was written about three times over, and the copy wanted the old and the new array at once, a 48 MB
 * block, which a phone's heap did not always have). Here they go into chunks that start small, double up to [MAX_CHUNK_FLOATS] (4 MB) and stay
 * that size, so nothing is copied until the one copy out, and no block asked of the heap is larger than four megabytes. Every chunk holds a whole number
 * of vertices ([SPATIAL_VERTEX_FLOATS] divides each size).
 */
internal class FloatChunks {
    private val parts = ArrayList<WorldSegment>()
    private var current = FloatArray(0)
    private var used = 0
    private var nextSize = FIRST_CHUNK_FLOATS

    /** How many floats have been reserved or leased. */
    var size = 0
        private set

    /** The chunk the last [reserve]d floats are in. */
    val array: FloatArray get() = current

    /** Makes room for [count] floats (at most [FIRST_CHUNK_FLOATS]) and returns where they start in [array]. */
    fun reserve(count: Int): Int {
        if (used + count > current.size) {
            close()
            current = FloatArray(nextSize)
            nextSize = minOf(nextSize * 2, MAX_CHUNK_FLOATS)
            used = 0
        }
        val at = used
        used += count
        size += count
        return at
    }

    /** Appends [segment] (whole vertices, built elsewhere: the native core's, not copied) after everything so far. */
    fun lease(segment: WorldSegment) {
        close()
        parts += segment
        size += segment.floats
    }

    /** Ends the heap chunk being filled, so what follows goes after it. */
    private fun close() {
        if (used > 0) parts += HeapSegment(current, used)
        current = FloatArray(0)
        used = 0
    }

    /** Every part, in order. */
    fun segments(): List<WorldSegment> { close(); return parts.toList() }

    /** Writes every float, in order, into [out] from [at]. */
    fun copyInto(out: FloatArray, at: Int) {
        close()
        var to = at
        for (part in parts) { part.copyTo(out, to); to += part.floats }
    }

    /** Frees the native memory leased into it; nothing may read it after. */
    fun release() { parts.forEach { it.release() } }

    companion object {
        const val FIRST_CHUNK_FLOATS = 4_096
        const val MAX_CHUNK_FLOATS = 1_048_576
    }
}

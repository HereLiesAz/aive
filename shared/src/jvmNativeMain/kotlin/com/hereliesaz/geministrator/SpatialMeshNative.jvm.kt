package com.hereliesaz.geministrator

import java.nio.ByteBuffer
import java.nio.ByteOrder
import com.sun.jna.Pointer
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.MeshChunks
import uniffi.aive_ffi.buildAgentMesh
import uniffi.aive_ffi.buildAntagonistMesh
import uniffi.aive_ffi.MyceliumInstances
import uniffi.aive_ffi.buildMarkerMesh
import uniffi.aive_ffi.buildMycelium
import uniffi.aive_ffi.buildMyceliumBetween
import uniffi.aive_ffi.buildQueenMesh
import uniffi.aive_ffi.buildSporeBeadMesh
import uniffi.aive_ffi.buildSubstrateBokeh
import uniffi.aive_ffi.buildSubstrateDeepLayout
import uniffi.aive_ffi.buildSubstrateLayout
import uniffi.aive_ffi.buildTissueCordsMesh
import uniffi.aive_ffi.buildTardigradeMesh
import uniffi.aive_ffi.buildVeinsMesh
import uniffi.aive_ffi.growVeins
import uniffi.aive_ffi.PointRecord
import uniffi.aive_ffi.VeinBodyRecord
import uniffi.aive_ffi.VeinSourceRecord
import uniffi.aive_ffi.VesselPart
import uniffi.aive_ffi.VesselTone

internal actual fun buildMyceliumNative(
    cords: List<SpatialRenderCord>,
    keepEvery: Int,
    cinematic: Boolean,
    sink: (SpatialMycelium) -> Unit,
) {
    // Nothing to build: the boundary is not crossed.
    if (cords.isEmpty()) return
    NativeCore.require()
    // The strands in the order they were given: a run of strands between two spores is one batch (the native core makes their points), a run of
    // strands with points of their own is another.
    var from = 0
    while (from < cords.size) {
        val between = cords[from].hypha != null
        var to = from
        while (to < cords.size && (cords[to].hypha != null) == between) to++
        val run = cords.subList(from, to)
        val made = try {
            if (between) madeBetween(run, keepEvery, cinematic) else madeOfPoints(run, keepEvery, cinematic)
        } catch (refused: FfiException) {
            // The library loaded but refused a batch this code built: a mismatch between the two, named for the keeper like a library that did not load.
            throw NativeCoreUnavailable("the library 'aive_ffi' refused the world's mesh batch (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
        }
        try {
            sink(SpatialMycelium(floatsOf(made.tubeBytes()), floatsOf(made.tuftBytes()), floatsOf(made.beadBytes())))
        } finally {
            made.destroy()
        }
        from = to
    }
}

private fun floatsOf(bytes: ByteArray): FloatArray =
    FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

/** One batch in: every strand's points flat (x, y, z), and how many each has and its width. */
private fun madeOfPoints(cords: List<SpatialRenderCord>, keepEvery: Int, cinematic: Boolean): MyceliumInstances {
    val points = ArrayList<Float>(cords.sumOf { it.points.size } * 3)
    val counts = ArrayList<UInt>(cords.size)
    val widths = ArrayList<Float>(cords.size)
    for (cord in cords) {
        val strand = cord.points
        for (p in strand) { points.add(p.x); points.add(p.y); points.add(p.z) }
        counts.add(strand.size.toUInt())
        widths.add(cord.width)
    }
    return buildMycelium(points, counts, widths, cinematic, keepEvery.toUInt())
}

/** One batch in: every strand's two ends and the seed of its wave (the points are made in Rust) and its width. */
private fun madeBetween(cords: List<SpatialRenderCord>, keepEvery: Int, cinematic: Boolean): MyceliumInstances {
    val ends = ArrayList<Float>(cords.size * 6)
    val seeds = ArrayList<Int>(cords.size)
    val widths = ArrayList<Float>(cords.size)
    for (cord in cords) {
        val hypha = requireNotNull(cord.hypha)
        ends.add(hypha.from.x); ends.add(hypha.from.y); ends.add(hypha.from.z)
        ends.add(hypha.to.x); ends.add(hypha.to.y); ends.add(hypha.to.z)
        seeds.add(hypha.seed)
        widths.add(cord.width)
    }
    return buildMyceliumBetween(ends, seeds, widths, cinematic, keepEvery.toUInt())
}

internal actual fun buildAntagonistNative(body: SpatialRenderBody, keepEvery: Int, sink: FloatChunks) {
    NativeCore.require()
    val mesh = try {
        buildAntagonistMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the Antagonist (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink)
}

internal actual fun buildTardigradeNative(body: SpatialRenderBody, collecting: Boolean, keepEvery: Int, sink: FloatChunks) {
    NativeCore.require()
    val mesh = try {
        buildTardigradeMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, collecting, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the memory clerk (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink)
}

internal actual fun buildQueenNative(body: SpatialRenderBody, keepEvery: Int, opaque: FloatChunks, glass: FloatChunks) {
    NativeCore.require()
    val layers = try {
        buildQueenMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the queen (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(layers.opaque, opaque)
    drain(layers.glass, glass)
}

internal actual fun buildAgentNative(body: SpatialRenderBody, cinematic: Boolean, keepEvery: Int, opaque: FloatChunks, glass: FloatChunks) {
    NativeCore.require()
    val genome = body.genome
    val layers = try {
        buildAgentMesh(
            body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale,
            genome != null, genome?.bodySeed ?: 0, genome?.arborSeed ?: 0, genome?.tailSeed ?: 0,
            genome?.pigment?.ordinal ?: 0, genome?.accent?.ordinal ?: -1, cinematic, keepEvery.toUInt(),
        )
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused an agent (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(layers.opaque, opaque)
    drain(layers.glass, glass)
}

internal actual fun buildMarkerNative(body: SpatialRenderBody, keepEvery: Int, sink: FloatChunks) {
    NativeCore.require()
    val mesh = try {
        buildMarkerMesh(body.position.x, body.position.y, body.position.z, body.radius, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the selection marker (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink)
}

internal actual fun buildSporeBeadNative(body: SpatialRenderBody, color: SpatialPoint, opaque: FloatChunks, glass: FloatChunks) {
    NativeCore.require()
    val layers = buildSporeBeadMesh(body.position.x, body.position.y, body.position.z, body.radius, body.blurScale, color.x, color.y, color.z)
    drain(layers.opaque, opaque)
    drain(layers.glass, glass)
}

internal actual fun buildTissueCordsNative(cords: List<SpatialRenderCord>, keepEvery: Int, sink: FloatChunks) {
    NativeCore.require()
    val points = ArrayList<Float>(cords.sumOf { it.points.size } * 3)
    val counts = ArrayList<UInt>(cords.size)
    val widths = ArrayList<Float>(cords.size)
    val blurs = ArrayList<Float>(cords.size)
    val kinds = ArrayList<String>(cords.size)
    val tails = ArrayList<Boolean>(cords.size)
    for (cord in cords) {
        for (p in cord.points) { points.add(p.x); points.add(p.y); points.add(p.z) }
        counts.add(cord.points.size.toUInt()); widths.add(cord.width); blurs.add(cord.blurScale); kinds.add(cord.kind); tails.add(cord.startsAtTail)
    }
    val mesh = try {
        buildTissueCordsMesh(points, counts, widths, blurs, kinds, tails, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the world's tissue (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink)
}

internal actual fun substrateLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, sink: (List<SubstrateCell>) -> Unit) {
    NativeCore.require()
    val flat = ArrayList<Float>(exclusions.size * 3)
    for (p in exclusions) { flat.add(p.x); flat.add(p.y); flat.add(p.z) }
    val floats = try {
        buildSubstrateLayout(flat, launchSeed)
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the biosphere's layout (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    // Six floats a cell: id, x, y, z, size, hue (the id and the hue are small whole numbers, exact as floats).
    sink(List(floats.size / 6) { i ->
        val at = i * 6
        SubstrateCell(floats[at].toInt(), SpatialPoint(floats[at + 1], floats[at + 2], floats[at + 3]), floats[at + 4], floats[at + 5].toInt())
    })
}

internal actual fun substrateDeepLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, quality: SpatialQuality, sink: (List<SubstrateCell>) -> Unit) {
    NativeCore.require()
    val flat = ArrayList<Float>(exclusions.size * 3)
    for (p in exclusions) { flat.add(p.x); flat.add(p.y); flat.add(p.z) }
    val floats = try {
        buildSubstrateDeepLayout(flat, launchSeed, quality.ordinal)
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the deep water's layout (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    // Six floats a cell: id, x, y, z, size, hue (the id and the hue are small whole numbers, exact as floats).
    sink(List(floats.size / 6) { i ->
        val at = i * 6
        SubstrateCell(floats[at].toInt(), SpatialPoint(floats[at + 1], floats[at + 2], floats[at + 3]), floats[at + 4], floats[at + 5].toInt())
    })
}

internal actual fun substrateBokehNative(quality: SpatialQuality, launchSeed: Int, sink: (List<SubstrateBokeh>) -> Unit) {
    NativeCore.require()
    val floats = try {
        buildSubstrateBokeh(quality.ordinal, launchSeed)
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the bokeh (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    // Six floats a disc: x, y, z, radius, hue (a small whole number, exact as a float), glow.
    sink(List(floats.size / 6) { i ->
        val at = i * 6
        SubstrateBokeh(SpatialPoint(floats[at], floats[at + 1], floats[at + 2]), floats[at + 3], floats[at + 4].toInt(), floats[at + 5])
    })
}

internal actual fun growVeinsNative(plan: SpatialVeinPlan): List<SpatialVessel> {
    NativeCore.require()
    val grown = growVeins(
        plan.bodies.map { VeinBodyRecord(PointRecord(it.position.x, it.position.y, it.position.z), it.radius) },
        plan.sources.map { source ->
            // A Source's work is the creatures it feeds: more of them, a thicker vein.
            VeinSourceRecord(source.seed, source.slot.toUInt(), source.fed.size.toUInt(), source.fed.map { it.toUInt() })
        },
        plan.seed,
    )
    return grown.map { vessel ->
        SpatialVessel(
            points = List(vessel.points.size / 3) { SpatialPoint(vessel.points[it * 3], vessel.points[it * 3 + 1], vessel.points[it * 3 + 2]) },
            radii = vessel.radii,
            part = when (vessel.part) {
                VesselPart.TRUNK -> SpatialVesselPart.Trunk
                VesselPart.LIMB -> SpatialVesselPart.Limb
                VesselPart.TWIG -> SpatialVesselPart.Twig
                VesselPart.DEEP -> SpatialVesselPart.Deep
            },
            providerId = vessel.source?.let { plan.sources[it.toInt()].providerId },
            parent = vessel.parent?.toInt(),
            parentAt = vessel.parentAt.toInt(),
        )
    }
}

internal actual fun buildVeinsNative(vessels: List<SpatialVessel>, keepEvery: Int, sink: FloatChunks) {
    if (vessels.isEmpty()) return
    NativeCore.require()
    val points = ArrayList<Float>()
    val radii = ArrayList<Float>()
    val counts = ArrayList<UInt>(vessels.size)
    val tones = ArrayList<VesselTone>(vessels.size)
    for (vessel in vessels) {
        for (p in vessel.points) { points.add(p.x); points.add(p.y); points.add(p.z) }
        radii.addAll(vessel.radii)
        counts.add(vessel.points.size.toUInt())
        tones.add(
            when {
                vessel.providerId == null -> VesselTone.DEEP
                vessel.finished -> VesselTone.FINISHED
                else -> VesselTone.LIVE
            },
        )
    }
    val mesh = try {
        buildVeinsMesh(points, radii, counts, tones, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the veins (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink)
}

/**
 * Leases every chunk of [mesh] into [into], copying nothing. A chunk's floats stay where the native core built them ([MeshChunks.chunkAddress]);
 * the builder keeps a [LeasedSegment] of each, which holds [mesh] and so keeps the buffer alive until the segments are released
 * ([FloatChunks.release], when a mesh is read into one array) or the world is no longer held and the library's cleaner frees it. No `destroy` here:
 * the vertices are read later, by the renderer, straight from this memory.
 */
private fun drain(mesh: MeshChunks, into: FloatChunks) {
    for (index in 0 until mesh.chunkCount().toInt()) {
        val count = mesh.chunkFloatCount(index.toUInt()).toInt()
        if (count == 0) continue
        check(count % SPATIAL_VERTEX_FLOATS == 0) { "a native mesh chunk is a whole number of vertices" }
        into.lease(LeasedSegment(mesh, mesh.chunkAddress(index.toUInt()).toLong(), count))
    }
}

/**
 * A run of vertices that lives in native memory at [address], owned by [mesh] (whose buffer is freed when the object is destroyed or collected;
 * this holds it, so it is not freed while the segment is reachable). The renderer wraps it as a direct buffer ([buffer]) and hands that to the GPU
 * API; [release] ends the lease, after which nothing may read it.
 */
internal class LeasedSegment(private val mesh: MeshChunks, private val address: Long, override val floats: Int) : WorldSegment() {
    /** A direct buffer over the native floats (no copy); valid until [release] and while this segment is reachable. */
    fun buffer(): ByteBuffer = Pointer(address).getByteBuffer(0L, floats * 4L).order(ByteOrder.nativeOrder())

    override fun copyTo(out: FloatArray, at: Int) { Pointer(address).read(0L, out, at, floats) }

    override fun release() { mesh.destroy() }
}

/**
 * Hands [world] to a GPU buffer as `write(byteOffset, byteCount, data)` calls, in order from offset 0: a native segment straight from its own
 * memory (a direct buffer, nothing copied), a heap segment through [scratch], a direct buffer of the caller's, a piece at a time.
 * Both GL bindings take the direct buffer and an offset, so Android's `GLES30` and the desktop's `GL` share this.
 * It holds [world]'s lock, the one [SpatialWorldMesh.vertices] takes, so a segment is not freed while it is read.
 */
internal fun uploadWorld(world: SpatialWorldMesh, scratch: java.nio.FloatBuffer, write: (Long, Int, java.nio.Buffer) -> Unit): Unit = synchronized(world) {
    var at = 0L
    for (segment in world.segments) {
        if (segment is LeasedSegment) {
            val data = segment.buffer()
            write(at, data.remaining(), data)
            at += data.remaining()
        } else {
            val heap = segment as HeapSegment
            var from = 0
            while (from < heap.floats) {
                val n = minOf(scratch.capacity(), heap.floats - from)
                scratch.clear(); scratch.put(heap.array, from, n); scratch.flip()
                write(at, n * 4, scratch)
                at += n * 4L
                from += n
            }
        }
    }
}

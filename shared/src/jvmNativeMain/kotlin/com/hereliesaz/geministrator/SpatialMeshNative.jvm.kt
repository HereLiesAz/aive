package com.hereliesaz.geministrator

import java.nio.ByteBuffer
import java.nio.ByteOrder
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

/** The most floats one chunk of the native mesh holds (`CHUNK_FLOATS` in `aive_core::mesh`). */
private const val NATIVE_MESH_CHUNK_FLOATS = 1_048_576

internal actual fun buildMyceliumNative(
    cords: List<SpatialRenderCord>,
    keepEvery: Int,
    cinematic: Boolean,
    sink: (SpatialMycelium) -> Unit,
): Boolean {
    // Nothing to build: the boundary is not crossed.
    if (cords.isEmpty()) return true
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
    return true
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

internal actual fun buildAntagonistNative(body: SpatialRenderBody, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val mesh = try {
        buildAntagonistMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the Antagonist (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink)
    return true
}

internal actual fun buildTardigradeNative(body: SpatialRenderBody, collecting: Boolean, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val mesh = try {
        buildTardigradeMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, collecting, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the memory clerk (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink)
    return true
}

internal actual fun buildQueenNative(body: SpatialRenderBody, keepEvery: Int, opaque: (FloatArray, Int) -> Unit, glass: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val layers = try {
        buildQueenMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the queen (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(layers.opaque, opaque)
    drain(layers.glass, glass)
    return true
}

internal actual fun buildAgentNative(body: SpatialRenderBody, cinematic: Boolean, keepEvery: Int, opaque: (FloatArray, Int) -> Unit, glass: (FloatArray, Int) -> Unit): Boolean {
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
    return true
}

internal actual fun buildMarkerNative(body: SpatialRenderBody, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val mesh = try {
        buildMarkerMesh(body.position.x, body.position.y, body.position.z, body.radius, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the selection marker (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink)
    return true
}

internal actual fun buildSporeBeadNative(body: SpatialRenderBody, color: SpatialPoint, opaque: (FloatArray, Int) -> Unit, glass: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val layers = buildSporeBeadMesh(body.position.x, body.position.y, body.position.z, body.radius, body.blurScale, color.x, color.y, color.z)
    drain(layers.opaque, opaque)
    drain(layers.glass, glass)
    return true
}

internal actual fun buildTissueCordsNative(cords: List<SpatialRenderCord>, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean {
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
    return true
}

internal actual fun substrateLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, sink: (List<SubstrateCell>) -> Unit): Boolean {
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
    return true
}

internal actual fun substrateDeepLayoutNative(exclusions: List<SpatialPoint>, launchSeed: Int, quality: SpatialQuality, sink: (List<SubstrateCell>) -> Unit): Boolean {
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
    return true
}

internal actual fun substrateBokehNative(quality: SpatialQuality, launchSeed: Int, sink: (List<SubstrateBokeh>) -> Unit): Boolean {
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
    return true
}

/** Reads [mesh] a 4 MB chunk at a time into [sink] and frees it: the vertices are never one buffer on the Java heap. */
private fun drain(mesh: MeshChunks, sink: (FloatArray, Int) -> Unit) {
    try {
        // One array for every chunk: the world is held once in the builder, not again here.
        val floats = FloatArray(NATIVE_MESH_CHUNK_FLOATS)
        for (index in 0 until mesh.chunkCount().toInt()) {
            val bytes = mesh.chunkBytes(index.toUInt())
            val count = bytes.size / 4
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats, 0, count)
            sink(floats, count)
        }
    } finally {
        mesh.destroy()
    }
}

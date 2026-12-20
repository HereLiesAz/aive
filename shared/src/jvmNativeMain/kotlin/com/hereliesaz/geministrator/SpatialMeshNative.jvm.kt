package com.hereliesaz.geministrator

import java.nio.ByteBuffer
import java.nio.ByteOrder
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.MeshChunks
import uniffi.aive_ffi.buildAgentMesh
import uniffi.aive_ffi.buildAntagonistMesh
import uniffi.aive_ffi.buildMarkerMesh
import uniffi.aive_ffi.buildMyceliumMesh
import uniffi.aive_ffi.buildMyceliumMeshBetween
import uniffi.aive_ffi.buildQueenMesh
import uniffi.aive_ffi.buildSporeBeadMesh
import uniffi.aive_ffi.buildTardigradeMesh

/** The most floats one chunk of the native mesh holds (`CHUNK_FLOATS` in `aive_core::mesh`). */
private const val NATIVE_MESH_CHUNK_FLOATS = 1_048_576

internal actual fun buildMyceliumNative(
    cords: List<SpatialRenderCord>,
    keepEvery: Int,
    cinematic: Boolean,
    sink: (FloatArray, Int) -> Unit,
    beads: (FloatArray) -> Unit,
): Boolean {
    // Nothing to build: the boundary is not crossed.
    if (cords.isEmpty()) return true
    NativeCore.require()
    // The strands in the order they were given: a run of strands between two spores is one batch (the native core makes their points), a run of
    // strands with points of their own is another, so the vertices come out in the order the Kotlin builder would have built them.
    var from = 0
    while (from < cords.size) {
        val between = cords[from].hypha != null
        var to = from
        while (to < cords.size && (cords[to].hypha != null) == between) to++
        val run = cords.subList(from, to)
        val mesh = try {
            if (between) meshBetween(run, keepEvery, cinematic) else meshOfPoints(run, keepEvery, cinematic)
        } catch (refused: FfiException) {
            // The library loaded but refused a batch this code built: a mismatch between the two, named for the keeper like a library that did not load.
            throw NativeCoreUnavailable("the library 'aive_ffi' refused the world's mesh batch (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
        }
        drain(mesh, sink, beads)
        from = to
    }
    return true
}

/** One batch in: every strand's points flat (x, y, z), and how many each has, its width and its blur. */
private fun meshOfPoints(cords: List<SpatialRenderCord>, keepEvery: Int, cinematic: Boolean): MeshChunks {
    val points = ArrayList<Float>(cords.sumOf { it.points.size } * 3)
    val counts = ArrayList<UInt>(cords.size)
    val widths = ArrayList<Float>(cords.size)
    val blurs = ArrayList<Float>(cords.size)
    for (cord in cords) {
        val strand = cord.points
        for (p in strand) { points.add(p.x); points.add(p.y); points.add(p.z) }
        counts.add(strand.size.toUInt())
        widths.add(cord.width)
        blurs.add(cord.blurScale)
    }
    return buildMyceliumMesh(points, counts, widths, blurs, cinematic, keepEvery.toUInt())
}

/** One batch in: every strand's two ends and the seed of its wave (the points are made in Rust), its width and its blur. */
private fun meshBetween(cords: List<SpatialRenderCord>, keepEvery: Int, cinematic: Boolean): MeshChunks {
    val ends = ArrayList<Float>(cords.size * 6)
    val seeds = ArrayList<Int>(cords.size)
    val widths = ArrayList<Float>(cords.size)
    val blurs = ArrayList<Float>(cords.size)
    for (cord in cords) {
        val hypha = requireNotNull(cord.hypha)
        ends.add(hypha.from.x); ends.add(hypha.from.y); ends.add(hypha.from.z)
        ends.add(hypha.to.x); ends.add(hypha.to.y); ends.add(hypha.to.z)
        seeds.add(hypha.seed)
        widths.add(cord.width)
        blurs.add(cord.blurScale)
    }
    return buildMyceliumMeshBetween(ends, seeds, widths, blurs, cinematic, keepEvery.toUInt())
}

internal actual fun buildAntagonistNative(body: SpatialRenderBody, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val mesh = try {
        buildAntagonistMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the Antagonist (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink) {}
    return true
}

internal actual fun buildTardigradeNative(body: SpatialRenderBody, collecting: Boolean, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val mesh = try {
        buildTardigradeMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, collecting, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the memory clerk (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink) {}
    return true
}

internal actual fun buildQueenNative(body: SpatialRenderBody, keepEvery: Int, opaque: (FloatArray, Int) -> Unit, glass: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val layers = try {
        buildQueenMesh(body.position.x, body.position.y, body.position.z, body.radius, body.seed, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the queen (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(layers.opaque, opaque) {}
    drain(layers.glass, glass) {}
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
    drain(layers.opaque, opaque) {}
    drain(layers.glass, glass) {}
    return true
}

internal actual fun buildMarkerNative(body: SpatialRenderBody, keepEvery: Int, sink: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val mesh = try {
        buildMarkerMesh(body.position.x, body.position.y, body.position.z, body.radius, body.blurScale, keepEvery.toUInt())
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the selection marker (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    drain(mesh, sink) {}
    return true
}

internal actual fun buildSporeBeadNative(body: SpatialRenderBody, color: SpatialPoint, opaque: (FloatArray, Int) -> Unit, glass: (FloatArray, Int) -> Unit): Boolean {
    NativeCore.require()
    val layers = buildSporeBeadMesh(body.position.x, body.position.y, body.position.z, body.radius, body.blurScale, color.x, color.y, color.z)
    drain(layers.opaque, opaque) {}
    drain(layers.glass, glass) {}
    return true
}

/** Reads [mesh] a 4 MB chunk at a time into [sink] and frees it: the vertices are never one buffer on the Java heap. */
private fun drain(mesh: MeshChunks, sink: (FloatArray, Int) -> Unit, beads: (FloatArray) -> Unit) {
    try {
        // The beads: four floats each, a few tens of thousands, not vertices.
        val placeBytes = mesh.beadBytes()
        val places = FloatArray(placeBytes.size / 4)
        ByteBuffer.wrap(placeBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(places)
        if (places.isNotEmpty()) beads(places)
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

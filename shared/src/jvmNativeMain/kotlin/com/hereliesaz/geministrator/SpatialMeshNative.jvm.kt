package com.hereliesaz.geministrator

import java.nio.ByteBuffer
import java.nio.ByteOrder
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.buildMyceliumMesh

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
    // One batch in: every strand's points flat (x, y, z), and how many each has, its width and its blur.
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
    val mesh = try {
        buildMyceliumMesh(points, counts, widths, blurs, cinematic, keepEvery.toUInt())
    } catch (refused: FfiException) {
        // The library loaded but refused a batch this code built: a mismatch between the two, named for the keeper like a library that did not load.
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the world's mesh batch (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    try {
        // The beads: four floats each, a few tens of thousands, not vertices.
        val placeBytes = mesh.beadBytes()
        val places = FloatArray(placeBytes.size / 4)
        ByteBuffer.wrap(placeBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(places)
        beads(places)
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
    return true
}

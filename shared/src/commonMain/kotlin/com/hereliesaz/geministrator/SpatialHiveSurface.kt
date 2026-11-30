package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier

/** A direct GPU drawing surface owned by the composition, not an embedded application. */
internal expect val spatialHiveSupported: Boolean

@Composable
internal expect fun SpatialHiveSurface(
    frame: SpatialRenderFrame,
    camera: SpatialRenderCamera,
    onInput: (SpatialRenderInput) -> Unit,
    modifier: Modifier = Modifier,
    /** The run's own signals as soft lights (SpatialLights.kt); none by default, and a backend that ignores them draws none. */
    lights: List<SpatialLight> = emptyList(),
    /** Where each of [SpatialRenderFrame.movers] is this frame, in the same order: the surface places them itself, locally, every frame. */
    moverOffsets: List<SpatialPoint> = emptyList(),
)


/** Keep mesh and selection geometry together; an older mesh must not pick from a newer frame. */
internal data class SpatialMeshSnapshot(
    val frame: SpatialRenderFrame, val world: FloatArray,
    /** The movers' vertices (see [SpatialMoverMesh]) and how many each has, in the order of [SpatialRenderFrame.movers]. */
    val movers: FloatArray = FloatArray(0), val moverCounts: IntArray = IntArray(0),
) {
    /** Both parts joined into one array (a copy): a surface uploads them apart, so the world is never re-sent for the movers. */
    val vertices: FloatArray get() = world + movers
}

/**
 * Room kept after the world's vertices in the GPU buffer for the movers, in floats. A realistic hive's world is on the order of a hundred
 * megabytes of vertices, so a change in what moves rewrites only this tail, never the world.
 */
internal const val MOVER_RESERVE_FLOATS = 3_000_000

/** True when [current] is [previous] with only the movers changed, and they fit the reserve: only the buffer's tail needs writing. */
internal fun moversOnlyChanged(previous: SpatialMeshSnapshot?, current: SpatialMeshSnapshot): Boolean =
    previous != null && previous.world === current.world &&
        previous.movers.size <= MOVER_RESERVE_FLOATS && current.movers.size <= MOVER_RESERVE_FLOATS

/**
 * Compute once per actual scene update, not once per camera animation frame. The world's mesh is built when the world changes; the movers
 * (the clerks) are built apart, at the origin, and the surface places them itself every frame, so neither their
 * movement nor the patrol of a clerk ever rebuilds the world: only a change in WHICH movers there are does, and then only the small part.
 */
@Composable
internal fun rememberSpatialMesh(frame: SpatialRenderFrame): State<SpatialMeshSnapshot?> {
    val world = frame.withoutMovers()
    val built by produceState<Pair<SpatialRenderFrame, FloatArray>?>(null, world) {
        value = withContext(Dispatchers.Default) { println("MESHLOG start bodies=${world.bodies.size} spores=${world.spores.size} cords=${world.cords.size}"); val t0 = kotlin.time.TimeSource.Monotonic.markNow(); val a = world.staticTriangles(); println("MESHLOG world verts=${a.size / SPATIAL_VERTEX_FLOATS} bodies=${world.bodies.size} spores=${world.spores.size} cords=${world.cords.size} ms=${t0.elapsedNow().inWholeMilliseconds}"); world to a }
    }
    return produceState<SpatialMeshSnapshot?>(null, frame, built) {
        val base = built?.takeIf { it.first == world } ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val movers = frame.moverTriangles()
            SpatialMeshSnapshot(frame, base.second, movers.vertices, movers.counts)
        }
    }
}

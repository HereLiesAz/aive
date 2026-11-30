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
)


/** Keep mesh and selection geometry together; an older mesh must not pick from a newer frame. */
internal data class SpatialMeshSnapshot(val frame: SpatialRenderFrame, val vertices: FloatArray)

/**
 * Compute once per actual scene update, not once per camera animation frame. The world's mesh is built when the world changes; the
 * memory clerks, which move slowly and all the time, are built apart and joined to it, so their movement never rebuilds the world.
 */
@Composable
internal fun rememberSpatialMesh(frame: SpatialRenderFrame): State<SpatialMeshSnapshot?> {
    val world = frame.withoutClerks()
    val built by produceState<Pair<SpatialRenderFrame, FloatArray>?>(null, world) {
        value = withContext(Dispatchers.Default) { world to world.staticTriangles() }
    }
    return produceState<SpatialMeshSnapshot?>(null, frame, built) {
        val base = built?.takeIf { it.first == world } ?: return@produceState
        value = withContext(Dispatchers.Default) { SpatialMeshSnapshot(frame, base.second + frame.clerkTriangles()) }
    }
}

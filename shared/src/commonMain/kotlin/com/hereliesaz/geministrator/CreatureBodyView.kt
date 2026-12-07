package com.hereliesaz.geministrator

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The creature a breed is in the world: the same procedural body the 3D hive builds from the breed's key (`spatialAgentGenome` seeds
 * body, tendrils and tail from `breed:<key>`), at rest at the origin. The stable's pickers draw this, not the old painted 2D rig.
 */
internal fun stableCreatureBody(key: String): SpatialRenderBody {
    val seed = spatialSeed("breed:$key")
    val genome = SpatialAgentGenome(seed, seed, seed, seed, SpatialCellSignal.Unclassified, null)
    return SpatialRenderBody("stable:$key", SpatialPoint.Origin, seed, "Creature", "Idle", 1f, 1f, genome = genome)
}

/** The opaque triangles of that body, built the way a phone builds the world (Lean), as the mesh's own vertex floats. */
internal fun stableCreatureMesh(key: String): FloatArray {
    val mesh = SpatialRenderFrame(listOf(stableCreatureBody(key)), emptyList(), emptyList(), quality = SpatialQuality.Lean).staticMesh()
    return mesh.vertices.copyOf(mesh.vertices.size - mesh.glassFloats)
}

private const val LIGHT_X = -.35f
private const val LIGHT_Y = .6f
private const val LIGHT_Z = .72f

/**
 * [mesh] seen from the front on a [px] square, far triangles first, each vertex its own colour lit from above and the front.
 * Null when there is nothing to draw.
 */
internal fun renderCreatureThumbnail(mesh: FloatArray, px: Int): ImageBitmap? {
    val stride = SPATIAL_VERTEX_FLOATS
    val count = mesh.size / stride
    if (count < 3 || px < 2) return null
    var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
    for (v in 0 until count) {
        val x = mesh[v * stride]; val y = mesh[v * stride + 1]
        if (!x.isFinite() || !y.isFinite()) continue
        minX = minOf(minX, x); maxX = maxOf(maxX, x); minY = minOf(minY, y); maxY = maxOf(maxY, y)
    }
    val span = maxOf(maxX - minX, maxY - minY)
    if (!span.isFinite() || span <= 0f) return null
    val scale = px * .92f / span
    val offX = (px - (maxX - minX) * scale) / 2f - minX * scale
    val offY = (px - (maxY - minY) * scale) / 2f + maxY * scale
    val triangles = (0 until count / 3).sortedBy { t -> (mesh[(t * 3) * stride + 2] + mesh[(t * 3 + 1) * stride + 2] + mesh[(t * 3 + 2) * stride + 2]) }
    val positions = ArrayList<Offset>(triangles.size * 3)
    val colors = ArrayList<Color>(triangles.size * 3)
    for (t in triangles) for (k in 0..2) {
        val at = (t * 3 + k) * stride
        positions += Offset(mesh[at] * scale + offX, offY - mesh[at + 1] * scale)
        val light = (.38f + .62f * maxOf(0f, mesh[at + 3] * LIGHT_X + mesh[at + 4] * LIGHT_Y + mesh[at + 5] * LIGHT_Z)).coerceIn(0f, 1.2f)
        colors += Color((mesh[at + 6] * light).coerceIn(0f, 1f), (mesh[at + 7] * light).coerceIn(0f, 1f), (mesh[at + 8] * light).coerceIn(0f, 1f), 1f)
    }
    val image = ImageBitmap(px, px)
    Canvas(image).drawVertices(Vertices(VertexMode.Triangles, positions, positions, colors, List(positions.size) { it }), BlendMode.Src, Paint())
    return image
}

private val thumbnails = HashMap<String, ImageBitmap>()

/** A creature's body as the world draws it, at rest. Nothing is drawn while it builds, or if it cannot be. */
@Composable
internal fun CreatureBodyView(key: String, size: Dp, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(2) * 2
    val image by produceState(thumbnails["$key@$px"], key, px) {
        if (value != null) return@produceState
        value = try {
            withContext(Dispatchers.Default) { renderCreatureThumbnail(stableCreatureMesh(key), px) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }?.also { thumbnails["$key@$px"] = it }
    }
    image?.let { Image(it, null, modifier.size(size)) } ?: Spacer(modifier.size(size))
}

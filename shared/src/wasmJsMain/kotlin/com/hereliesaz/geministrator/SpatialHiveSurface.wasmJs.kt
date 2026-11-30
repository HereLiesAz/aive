@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, kotlin.js.ExperimentalWasmJsInterop::class)
package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.WebElementView
import kotlinx.browser.document
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.w3c.dom.HTMLCanvasElement
import kotlin.js.js
import kotlin.io.encoding.Base64

private fun spatialAvailable(): Boolean = js("() => !!globalThis.AiveSpatialGpu && globalThis.AiveSpatialGpu.available()")
private fun attach(canvas: HTMLCanvasElement, vertex: String, fragment: String, opticsVertex: String, opticsFragment: String): Unit = js("(canvas,vertex,fragment,opticsVertex,opticsFragment) => globalThis.AiveSpatialGpu.attach(canvas,vertex,fragment,opticsVertex,opticsFragment)")
private fun detach(canvas: HTMLCanvasElement): Unit = js("(canvas) => globalThis.AiveSpatialGpu.detach(canvas)")
private fun upload(canvas: HTMLCanvasElement, vertices: String, reserve: Int, glass: Int, gain: Float): Unit = js("(canvas,vertices,reserve,glass,gain) => globalThis.AiveSpatialGpu.frame(canvas,vertices,reserve,glass,gain)")
private fun uploadMovers(canvas: HTMLCanvasElement, vertices: String, counts: String): Unit = js("(canvas,vertices,counts) => globalThis.AiveSpatialGpu.movers(canvas,vertices,counts)")
private fun placeMovers(canvas: HTMLCanvasElement, offsets: String): Unit = js("(canvas,offsets) => globalThis.AiveSpatialGpu.offsets(canvas,offsets)")
private fun encodeFloats(values: FloatArray): String {
    val bytes = ByteArray(values.size * 4)
    values.forEachIndexed { i, value ->
        val bits = value.toBits()
        for (j in 0..3) bytes[i * 4 + j] = (bits ushr (j * 8)).toByte()
    }
    return Base64.Default.encode(bytes)
}
private fun view(canvas: HTMLCanvasElement, camera: String, focus: Float, aperture: Float): Unit = js("(canvas,camera,focus,aperture) => globalThis.AiveSpatialGpu.camera(canvas,camera,focus,aperture)")
private fun setLights(canvas: HTMLCanvasElement, encoded: String): Unit = js("(canvas,encoded) => globalThis.AiveSpatialGpu.lights(canvas,encoded)")
/** Eight floats a light, as the desktop surface uploads it: position and reach, then colour scaled by strength. */
private fun lightFloats(lights: List<SpatialLight>): List<Float> = lights.take(MAX_SPATIAL_LIGHTS).flatMap { l ->
    listOf(l.at.x, l.at.y, l.at.z, l.radius, l.red * l.strength, l.green * l.strength, l.blue * l.strength, 0f)
}
private fun poll(canvas: HTMLCanvasElement): String? = js("(canvas) => globalThis.AiveSpatialGpu.poll(canvas)")
private val codec = Json { encodeDefaults = true }

internal actual val spatialHiveSupported: Boolean get() = spatialAvailable()

/** Mounts a single direct WebGL canvas. All application and camera state stays in Compose. */
@Composable
internal actual fun SpatialHiveSurface(frame: SpatialRenderFrame, camera: SpatialRenderCamera,
    onInput: (SpatialRenderInput) -> Unit, modifier: Modifier, lights: List<SpatialLight>, moverOffsets: List<SpatialPoint>) {
    var canvas by remember { mutableStateOf<HTMLCanvasElement?>(null) }
    val input by rememberUpdatedState(onInput)
    val mesh by rememberSpatialMesh(frame)
    val currentCamera by rememberUpdatedState(camera)
    DisposableEffect(canvas) {
        val mounted = canvas
        onDispose { mounted?.let(::detach) }
    }
    // The world is sent when it changes; the movers' bodies, small, into room kept after it, when the set of movers does; where each is, every frame.
    val sentWorld = remember(canvas) { arrayOfNulls<FloatArray>(1) }
    LaunchedEffect(canvas, mesh) {
        val mounted = canvas ?: return@LaunchedEffect
        val snapshot = mesh ?: return@LaunchedEffect
        if (sentWorld[0] !== snapshot.world || snapshot.movers.size > MOVER_RESERVE_FLOATS) {
            upload(mounted, encodeFloats(snapshot.world), MOVER_RESERVE_FLOATS, snapshot.glassFloats, SPATIAL_GLASS_GAIN)
            sentWorld[0] = snapshot.world
        }
        uploadMovers(mounted, encodeFloats(snapshot.movers), snapshot.moverCounts.joinToString(prefix = "[", postfix = "]"))
    }
    LaunchedEffect(canvas, moverOffsets) {
        canvas?.let { placeMovers(it, moverOffsets.flatMap { p -> listOf(p.x, p.y, p.z) }.joinToString(prefix = "[", postfix = "]")) }
    }
    LaunchedEffect(canvas, lights) {
        canvas?.let { setLights(it, codec.encodeToString(lightFloats(lights))) }
    }
    LaunchedEffect(canvas, camera) {
        val optics = camera.optics()
        canvas?.let { view(it, codec.encodeToString(camera), optics.focusDepth, optics.aperture) }
    }
    LaunchedEffect(canvas) {
        val mounted = canvas ?: return@LaunchedEffect
        while (true) {
            repeat(128) {
                val event = poll(mounted) ?: return@repeat
                val request = runCatching { codec.decodeFromString<SpatialRenderInput>(event) }.getOrNull() ?: return@repeat
                if (request.type == "tap") {
                    val picked = mesh?.frame?.pick(currentCamera, request.x, request.y, request.z)
                    input(picked?.let { SpatialRenderInput(if (it.form == "Spore") "memory" else "agent", it.id) } ?: SpatialRenderInput("empty"))
                } else input(request)
            }
            delay(16)
        }
    }
    WebElementView(factory = {
        (document.createElement("canvas") as HTMLCanvasElement).apply {
            setAttribute("aria-label", "The Aive spatial hive")
            setAttribute("tabindex", "0")
            style.backgroundColor = "#031414"
            style.setProperty("touch-action", "none")
            attach(this, SPATIAL_VERTEX_SHADER, SPATIAL_FRAGMENT_SHADER, SPATIAL_OPTICS_VERTEX_SHADER, SPATIAL_OPTICS_FRAGMENT_SHADER)
            canvas = this
        }
    }, modifier = modifier)
}

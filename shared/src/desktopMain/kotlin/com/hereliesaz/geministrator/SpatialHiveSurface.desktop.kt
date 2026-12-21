package com.hereliesaz.geministrator

import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed as isPointerShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntSize
import com.jogamp.opengl.GL
import com.jogamp.opengl.GL2ES2
import com.jogamp.opengl.GL3
import com.jogamp.opengl.GLAutoDrawable
import com.jogamp.opengl.GLCapabilities
import com.jogamp.opengl.GLDrawableFactory
import com.jogamp.opengl.GLEventListener
import com.jogamp.opengl.GLProfile
import java.awt.GraphicsEnvironment
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** A headless desktop keeps the existing migration fallback, rather than starting a GL context. */
internal actual val spatialHiveSupported: Boolean get() = !GraphicsEnvironment.isHeadless()

/**
 * The world, drawn by a GL context that has no window of its own and shown in Compose as an image, so that Compose (the HUD, the names,
 * what a creature waits on) is drawn over it like over anything else: a native GL component would paint over Compose. A frame is
 * drawn on a thread of its own, read back and shown; input is Compose's.
 */
@Composable
internal actual fun SpatialHiveSurface(
    frame: SpatialRenderFrame, camera: SpatialRenderCamera,
    onInput: (SpatialRenderInput) -> Unit, modifier: Modifier, lights: List<SpatialLight>, moverOffsets: List<SpatialPoint>,
) {
    val mesh by rememberSpatialMesh(frame)
    val input by rememberUpdatedState(onInput)
    val latestMesh by rememberUpdatedState(mesh)
    val latestCamera by rememberUpdatedState(camera)
    val surface = remember { SpatialOffscreenSurface { input(SpatialRenderInput("error")) } }
    DisposableEffect(surface) { onDispose { surface.dispose() } }
    SideEffect { surface.update(mesh, camera, lights, moverOffsets) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val backdrop = LocalWorldBackdrop.current
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(surface, size) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        while (isActive) {
            withFrameNanos { }
            if (surface.needsFrame(size.width, size.height)) surface.render(size.width, size.height)?.let { image = it }
        }
    }
    Box(
        modifier.onSizeChanged { size = it }
            .spatialControls({ input(it) }, { latestMesh?.frame }, { latestCamera }, size),
    ) {
        image?.let { frame ->
            SideEffect { backdrop?.image = frame }
            Image(
                frame, contentDescription = "The Aive spatial hive",
                modifier = Modifier.fillMaxSize().onGloballyPositioned { backdrop?.origin = it.positionInRoot(); backdrop?.size = it.size },
                contentScale = ContentScale.FillBounds,
            )
        }
    }
}

/** Translate only the shader dialect header. GL3 uses the same world projection and materials. */
internal fun spatialDesktopShader(source: String): String {
    require(source.startsWith("#version 300 es\n"))
    return source.replaceFirst("#version 300 es\n", "#version 150\n")
        // Every precision statement goes (desktop GLSL 150 has none to honour): float, and the int and sampler lines the phone needs.
        .replace(Regex("precision (highp|mediump|lowp) \\w+;\n"), "")
}

/** A GL context with no window, drawn on a thread of its own, and the frames it makes read back as images. */
private class SpatialOffscreenSurface(private val failed: () -> Unit) {
    private val renderer = SpatialDesktopRenderer { failed() }
    private val thread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "aive-gl").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()
    private var drawable: com.jogamp.opengl.GLOffscreenAutoDrawable? = null
    private var drawnWidth = 0
    private var drawnHeight = 0
    @Volatile private var version = 0
    private var drawnVersion = -1
    @Volatile private var dead = false
    private var mesh: SpatialMeshSnapshot? = null
    private var camera: SpatialRenderCamera? = null
    private var lights: List<SpatialLight> = emptyList()
    private var offsets: List<SpatialPoint> = emptyList()

    fun update(mesh: SpatialMeshSnapshot?, view: SpatialRenderCamera, lights: List<SpatialLight>, offsets: List<SpatialPoint>) {
        if (this.mesh === mesh && camera == view && this.lights == lights && this.offsets == offsets) return
        this.mesh = mesh; camera = view; this.lights = lights; this.offsets = offsets
        renderer.mesh = mesh; renderer.camera = view; renderer.lights = lights; renderer.offsets = offsets
        version++
    }

    fun needsFrame(width: Int, height: Int): Boolean = !dead && (drawnVersion != version || drawnWidth != width || drawnHeight != height)

    suspend fun render(width: Int, height: Int): ImageBitmap? = withContext(dispatcher) {
        if (dead) return@withContext null
        val seen = version
        try {
            var target = drawable
            if (target == null) {
                val profile = GLProfile.get(GLProfile.GL3)
                val caps = GLCapabilities(profile).apply { depthBits = 24; alphaBits = 8; isOnscreen = false }
                target = GLDrawableFactory.getFactory(profile).createOffscreenAutoDrawable(null, caps, null, width, height)
                target.addGLEventListener(renderer)
                drawable = target
            } else if (drawnWidth != width || drawnHeight != height) target.setSurfaceSize(width, height)
            drawnWidth = width; drawnHeight = height
            renderer.captured = null
            target.display()
            drawnVersion = seen
            renderer.captured?.let { frame -> imageOf(frame, width, height) }
        } catch (_: RuntimeException) {
            dead = true; failed(); null
        } catch (_: LinkageError) {
            dead = true; failed(); null
        }
    }

    private fun imageOf(rgba: ByteArray, width: Int, height: Int): ImageBitmap =
        org.jetbrains.skia.Image.makeRaster(
            org.jetbrains.skia.ImageInfo(width, height, org.jetbrains.skia.ColorType.RGBA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE),
            rgba, width * 4,
        ).toComposeImageBitmap()

    fun dispose() {
        dead = true
        thread.execute { runCatching { drawable?.destroy() }; drawable = null }
        thread.shutdown()
    }
}

/** GL resources are scoped to the drawable's context and recreated on context loss. */
private class SpatialDesktopRenderer(private val failed: () -> Unit) : GLEventListener {
    @Volatile var mesh: SpatialMeshSnapshot? = null
    @Volatile var camera: SpatialRenderCamera? = null
    @Volatile var lights: List<SpatialLight> = emptyList()
    /** Where each mover is this frame; the renderer places each at its own offset, so a clerk's walk costs no mesh work. */
    @Volatile var offsets: List<SpatialPoint> = emptyList()
    /** The last frame drawn, as RGBA rows from the top; set by [display] when something was drawn. */
    @Volatile var captured: ByteArray? = null
    private var readback: ByteBuffer? = null
    private val uploadScratch: java.nio.FloatBuffer by lazy { ByteBuffer.allocateDirect(UPLOAD_CHUNK_FLOATS * 4).order(ByteOrder.nativeOrder()).asFloatBuffer() }
    private var offsetUniform = -1
    private var worldVertices = 0
    private var glassVertices = 0
    private var moverCounts = IntArray(0)
    private var lightUniforms = IntArray(3)
    private var uploaded: SpatialMeshSnapshot? = null
    private var program = 0
    private var vao = 0
    private var buffer = 0
    private var instanceBuffer = 0
    private var placeAttribute = -1
    private var templateVertices = 0
    private var shapeTable = IntArray(0)
    private var glassFrom = 0
    private var segmentFrom = 0
    private var segmentUniform = -1
    private var segmentAttributes = IntArray(6) { -1 }
    private var count = 0
    private var aspect = 1f
    private var uniforms = IntArray(8)
    private var viewportWidth = 1
    private var viewportHeight = 1
    private var optics: SpatialDesktopOptics? = null

    override fun init(drawable: GLAutoDrawable) {
        val gl = drawable.gl.getGL3()
        uploaded = null; count = 0; optics = null
        try {
            fun compile(type: Int, source: String): Int {
                val id = gl.glCreateShader(type)
                gl.glShaderSource(id, 1, arrayOf(spatialDesktopShader(source)), null as java.nio.IntBuffer?)
                gl.glCompileShader(id)
                val ok = IntArray(1)
                gl.glGetShaderiv(id, GL2ES2.GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) {
                    gl.glDeleteShader(id)
                    error("Spatial shader compilation failed")
                }
                return id
            }
            fun link(vertexSource: String, fragmentSource: String): Int {
                val vertex=compile(GL2ES2.GL_VERTEX_SHADER,vertexSource)
                val fragment=try { compile(GL2ES2.GL_FRAGMENT_SHADER,fragmentSource) }
                    catch(e: Exception) { gl.glDeleteShader(vertex); throw e }
                val p=gl.glCreateProgram()
                gl.glAttachShader(p,vertex);gl.glAttachShader(p,fragment);gl.glLinkProgram(p)
                gl.glDeleteShader(vertex);gl.glDeleteShader(fragment)
                val ok=IntArray(1);gl.glGetProgramiv(p,GL2ES2.GL_LINK_STATUS,ok,0)
                if(ok[0]==0) { gl.glDeleteProgram(p);error("Spatial shader link failed") }
                return p
            }
            program=link(SPATIAL_VERTEX_SHADER,SPATIAL_FRAGMENT_SHADER)
            val ids = IntArray(1)
            gl.glGenVertexArrays(1, ids, 0); vao = ids[0]
            gl.glBindVertexArray(vao)
            gl.glGenBuffers(1, ids, 0); buffer = ids[0]
            gl.glGenBuffers(1, ids, 0); instanceBuffer = ids[0]
            gl.glBindBuffer(GL.GL_ARRAY_BUFFER, buffer)
            specifyAttributes(gl)
            uniforms = listOf("eye","forward","right","up","aspect","motionPhase","glassGain","highlight","tanHalf").map {
                gl.glGetUniformLocation(program, it)
            }.toIntArray()
            lightUniforms = listOf("lightCount", "lightPosition", "lightColor").map { gl.glGetUniformLocation(program, it) }.toIntArray()
            offsetUniform = gl.glGetUniformLocation(program, "offset")
            placeAttribute = gl.glGetAttribLocation(program, "iPlace")
            segmentUniform = gl.glGetUniformLocation(program, "segmentMode")
            segmentAttributes = IntArray(6) { gl.glGetAttribLocation(program, "iSeg$it") }
            gl.glEnable(GL.GL_DEPTH_TEST)
            optics=runCatching { SpatialDesktopOptics(gl,link(SPATIAL_OPTICS_VERTEX_SHADER,SPATIAL_OPTICS_FRAGMENT_SHADER)) }.getOrNull()
        } catch (_: RuntimeException) {
            dispose(drawable)
            failed()
        }
    }

    /** Position, normal, colour, optical (4) and material, interleaved in [SPATIAL_VERTEX_FLOATS] floats per vertex. */
    private fun specifyAttributes(gl: GL3) {
        listOf("p", "n", "c", "optical", "material").forEachIndexed { i, name ->
            val loc = gl.glGetAttribLocation(program, name)
            require(loc >= 0)
            gl.glEnableVertexAttribArray(loc)
            gl.glVertexAttribPointer(loc, if(i==3) 4 else 3, GL.GL_FLOAT, false, SPATIAL_VERTEX_FLOATS * 4, if(i==4) 52L else i*12L)
        }
    }

    override fun reshape(drawable: GLAutoDrawable, x: Int, y: Int, width: Int, height: Int) {
        drawable.gl.glViewport(x, y, width, height)
        viewportWidth=width.coerceAtLeast(1); viewportHeight=height.coerceAtLeast(1)
        aspect=viewportWidth.toFloat()/viewportHeight
    }

    override fun display(drawable: GLAutoDrawable) {
        val gl = drawable.gl.getGL3()
        val view=camera
        val pass=if(view!=null && program!=0) optics?.takeIf { it.begin(gl,viewportWidth,viewportHeight) } else null
        gl.glClearColor(.043f,.188f,.220f,1f)
        gl.glClear(GL.GL_COLOR_BUFFER_BIT or GL.GL_DEPTH_BUFFER_BIT)
        if(view==null || program==0) return
        val current = mesh
        if (uploaded !== current) {
            if (current != null) {
                fun floats(data: FloatArray) = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { it.put(data); it.flip() }
                gl.glBindBuffer(GL.GL_ARRAY_BUFFER, buffer)
                if (moversOnlyChanged(uploaded, current)) {
                    // Only a clerk moved: rewrite the buffer's tail, not the world.
                    gl.glBufferSubData(GL.GL_ARRAY_BUFFER, current.world.floats * 4L, current.movers.size * 4L, floats(current.movers))
                } else {
                    gl.glBufferData(GL.GL_ARRAY_BUFFER, (current.world.floats + MOVER_RESERVE_FLOATS) * 4L, null, GL.GL_DYNAMIC_DRAW)
                    // The world goes to the GPU from where it is: native segments from their own memory, heap ones through one 2 MB buffer.
                    uploadWorld(current.world, uploadScratch) { at, bytes, data -> gl.glBufferSubData(GL.GL_ARRAY_BUFFER, at, bytes.toLong(), data) }
                    gl.glBufferSubData(GL.GL_ARRAY_BUFFER, current.world.floats * 4L, current.movers.size * 4L, floats(current.movers))
                }
                if (!moversOnlyChanged(uploaded, current)) {
                    // The far water's cells: a few shapes, drawn once for each place (see SpatialInstances).
                    val places = current.instances.places
                    gl.glBindBuffer(GL.GL_ARRAY_BUFFER, instanceBuffer)
                    gl.glBufferData(GL.GL_ARRAY_BUFFER, maxOf(places.size, 4) * 4L, null, GL.GL_STATIC_DRAW)
                    if (places.isNotEmpty()) gl.glBufferSubData(GL.GL_ARRAY_BUFFER, 0L, places.size * 4L, floats(places))
                    gl.glBindBuffer(GL.GL_ARRAY_BUFFER, buffer)
                }
                templateVertices = current.instances.templateFloats / SPATIAL_VERTEX_FLOATS
                shapeTable = current.instances.table
                glassFrom = current.instances.glassFrom
                segmentFrom = current.instances.segmentFrom
                count = (current.world.floats + current.movers.size) / SPATIAL_VERTEX_FLOATS
                worldVertices = current.world.floats / SPATIAL_VERTEX_FLOATS
                glassVertices = current.glassFloats / SPATIAL_VERTEX_FLOATS
                moverCounts = current.moverCounts
            } else { count = 0; worldVertices = 0; glassVertices = 0; templateVertices = 0; shapeTable = IntArray(0); moverCounts = IntArray(0) }
            uploaded = current
        }
        gl.glUseProgram(program)
        gl.glBindVertexArray(vao)
        // The layout is specified again now that the buffer holds data: on some drivers (Mesa's software renderer) a
        // layout given only against the still-empty buffer at start-up draws nothing, so the scene came out blank.
        gl.glBindBuffer(GL.GL_ARRAY_BUFFER, buffer)
        specifyAttributes(gl)
        val basis = view.basis()
        listOf(basis.eye, basis.forward, basis.right, basis.up).forEachIndexed { i, p ->
            gl.glUniform3f(uniforms[i], p.x, p.y, p.z)
        }
        gl.glUniform1f(uniforms[4], aspect)
        gl.glUniform1f(uniforms[8], view.tanHalf)
        gl.glUniform1f(uniforms[5], view.motionPhase)
        val params=view.optics()
        gl.glUniform1f(uniforms[6],0f)
        val picked = view.highlight
        gl.glUniform4f(uniforms[7], picked?.x ?: 0f, picked?.y ?: 0f, picked?.z ?: 0f, if (picked != null) 1f else 0f)
        val signals = lights.take(MAX_SPATIAL_LIGHTS)
        gl.glUniform1i(lightUniforms[0], signals.size)
        if (signals.isNotEmpty()) {
            gl.glUniform4fv(lightUniforms[1], signals.size, FloatArray(signals.size * 4) { k ->
                signals[k / 4].let { l -> when (k % 4) { 0 -> l.at.x; 1 -> l.at.y; 2 -> l.at.z; else -> l.radius } } }, 0)
            gl.glUniform4fv(lightUniforms[2], signals.size, FloatArray(signals.size * 4) { k ->
                signals[k / 4].let { l -> when (k % 4) { 0 -> l.red * l.strength; 1 -> l.green * l.strength; 2 -> l.blue * l.strength; else -> 0f } } }, 0)
        }
        // The world, where it is; then each mover at its own place this frame, local to the renderer.
        gl.glUniform3f(offsetUniform, 0f, 0f, 0f)
        if (placeAttribute >= 0) { gl.glDisableVertexAttribArray(placeAttribute); gl.glVertexAttrib4f(placeAttribute, 0f, 0f, 0f, 1f) }
        gl.glDrawArrays(GL.GL_TRIANGLES, templateVertices, worldVertices - glassVertices - templateVertices)
        drawShapes(gl, glass = false)
        // The movers' counts are two halves: each mover's opaque vertices, then each mover's translucent ones (SpatialMoverMesh).
        val movers = moverCounts.size / 2
        var first = worldVertices
        for (i in 0 until movers) {
            val n = moverCounts[i]; val at = offsets.getOrNull(i)
            if (at != null && n > 0) { gl.glUniform3f(offsetUniform, at.x, at.y, at.z); gl.glDrawArrays(GL.GL_TRIANGLES, first, n) }
            first += n
        }
        gl.glUniform3f(offsetUniform, 0f, 0f, 0f)
        val moverGlass = (movers until moverCounts.size).sumOf { moverCounts[it] }
        if (glassVertices > 0 || moverGlass > 0 || glassFrom < shapeTable.size / 3) {
            // The translucent last: added to what is behind, depth-tested but never written.
            gl.glEnable(GL.GL_BLEND); gl.glBlendFuncSeparate(GL.GL_ONE, GL.GL_ONE, GL.GL_ONE, GL.GL_ZERO); gl.glDepthMask(false)
            gl.glUniform1f(uniforms[6], SPATIAL_GLASS_GAIN)
            if (glassVertices > 0) gl.glDrawArrays(GL.GL_TRIANGLES, worldVertices - glassVertices, glassVertices)
            drawShapes(gl, glass = true)
            for (i in movers until moverCounts.size) {
                val n = moverCounts[i]; val at = offsets.getOrNull(i - movers)
                if (at != null && n > 0) { gl.glUniform3f(offsetUniform, at.x, at.y, at.z); gl.glDrawArrays(GL.GL_TRIANGLES, first, n) }
                first += n
            }
            gl.glUniform3f(offsetUniform, 0f, 0f, 0f)
            gl.glUniform1f(uniforms[6], 0f); gl.glDepthMask(true); gl.glDisable(GL.GL_BLEND)
        }
        pass?.finish(gl,params.focusDepth,params.lensPx,params.maxRadiusPx,view.tanHalf)
        readBack(drawable, gl)
    }

    /**
     * Each shape once for every place it has: the templates are the head of the world buffer, the places a buffer of their own. The shapes
     * before [glassFrom] are opaque and the rest translucent (the mycelium), each drawn in its own pass. The shapes from [segmentFrom] on
     * are tube segments, [SPATIAL_SEGMENT_FLOATS] floats an instance in six `vec4`s, drawn with `segmentMode` on; the others are four floats.
     */
    private fun drawShapes(gl: GL3, glass: Boolean) {
        if (placeAttribute < 0 || shapeTable.isEmpty()) return
        gl.glBindBuffer(GL.GL_ARRAY_BUFFER, instanceBuffer)
        var base = 0L
        for (k in 0 until shapeTable.size / 3) {
            val n = shapeTable[k * 3 + 2]
            val segment = k >= segmentFrom
            val stride = if (segment) SPATIAL_SEGMENT_FLOATS * 4 else 16
            if ((k >= glassFrom) == glass && n > 0) {
                if (segment && segmentUniform >= 0 && segmentAttributes.all { it >= 0 }) {
                    gl.glUniform1f(segmentUniform, 1f)
                    segmentAttributes.forEachIndexed { i, at ->
                        gl.glEnableVertexAttribArray(at); gl.glVertexAttribDivisor(at, 1)
                        gl.glVertexAttribPointer(at, 4, GL.GL_FLOAT, false, stride, base + i * 16L)
                    }
                    gl.glDrawArraysInstanced(GL.GL_TRIANGLES, shapeTable[k * 3], shapeTable[k * 3 + 1], n)
                    segmentAttributes.forEach { gl.glVertexAttribDivisor(it, 0); gl.glDisableVertexAttribArray(it) }
                    gl.glUniform1f(segmentUniform, 0f)
                } else if (!segment) {
                    gl.glEnableVertexAttribArray(placeAttribute); gl.glVertexAttribDivisor(placeAttribute, 1)
                    gl.glVertexAttribPointer(placeAttribute, 4, GL.GL_FLOAT, false, stride, base)
                    gl.glDrawArraysInstanced(GL.GL_TRIANGLES, shapeTable[k * 3], shapeTable[k * 3 + 1], n)
                    gl.glVertexAttribDivisor(placeAttribute, 0); gl.glDisableVertexAttribArray(placeAttribute)
                }
            }
            base += n.toLong() * stride
        }
        gl.glVertexAttrib4f(placeAttribute, 0f, 0f, 0f, 1f)
        gl.glBindBuffer(GL.GL_ARRAY_BUFFER, buffer)
    }

    /** The frame just drawn, copied out of the drawable's framebuffer and flipped so its first row is the top. */
    private fun readBack(drawable: GLAutoDrawable, gl: GL3) {
        val w = viewportWidth; val h = viewportHeight
        val buffer = readback?.takeIf { it.capacity() == w * h * 4 } ?: ByteBuffer.allocateDirect(w * h * 4).also { readback = it }
        buffer.clear()
        gl.glBindFramebuffer(0x8CA8, drawable.context.defaultReadFramebuffer)
        gl.glReadPixels(0, 0, w, h, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, buffer)
        val rows = ByteArray(w * h * 4)
        for (y in 0 until h) { buffer.position((h - 1 - y) * w * 4); buffer.get(rows, y * w * 4, w * 4) }
        captured = rows
    }

    override fun dispose(drawable: GLAutoDrawable) {
        val gl = drawable.gl.getGL3()
        optics?.dispose(gl); optics=null
        if (buffer != 0) gl.glDeleteBuffers(1, intArrayOf(buffer), 0)
        if (instanceBuffer != 0) gl.glDeleteBuffers(1, intArrayOf(instanceBuffer), 0)
        if (vao != 0) gl.glDeleteVertexArrays(1, intArrayOf(vao), 0)
        if (program != 0) gl.glDeleteProgram(program)
        buffer = 0; instanceBuffer = 0; vao = 0; program = 0; uploaded = null; count = 0
    }
}


/** Context-local color/depth target and a bounded depth-of-field pass. A failed target uses direct 3D. */
private class SpatialDesktopOptics(initialGl: GL3, private val program: Int) {
    private var framebuffer=0
    private var textures=IntArray(2)
    private var width=0
    private var height=0
    private var ready=false
    private var previousFramebuffer=IntArray(1)
    private var previousViewport=IntArray(4)
    private val uniforms=listOf("sceneColor","sceneDepth","focusDepth","lensPx","maxRadius","tanHalf").map { initialGl.glGetUniformLocation(program,it) }.toIntArray()

    /** Preserve the drawable's framebuffer, especially GLJPanel's nonzero backing target. */
    fun begin(gl: GL3, w: Int,h: Int): Boolean {
        gl.glGetIntegerv(0x8CA6,previousFramebuffer,0)
        gl.glGetIntegerv(GL.GL_VIEWPORT,previousViewport,0)
        if(w!=width || h!=height) {
            releaseTargets(gl)
            width=w;height=h
            try {
                val ids=IntArray(1)
                gl.glGenFramebuffers(1,ids,0);framebuffer=ids[0]
                gl.glGenTextures(2,textures,0)
                gl.glActiveTexture(GL.GL_TEXTURE0)
                fun allocate(id: Int,internal: Int,format: Int,type: Int,filter: Int) {
                    gl.glBindTexture(GL.GL_TEXTURE_2D,id)
                    gl.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_MIN_FILTER,filter)
                    gl.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_MAG_FILTER,filter)
                    gl.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_WRAP_S,GL.GL_CLAMP_TO_EDGE)
                    gl.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_WRAP_T,GL.GL_CLAMP_TO_EDGE)
                    gl.glTexImage2D(GL.GL_TEXTURE_2D,0,internal,w,h,0,format,type,null as java.nio.Buffer?)
                }
                allocate(textures[0],0x8058,GL.GL_RGBA,GL.GL_UNSIGNED_BYTE,GL.GL_LINEAR)
                // The blur gathers from this chain's levels, so a wide disc stays smooth with few taps.
                gl.glBindTexture(GL.GL_TEXTURE_2D,textures[0])
                gl.glTexParameteri(GL.GL_TEXTURE_2D,GL.GL_TEXTURE_MIN_FILTER,GL.GL_LINEAR_MIPMAP_LINEAR)
                allocate(textures[1],0x81A6,0x1902,GL.GL_UNSIGNED_INT,GL.GL_NEAREST)
                gl.glBindTexture(GL.GL_TEXTURE_2D,0)
                gl.glBindFramebuffer(0x8CA9,framebuffer)
                gl.glFramebufferTexture2D(0x8CA9,GL.GL_COLOR_ATTACHMENT0,GL.GL_TEXTURE_2D,textures[0],0)
                gl.glFramebufferTexture2D(0x8CA9,GL.GL_DEPTH_ATTACHMENT,GL.GL_TEXTURE_2D,textures[1],0)
                ready=gl.glCheckFramebufferStatus(0x8CA9)==GL.GL_FRAMEBUFFER_COMPLETE
            } catch(_: RuntimeException) { ready=false }
            if(!ready)releaseTargets(gl)
        }
        gl.glBindFramebuffer(0x8CA9,if(ready) framebuffer else previousFramebuffer[0])
        if(ready)gl.glViewport(0,0,w,h)
        return ready
    }

    fun finish(gl: GL3,focusDepth: Float,lensPx: Float,maxRadius: Float,tanHalf: Float) {
        gl.glBindFramebuffer(0x8CA9,previousFramebuffer[0])
        gl.glViewport(previousViewport[0],previousViewport[1],previousViewport[2],previousViewport[3])
        gl.glDisable(GL.GL_DEPTH_TEST)
        gl.glUseProgram(program)
        gl.glActiveTexture(GL.GL_TEXTURE0);gl.glBindTexture(GL.GL_TEXTURE_2D,textures[0])
        gl.glGenerateMipmap(GL.GL_TEXTURE_2D)
        gl.glUniform1i(uniforms[0],0)
        gl.glActiveTexture(GL.GL_TEXTURE1);gl.glBindTexture(GL.GL_TEXTURE_2D,textures[1])
        gl.glUniform1i(uniforms[1],1)
        gl.glUniform1f(uniforms[2],focusDepth);gl.glUniform1f(uniforms[3],lensPx);gl.glUniform1f(uniforms[4],maxRadius);gl.glUniform1f(uniforms[5],tanHalf)
        gl.glDrawArrays(GL.GL_TRIANGLES,0,3)
        gl.glBindTexture(GL.GL_TEXTURE_2D,0);gl.glActiveTexture(GL.GL_TEXTURE0)
        gl.glBindTexture(GL.GL_TEXTURE_2D,0)
        gl.glEnable(GL.GL_DEPTH_TEST)
    }

    private fun releaseTargets(gl: GL3) {
        if(framebuffer!=0)gl.glDeleteFramebuffers(1,intArrayOf(framebuffer),0)
        if(textures.any { it!=0 })gl.glDeleteTextures(2,textures,0)
        framebuffer=0;textures=IntArray(2);ready=false
    }

    fun dispose(gl: GL3) {
        releaseTargets(gl)
        gl.glDeleteProgram(program)
    }
}

/** How many floats one piece of the world is uploaded in when it is not already in native memory: a 2 MB direct buffer, reused. */
private const val UPLOAD_CHUNK_FLOATS = 512 * 1024

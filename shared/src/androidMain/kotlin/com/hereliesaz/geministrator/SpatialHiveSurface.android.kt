package com.hereliesaz.geministrator

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

/** The field can fall back while migration is in progress if device GPU initialization fails. */
internal actual val spatialHiveSupported: Boolean get() = true

@Composable
internal actual fun SpatialHiveSurface(frame: SpatialRenderFrame, camera: SpatialRenderCamera,
    onInput: (SpatialRenderInput) -> Unit, modifier: Modifier, lights: List<SpatialLight>, moverOffsets: List<SpatialPoint>) {
    val mesh by rememberSpatialMesh(frame)
    AndroidView(
        factory = { context ->
            SpatialGlView(context).apply { input = onInput }
        },
        modifier = modifier,
        update = { view -> view.input = onInput; view.updateScene(mesh, camera, lights, moverOffsets) },
        onRelease = { view -> view.input = {} },
    )
}

/** Native surface lifecycle owns the GL thread. Compose owns camera, scene, and selection. */
private class SpatialGlView(context: Context) : GLSurfaceView(context) {
    var input: (SpatialRenderInput) -> Unit = {}
    private val renderer = SpatialGlRenderer { post { input(SpatialRenderInput("error")) } }
    private val supported = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
        ?.deviceConfigurationInfo?.reqGlEsVersion?.let { it >= 0x30000 } == true
    private var snapshot: SpatialMeshSnapshot? = null
    private var camera: SpatialRenderCamera? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var multi = false
    private var lastCx = 0f
    private var lastCy = 0f
    private var paused = false
    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val factor = detector.scaleFactor
            if (factor.isFinite() && factor > 0f) input(SpatialRenderInput("zoom", x = 1f/factor))
            return true
        }
    })

    init {
        isFocusable = true
        contentDescription = "The Aive spatial hive"
        if (supported) {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8,8,8,0,24,0)
            setRenderer(renderer)
            renderMode = RENDERMODE_WHEN_DIRTY
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!supported) post { input(SpatialRenderInput("error")) }
        else if (paused) { onResume(); paused = false }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!supported || !isAttachedToWindow) return
        if (visibility != View.VISIBLE && !paused) { onPause(); paused = true }
        else if (visibility == View.VISIBLE && paused) { onResume(); paused = false }
    }

    fun updateScene(mesh: SpatialMeshSnapshot?, view: SpatialRenderCamera, lights: List<SpatialLight>, offsets: List<SpatialPoint>) {
        if (!supported) return
        if (snapshot === mesh && camera == view && renderer.lights == lights && renderer.offsets == offsets) return
        snapshot = mesh; camera = view
        renderer.mesh = mesh
        renderer.camera = view
        renderer.lights = lights
        renderer.offsets = offsets
        requestRender()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun centroidX(event: MotionEvent) = (0 until event.pointerCount).map { event.getX(it) }.average().toFloat()
    private fun centroidY(event: MotionEvent) = (0 until event.pointerCount).map { event.getY(it) }.average().toFloat()

    /** A hardware keyboard, as in the browser: arrows orbit, + and - zoom, Tab and Shift+Tab walk the creatures, Escape lets go. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val request = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> SpatialRenderInput("orbit", x = 8f)
            KeyEvent.KEYCODE_DPAD_RIGHT -> SpatialRenderInput("orbit", x = -8f)
            KeyEvent.KEYCODE_DPAD_UP -> SpatialRenderInput("orbit", y = 8f)
            KeyEvent.KEYCODE_DPAD_DOWN -> SpatialRenderInput("orbit", y = -8f)
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> SpatialRenderInput("zoom", x = .88f)
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> SpatialRenderInput("zoom", x = 1.12f)
            KeyEvent.KEYCODE_TAB -> SpatialRenderInput("cycle", x = if (event.isShiftPressed) -1f else 1f)
            KeyEvent.KEYCODE_ESCAPE -> SpatialRenderInput("empty")
            else -> return super.onKeyDown(keyCode, event)
        }
        input(request)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!supported) return false
        scale.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x; downY = event.y; lastX = event.x; lastY = event.y
                moved = false; multi = false
                if (width > 0 && height > 0) spatialGrabPoint(event.x, event.y, width.toFloat(), height.toFloat())
                    .let { input(SpatialRenderInput("grabStart", x = it.first, y = it.second)) }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                multi = true; moved = true
                lastX = event.getX(0); lastY = event.getY(0)
                lastCx = centroidX(event); lastCy = centroidY(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    // Two fingers also pan (the pinch zooms): the pair's centre drags the view, in the camera's own right and up.
                    val cx = centroidX(event); val cy = centroidY(event)
                    camera?.basis()?.let { view ->
                        val k = .012f / resources.displayMetrics.density
                        val delta = view.right * (-(cx - lastCx) * k) + view.up * ((cy - lastCy) * k)
                        input(SpatialRenderInput("pan", x = delta.x, y = delta.y, z = delta.z))
                    }
                    lastCx = cx; lastCy = cy
                    return true
                }
                val x = event.getX(0); val y = event.getY(0)
                if (abs(x-downX)+abs(y-downY) > android.view.ViewConfiguration.get(context).scaledTouchSlop) moved = true
                // A finger takes hold of the globe: the point under it stays under it as it moves (spatialGrabTurn), at the finger's own speed.
                if (moved && !multi && width > 0 && height > 0) {
                    val to = spatialGrabPoint(x, y, width.toFloat(), height.toFloat())
                    input(SpatialRenderInput("grab", x2 = to.first, y2 = to.second))
                }
                lastX = x; lastY = y
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!moved && !multi && width > 0 && height > 0) {
                    performClick()
                    val selected = camera?.let { snapshot?.frame?.pick(it, event.x/width*2f-1f, 1f-event.y/height*2f, width.toFloat()/height) }
                    input(selected?.let { SpatialRenderInput(if (it.form=="Spore") "memory" else "agent",it.id) }
                        ?: SpatialRenderInput("empty"))
                }
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}

/** ES3 uploads immutable triangles on the GL thread and redraws only for scene/camera changes. */
private class SpatialGlRenderer(private val failed: () -> Unit) : GLSurfaceView.Renderer {
    @Volatile var mesh: SpatialMeshSnapshot? = null
    @Volatile var camera: SpatialRenderCamera? = null
    @Volatile var lights: List<SpatialLight> = emptyList()
    /** Where each mover is this frame; the renderer places each at its own offset, so a clerk's walk costs no mesh work. */
    @Volatile var offsets: List<SpatialPoint> = emptyList()
    private var offsetUniform = -1
    private var worldVertices = 0
    private var glassVertices = 0
    private var moverCounts = IntArray(0)
    private var lightUniforms = IntArray(3)
    private var uploaded: SpatialMeshSnapshot? = null
    private var program = 0
    private var buffer = 0
    private var instanceBuffer = 0
    private var placeAttribute = -1
    private var templateVertices = 0
    private var shapeTable = IntArray(0)
    private var glassFrom = 0
    private var segmentFrom = 0
    private var segmentUniform = -1
    private var segmentAttributes = IntArray(6) { -1 }
    private var vao = 0
    private var count = 0
    private var aspect = 1f
    private var uniforms = IntArray(8)
    private var viewportWidth = 1
    private var viewportHeight = 1
    private var optics: SpatialAndroidOptics? = null
    private val uploadScratch: java.nio.FloatBuffer by lazy { ByteBuffer.allocateDirect(UPLOAD_CHUNK_FLOATS*4).order(ByteOrder.nativeOrder()).asFloatBuffer() }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        uploaded = null; count = 0; program = 0; optics = null
        try {
            fun shader(type: Int, source: String): Int {
                val id = GLES30.glCreateShader(type)
                GLES30.glShaderSource(id,source); GLES30.glCompileShader(id)
                val ok = IntArray(1); GLES30.glGetShaderiv(id,GLES30.GL_COMPILE_STATUS,ok,0)
                if (ok[0] == 0) { val log = GLES30.glGetShaderInfoLog(id); GLES30.glDeleteShader(id); error(log) }
                return id
            }
            fun link(vertexSource: String, fragmentSource: String): Int {
                val vertex=shader(GLES30.GL_VERTEX_SHADER,vertexSource)
                val fragment=try { shader(GLES30.GL_FRAGMENT_SHADER,fragmentSource) }
                    catch(e: Exception) { GLES30.glDeleteShader(vertex); throw e }
                val p=GLES30.glCreateProgram()
                GLES30.glAttachShader(p,vertex); GLES30.glAttachShader(p,fragment); GLES30.glLinkProgram(p)
                GLES30.glDeleteShader(vertex); GLES30.glDeleteShader(fragment)
                val ok=IntArray(1); GLES30.glGetProgramiv(p,GLES30.GL_LINK_STATUS,ok,0)
                if(ok[0]==0) { val log=GLES30.glGetProgramInfoLog(p); GLES30.glDeleteProgram(p); error(log) }
                return p
            }
            val p=link(SPATIAL_VERTEX_SHADER,SPATIAL_FRAGMENT_SHADER)
            val ids = IntArray(1)
            GLES30.glGenVertexArrays(1,ids,0); vao=ids[0]; GLES30.glBindVertexArray(vao)
            GLES30.glGenBuffers(1,ids,0); buffer=ids[0]
            GLES30.glGenBuffers(1,ids,0); instanceBuffer=ids[0]
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,buffer)
            listOf("p","n","c","optical","material").forEachIndexed { i,name ->
                val loc=GLES30.glGetAttribLocation(p,name)
                require(loc >= 0)
                GLES30.glEnableVertexAttribArray(loc)
                GLES30.glVertexAttribPointer(loc,if(i==3) 4 else 3,GLES30.GL_FLOAT,false,SPATIAL_VERTEX_FLOATS*4,if(i==4) 52 else i*12)
            }
            uniforms=listOf("eye","forward","right","up","aspect","motionPhase","glassGain","highlight","tanHalf").map { GLES30.glGetUniformLocation(p,it) }.toIntArray()
            lightUniforms=listOf("lightCount","lightPosition","lightColor").map { GLES30.glGetUniformLocation(p,it) }.toIntArray()
            offsetUniform=GLES30.glGetUniformLocation(p,"offset")
            placeAttribute=GLES30.glGetAttribLocation(p,"iPlace")
            segmentUniform=GLES30.glGetUniformLocation(p,"segmentMode")
            segmentAttributes=IntArray(6) { GLES30.glGetAttribLocation(p,"iSeg$it") }
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            program=p
            optics=runCatching { SpatialAndroidOptics(link(SPATIAL_OPTICS_VERTEX_SHADER,SPATIAL_OPTICS_FRAGMENT_SHADER)) }.getOrNull()
        } catch (_: Exception) { failed() }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0,0,width,height)
        viewportWidth=width.coerceAtLeast(1); viewportHeight=height.coerceAtLeast(1)
        aspect=viewportWidth.toFloat()/viewportHeight
    }

    override fun onDrawFrame(gl: GL10?) {
        val view=camera
        val pass=if(view!=null && program!=0) optics?.takeIf { it.begin(viewportWidth,viewportHeight) } else null
        GLES30.glClearColor(.043f,.188f,.220f,1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        if (view==null || program==0) return
        val current=mesh
        if (uploaded !== current) {
            if (current != null) {
                fun floats(data: FloatArray) = ByteBuffer.allocateDirect(data.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { it.put(data); it.flip() }
                // The world is about 40 MB: it goes to the GPU through one 2 MB buffer, a piece at a time, never as a second 40 MB copy beside it.
                fun uploadWorld(data: FloatArray) {
                    var at=0
                    while(at<data.size) {
                        val n=minOf(UPLOAD_CHUNK_FLOATS,data.size-at)
                        val chunk=uploadScratch.also { it.clear(); it.put(data,at,n); it.flip() }
                        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER,at*4,n*4,chunk)
                        at+=n
                    }
                }
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,buffer)
                if (moversOnlyChanged(uploaded, current)) {
                    // Only a clerk moved: rewrite the buffer's tail, not the world.
                    GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER,current.world.size*4,current.movers.size*4,floats(current.movers))
                } else {
                    GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER,(current.world.size+MOVER_RESERVE_FLOATS)*4,null,GLES30.GL_DYNAMIC_DRAW)
                    uploadWorld(current.world)
                    GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER,current.world.size*4,current.movers.size*4,floats(current.movers))
                }
                if (!moversOnlyChanged(uploaded, current)) {
                    // The far water's cells: a few shapes, drawn once for each place (see SpatialInstances).
                    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,instanceBuffer)
                    val places=current.instances.places
                    GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER,maxOf(places.size,4)*4,null,GLES30.GL_STATIC_DRAW)
                    if (places.isNotEmpty()) GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER,0,places.size*4,floats(places))
                    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,buffer)
                }
                templateVertices=current.instances.templateFloats/SPATIAL_VERTEX_FLOATS
                shapeTable=current.instances.table
                glassFrom=current.instances.glassFrom
                segmentFrom=current.instances.segmentFrom
                count=(current.world.size+current.movers.size)/SPATIAL_VERTEX_FLOATS
                worldVertices=current.world.size/SPATIAL_VERTEX_FLOATS
                glassVertices=current.glassFloats/SPATIAL_VERTEX_FLOATS
                moverCounts=current.moverCounts
            } else { count=0; worldVertices=0; glassVertices=0; templateVertices=0; shapeTable=IntArray(0); moverCounts=IntArray(0) }
            uploaded=current
        }
        GLES30.glUseProgram(program); GLES30.glBindVertexArray(vao)
        // The layout is specified again now that the buffer holds data (see the desktop renderer, where a layout given
        // only against the still-empty buffer at start-up drew nothing on Mesa).
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,buffer)
        listOf("p","n","c","optical","material").forEachIndexed { i,name ->
            val loc=GLES30.glGetAttribLocation(program,name)
            if(loc>=0) {
                GLES30.glEnableVertexAttribArray(loc)
                GLES30.glVertexAttribPointer(loc,if(i==3) 4 else 3,GLES30.GL_FLOAT,false,SPATIAL_VERTEX_FLOATS*4,if(i==4) 52 else i*12)
            }
        }
        val basis=view.basis()
        listOf(basis.eye,basis.forward,basis.right,basis.up).forEachIndexed { i,p ->
            GLES30.glUniform3f(uniforms[i],p.x,p.y,p.z)
        }
        GLES30.glUniform1f(uniforms[4],aspect)
        GLES30.glUniform1f(uniforms[8],view.tanHalf)
        GLES30.glUniform1f(uniforms[5],view.motionPhase)
        val params=view.optics()
        GLES30.glUniform1f(uniforms[6],0f)
        val picked=view.highlight
        GLES30.glUniform4f(uniforms[7],picked?.x ?: 0f,picked?.y ?: 0f,picked?.z ?: 0f,if(picked!=null) 1f else 0f)
        val signals=lights.take(MAX_SPATIAL_LIGHTS)
        GLES30.glUniform1i(lightUniforms[0],signals.size)
        if(signals.isNotEmpty()) {
            GLES30.glUniform4fv(lightUniforms[1],signals.size,FloatArray(signals.size*4) { k ->
                signals[k/4].let { l -> when(k%4) { 0->l.at.x; 1->l.at.y; 2->l.at.z; else->l.radius } } },0)
            GLES30.glUniform4fv(lightUniforms[2],signals.size,FloatArray(signals.size*4) { k ->
                signals[k/4].let { l -> when(k%4) { 0->l.red*l.strength; 1->l.green*l.strength; 2->l.blue*l.strength; else->0f } } },0)
        }
        // The world, where it is; then each mover at its own place this frame, local to the renderer.
        GLES30.glUniform3f(offsetUniform,0f,0f,0f)
        if (placeAttribute>=0) { GLES30.glDisableVertexAttribArray(placeAttribute); GLES30.glVertexAttrib4f(placeAttribute,0f,0f,0f,1f) }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES,templateVertices,worldVertices-glassVertices-templateVertices)
        drawShapes(glass=false)
        // The movers' counts are two halves: each mover's opaque vertices, then each mover's translucent ones (SpatialMoverMesh).
        val movers=moverCounts.size/2
        var first=worldVertices
        for (i in 0 until movers) {
            val n=moverCounts[i]; val at=offsets.getOrNull(i)
            if (at!=null && n>0) { GLES30.glUniform3f(offsetUniform,at.x,at.y,at.z); GLES30.glDrawArrays(GLES30.GL_TRIANGLES,first,n) }
            first+=n
        }
        GLES30.glUniform3f(offsetUniform,0f,0f,0f)
        val moverGlass=(movers until moverCounts.size).sumOf { moverCounts[it] }
        if (glassVertices>0 || moverGlass>0 || glassFrom<shapeTable.size/3) {
            // The translucent last: added to what is behind, depth-tested but never written.
            GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFuncSeparate(GLES30.GL_ONE,GLES30.GL_ONE,GLES30.GL_ONE,GLES30.GL_ZERO); GLES30.glDepthMask(false)
            GLES30.glUniform1f(uniforms[6],SPATIAL_GLASS_GAIN)
            if (glassVertices>0) GLES30.glDrawArrays(GLES30.GL_TRIANGLES,worldVertices-glassVertices,glassVertices)
            drawShapes(glass=true)
            for (i in movers until moverCounts.size) {
                val n=moverCounts[i]; val at=offsets.getOrNull(i-movers)
                if (at!=null && n>0) { GLES30.glUniform3f(offsetUniform,at.x,at.y,at.z); GLES30.glDrawArrays(GLES30.GL_TRIANGLES,first,n) }
                first+=n
            }
            GLES30.glUniform3f(offsetUniform,0f,0f,0f)
            GLES30.glUniform1f(uniforms[6],0f); GLES30.glDepthMask(true); GLES30.glDisable(GLES30.GL_BLEND)
        }
        pass?.finish(params.focusDepth,params.lensPx,params.maxRadiusPx,view.tanHalf)
    }

    /**
     * Each shape once for every place it has: the templates are the head of the world buffer, the places a buffer of their own. The shapes
     * before [glassFrom] are opaque and the rest translucent (the mycelium), each drawn in its own pass. The shapes from [segmentFrom] on
     * are tube segments, [SPATIAL_SEGMENT_FLOATS] floats an instance in six `vec4`s, drawn with `segmentMode` on; the others are four floats.
     */
    private fun drawShapes(glass: Boolean) {
        if (placeAttribute<0 || shapeTable.isEmpty()) return
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,instanceBuffer)
        var base=0
        for (k in 0 until shapeTable.size/3) {
            val n=shapeTable[k*3+2]
            val segment=k>=segmentFrom
            val stride=if (segment) SPATIAL_SEGMENT_FLOATS*4 else 16
            if ((k>=glassFrom)==glass && n>0) {
                if (segment && segmentUniform>=0 && segmentAttributes.all { it>=0 }) {
                    GLES30.glUniform1f(segmentUniform,1f)
                    segmentAttributes.forEachIndexed { i,at ->
                        GLES30.glEnableVertexAttribArray(at); GLES30.glVertexAttribDivisor(at,1)
                        GLES30.glVertexAttribPointer(at,4,GLES30.GL_FLOAT,false,stride,base+i*16)
                    }
                    GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES,shapeTable[k*3],shapeTable[k*3+1],n)
                    segmentAttributes.forEach { GLES30.glVertexAttribDivisor(it,0); GLES30.glDisableVertexAttribArray(it) }
                    GLES30.glUniform1f(segmentUniform,0f)
                } else if (!segment) {
                    GLES30.glEnableVertexAttribArray(placeAttribute); GLES30.glVertexAttribDivisor(placeAttribute,1)
                    GLES30.glVertexAttribPointer(placeAttribute,4,GLES30.GL_FLOAT,false,stride,base)
                    GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES,shapeTable[k*3],shapeTable[k*3+1],n)
                    GLES30.glVertexAttribDivisor(placeAttribute,0); GLES30.glDisableVertexAttribArray(placeAttribute)
                }
            }
            base+=n*stride
        }
        GLES30.glVertexAttrib4f(placeAttribute,0f,0f,0f,1f)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,buffer)
    }
}


/** Context-local color/depth target and a bounded depth-of-field pass. A failed target uses direct 3D. */
private class SpatialAndroidOptics(private val program: Int) {
    private var framebuffer=0
    private var textures=IntArray(2)
    private var width=0
    private var height=0
    private var ready=false
    private var previousFramebuffer=IntArray(1)
    private var previousViewport=IntArray(4)
    private val uniforms=listOf("sceneColor","sceneDepth","focusDepth","lensPx","maxRadius","tanHalf").map { GLES30.glGetUniformLocation(program,it) }.toIntArray()

    /** Preserve the drawable's framebuffer, especially GLJPanel's nonzero backing target. */
    fun begin(w: Int,h: Int): Boolean {
        GLES30.glGetIntegerv(GLES30.GL_DRAW_FRAMEBUFFER_BINDING,previousFramebuffer,0)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT,previousViewport,0)
        if(w!=width || h!=height) {
            releaseTargets()
            width=w;height=h
            try {
                val ids=IntArray(1)
                GLES30.glGenFramebuffers(1,ids,0);framebuffer=ids[0]
                GLES30.glGenTextures(2,textures,0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                fun allocate(id: Int,internal: Int,format: Int,type: Int,filter: Int) {
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,id)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_MIN_FILTER,filter)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_MAG_FILTER,filter)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_WRAP_S,GLES30.GL_CLAMP_TO_EDGE)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_WRAP_T,GLES30.GL_CLAMP_TO_EDGE)
                    GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D,0,internal,w,h,0,format,type,null)
                }
                allocate(textures[0],GLES30.GL_RGBA8,GLES30.GL_RGBA,GLES30.GL_UNSIGNED_BYTE,GLES30.GL_LINEAR)
                // The blur gathers from this chain's levels (see SPATIAL_OPTICS_FRAGMENT_SHADER), so a wide disc stays smooth with few taps.
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,textures[0])
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_MIN_FILTER,GLES30.GL_LINEAR_MIPMAP_LINEAR)
                allocate(textures[1],GLES30.GL_DEPTH_COMPONENT24,GLES30.GL_DEPTH_COMPONENT,GLES30.GL_UNSIGNED_INT,GLES30.GL_NEAREST)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,0)
                GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,framebuffer)
                GLES30.glFramebufferTexture2D(GLES30.GL_DRAW_FRAMEBUFFER,GLES30.GL_COLOR_ATTACHMENT0,GLES30.GL_TEXTURE_2D,textures[0],0)
                GLES30.glFramebufferTexture2D(GLES30.GL_DRAW_FRAMEBUFFER,GLES30.GL_DEPTH_ATTACHMENT,GLES30.GL_TEXTURE_2D,textures[1],0)
                ready=GLES30.glCheckFramebufferStatus(GLES30.GL_DRAW_FRAMEBUFFER)==GLES30.GL_FRAMEBUFFER_COMPLETE
            } catch(_: RuntimeException) { ready=false }
            if(!ready)releaseTargets()
        }
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,if(ready) framebuffer else previousFramebuffer[0])
        if(ready)GLES30.glViewport(0,0,w,h)
        return ready
    }

    fun finish(focusDepth: Float,lensPx: Float,maxRadius: Float,tanHalf: Float) {
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,previousFramebuffer[0])
        GLES30.glViewport(previousViewport[0],previousViewport[1],previousViewport[2],previousViewport[3])
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,textures[0])
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glUniform1i(uniforms[0],0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,textures[1])
        GLES30.glUniform1i(uniforms[1],1)
        GLES30.glUniform1f(uniforms[2],focusDepth);GLES30.glUniform1f(uniforms[3],lensPx);GLES30.glUniform1f(uniforms[4],maxRadius);GLES30.glUniform1f(uniforms[5],tanHalf)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES,0,3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,0);GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun releaseTargets() {
        if(framebuffer!=0)GLES30.glDeleteFramebuffers(1,intArrayOf(framebuffer),0)
        if(textures.any { it!=0 })GLES30.glDeleteTextures(2,textures,0)
        framebuffer=0;textures=IntArray(2);ready=false
    }
}

/** How many floats go to the GPU in one piece (2 MB). */
private const val UPLOAD_CHUNK_FLOATS = 512 * 1024

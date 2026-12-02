package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Portable vertex: XYZ, normal, RGB, optical anchor XYZ, blur multiplier, roughness, transmission, emission. */
internal const val SPATIAL_VERTEX_FLOATS = 16
internal const val SPATIAL_FOCAL_SCALE = .52f

/** Shared rendering basis and ray tests use the same perspective as all GPU backends. */
internal data class SpatialViewBasis(val eye: SpatialPoint, val forward: SpatialPoint, val right: SpatialPoint, val up: SpatialPoint)

internal fun SpatialRenderCamera.basis(): SpatialViewBasis {
    val forward = (gaze - eye).unit().takeUnless { it == SpatialPoint.Origin } ?: SpatialPoint(0f, 0f, -1f)
    val reference = if (abs(forward.y) > .999f) SpatialPoint(0f, 0f, 1f) else SpatialPoint(0f, 1f, 0f)
    val right = forward.cross(reference).unit()
    return SpatialViewBasis(eye, forward, right, right.cross(forward))
}

private fun dot(a: SpatialPoint, b: SpatialPoint): Float = a.x*b.x + a.y*b.y + a.z*b.z

/** Nearest positive intersection with a selectable organism's bounding sphere. */
internal fun SpatialRenderFrame.pick(camera: SpatialRenderCamera, x: Float, y: Float, aspect: Float): SpatialRenderBody? {
    if (!x.isFinite() || !y.isFinite() || !aspect.isFinite() || aspect <= 0f) return null
    val view = camera.basis()
    val ray = (view.forward + view.right*(x*aspect*SPATIAL_FOCAL_SCALE) + view.up*(y*SPATIAL_FOCAL_SCALE)).unit()
    var nearest = Float.POSITIVE_INFINITY
    var hit: SpatialRenderBody? = null
    val candidates = if (camera.memory) spores else bodies + spores
    for (body in candidates) {
        val d = spatialMotionPoint(body.position, camera.motionPhase) - view.eye
        val t = dot(d,ray)
        val radius = if (body.form == "Creature" || body.form == "ProgrammaticNeuron") body.radius * maxOf(spatialMorphology(body.seed).shape.x, spatialMorphology(body.seed).shape.y, spatialMorphology(body.seed).shape.z) else if (body.form == "Antagonist") body.radius * SPATIAL_ANTAGONIST_REACH else body.radius
        val disc = radius*radius - dot(d,d) + t*t
        if (disc < 0f) continue
        val near = t - sqrt(disc)
        val far = t + sqrt(disc)
        val at = if (near > 0f) near else far
        if (at > 0f && at < nearest) { nearest = at; hit = body }
    }
    return hit
}

/** The Antagonist is a long coil about its position, not a ball: it is picked and fitted by this many times its radius. */
internal const val SPATIAL_ANTAGONIST_REACH = 3.5f

/** Builds actual depth-tested world geometry, independent of camera, viewport and runtime. */
internal fun SpatialRenderFrame.triangles(): FloatArray = staticTriangles() + moverTriangles().vertices

/** Everything but the movers: the world, which only changes when the scene does. */
internal fun SpatialRenderFrame.staticTriangles(): FloatArray = staticMesh().vertices

/** The world's vertices, opaque first and the translucent [glassFloats] last (a surface draws those after everything, added to what is behind). */
internal class SpatialWorldMesh(val vertices: FloatArray, val glassFloats: Int)

internal fun SpatialRenderFrame.staticMesh(): SpatialWorldMesh {
    val builder = SpatialMeshBuilder(quality).apply {
        cords.forEach { cord -> cord(cord) }
        (bodies + spores).forEach(::organism)
        substrateSeed?.let { seed -> sky(); substrate(substrateLayout((bodies + spores).map { it.position }, seed), (bodies + spores).map { it.position }); deepSubstrate(substrateDeepLayout((bodies + spores).map { it.position }, seed, quality)); motes(seed) }
    }
    val vertices = builder.finish()
    return SpatialWorldMesh(vertices, builder.glassFloats)
}

/** The movers' vertices, one body after another, and how many vertices each has (for the renderer to draw each at its own place). */
/**
 * [counts] is two halves, one entry for each mover in each: how many opaque vertices it has, then how many translucent. The vertices are
 * every mover's opaque ones, then every mover's translucent ones, so a renderer draws the first half in the opaque pass and the second in the glass pass.
 */
internal class SpatialMoverMesh(val vertices: FloatArray, val counts: IntArray)

/** The movers alone, each built at the origin: a few thousand triangles each, built when the set of movers changes and never as they move. */
internal fun SpatialRenderFrame.moverTriangles(): SpatialMoverMesh {
    val builder = SpatialMeshBuilder()
    val opaque = ArrayList<Int>(); val translucent = ArrayList<Int>()
    for (body in movers) {
        val before = builder.vertexCount(); val glassBefore = builder.glassVertexCount()
        builder.organism(body)
        opaque += builder.vertexCount() - before; translucent += builder.glassVertexCount() - glassBefore
    }
    return SpatialMoverMesh(builder.finish(), (opaque + translucent).toIntArray())
}

private fun rgb(r: Float, g: Float, b: Float) = SpatialPoint(r,g,b)

private val bodyPalette = listOf(rgb(.12f,.62f,.57f),rgb(.28f,.42f,.85f),rgb(.55f,.24f,.75f),rgb(.12f,.67f,.83f),rgb(.8f,.39f,.2f))

/** Functional pigment follows declared agent function, not cosmetic ownership or a task label. */
private fun signalTint(signal: SpatialCellSignal): SpatialPoint = when(signal) {
    SpatialCellSignal.Excitatory -> rgb(.88f,.26f,.10f)
    SpatialCellSignal.Inhibitory -> rgb(.24f,.35f,.86f)
    SpatialCellSignal.Modulatory -> rgb(.10f,.67f,.59f)
    SpatialCellSignal.Unclassified -> rgb(.36f,.48f,.48f)
}

private fun bodyTint(b: SpatialRenderBody): SpatialPoint = when {
    b.form == "Nucleus" -> rgb(.29f,.22f,.39f)
    b.form == "Spore" -> when (b.state) {
        "Source" -> rgb(.32f,.66f,.8f)
        "Context" -> rgb(.1f,.85f,.65f)
        "Tag" -> rgb(.95f,.6f,.18f)
        "Phrase" -> rgb(.57f,.36f,.9f)
        "Summary" -> rgb(.4f,.7f,.95f)
        "Category" -> rgb(.9f,.36f,.3f)
        "Generalization" -> rgb(.9f,.7f,.32f)
        "Contrast" -> rgb(.95f,.28f,.55f)
        "Keeper" -> rgb(.95f,.85f,.53f)
        "Habit" -> rgb(.2f,.9f,.4f)
        "Procedure" -> rgb(.28f,.7f,.95f)
        else -> rgb(.2f,.7f,.65f)
    }
    b.state == "Failed" || b.form == "WitheredEgg" -> rgb(.5f,.12f,.18f)
    b.state == "Gate" -> rgb(.9f,.55f,.15f)
    b.genome != null -> signalTint(b.genome.pigment)
    else -> bodyPalette[(b.seed.toUInt() % bodyPalette.size.toUInt()).toInt()]
}

private fun cordTint(kind: String): SpatialPoint = when (kind) {
    "Neural" -> rgb(.15f,.54f,.62f)
    "Exploratory" -> rgb(.2f,.48f,.37f)
    "Reticulate" -> rgb(.32f,.3f,.62f)
    "Cord" -> rgb(.7f,.27f,.16f)
    "Memory" -> rgb(.28f,.58f,.34f)
    "Dependency" -> rgb(.18f,.36f,.5f)
    "Transfer" -> rgb(1f,.55f,.18f)
    // Tissue under attack by the Antagonist: inflamed; and burrowed into: swollen and dark.
    // A tether that waits for failure, or for any outcome, rather than success.
    "ConditionalFailure" -> rgb(.82f,.25f,.25f)
    "ConditionalAny" -> rgb(.95f,.8f,.25f)
    "Attacked" -> rgb(.62f,.1f,.1f)
    "Burrowed" -> rgb(.3f,.03f,.09f)
    else -> rgb(.15f,.5f,.46f)
}

internal const val SPATIAL_HAIR_ROUGHNESS = .38f

/** How strongly translucent geometry is added to the scene (the shader's `glassGain`). */
internal const val SPATIAL_GLASS_GAIN = .6f

/** Artist-tuned optical response, not task health, activity or agent identity. */
internal data class SpatialMaterial(val roughness: Float, val transmission: Float, val emission: Float)

internal object SpatialMaterials {
    val Solid = SpatialMaterial(.58f,0f,0f)
    val Membrane = SpatialMaterial(.23f,.72f,0f)
    val Tissue = SpatialMaterial(.27f,.58f,0f)
    val Cornea = SpatialMaterial(.09f,.16f,0f)
    /** A glowing iris: wet, and lit from within a little. */
    val Iris = SpatialMaterial(.12f,.1f,.55f)
    /** Hair is the one material of this roughness, which the vertex shader reads to let its tips lag behind the body's sway. */
    val Hair = SpatialMaterial(SPATIAL_HAIR_ROUGHNESS,.22f,0f)
    val Organelle = SpatialMaterial(.29f,.24f,2.1f)
    val Spore = SpatialMaterial(.32f,.32f,.35f)
    val Transfer = SpatialMaterial(.28f,.28f,.85f)
    /** The mycelium's faint glow. */
    val Mycelium = SpatialMaterial(.8f,0f,.05f)
    /** The bright highlight on a glassy eye. */
    val Catchlight = SpatialMaterial(.1f,0f,1.6f)
    /** A veil's membrane: rough, so it glows softly instead of catching a hard white highlight. */
    val Veil = SpatialMaterial(.7f,.3f,0f)
    /** The sky: one huge dome behind everything, which the shader paints with the water's haze instead of lighting. */
    val Sky = SpatialMaterial(.97f,0f,0f)
    /** Wet black chitin: the Antagonist's body. */
    val Slick = SpatialMaterial(.14f,.04f,0f)
    /** Pale enamel: its fangs. */
    val Enamel = SpatialMaterial(.3f,.1f,0f)
}

private class SpatialMeshBuilder(private val quality: SpatialQuality = SpatialQuality.Balanced) {
    private var data = FloatArray(8192)
    private var size = 0
    /** Translucent geometry (shells, haze, motes) is kept apart and joined after the opaque, so a surface can draw it last, glowing and unwritten to depth. */
    private var glassData = FloatArray(0)
    private var glassSize = 0
    private var glass = false
    /** How many floats at the end of the finished array are translucent. */
    var glassFloats = 0
        private set
    private val pi = PI.toFloat()
    private var opticalAnchor: SpatialPoint? = null
    private var opticalMultiplier = 1f
    private var surfaceMaterial = SpatialMaterials.Solid

    /** The vertices, exactly; the builder lets go of its working array first, so the world is held once, not twice. */
    fun finish(): FloatArray {
        val out = data.copyOf(size + glassSize)
        glassData.copyInto(out, size, 0, glassSize)
        glassFloats = glassSize
        data = FloatArray(0); size = 0; glassData = FloatArray(0); glassSize = 0
        return out
    }

    /** Builds [block] into the translucent range: added to what is behind, never written to depth. */
    private inline fun glassly(block: () -> Unit) { val before = glass; glass = true; block(); glass = before }

    /** How many vertices have been built so far. */
    fun vertexCount(): Int = size / SPATIAL_VERTEX_FLOATS

    /** How many translucent vertices have been built so far. */
    fun glassVertexCount(): Int = glassSize / SPATIAL_VERTEX_FLOATS

    private fun vertex(p: SpatialPoint, n: SpatialPoint, c: SpatialPoint, material: SpatialMaterial) {
        val anchor = opticalAnchor ?: p
        if (glass) {
            if (glassSize + SPATIAL_VERTEX_FLOATS > glassData.size) glassData = glassData.copyOf(maxOf(4096, glassData.size + glassData.size / 2))
            writeVertex(glassData, glassSize, p, n, c, anchor, material); glassSize += SPATIAL_VERTEX_FLOATS
        } else {
            if (size + SPATIAL_VERTEX_FLOATS > data.size) data = data.copyOf(maxOf(8192, data.size + data.size / 2))
            writeVertex(data, size, p, n, c, anchor, material); size += SPATIAL_VERTEX_FLOATS
        }
    }

    private fun writeVertex(a: FloatArray, at: Int, p: SpatialPoint, n: SpatialPoint, c: SpatialPoint, anchor: SpatialPoint, material: SpatialMaterial) {
        var i = at
        a[i++] = p.x; a[i++] = p.y; a[i++] = p.z
        a[i++] = n.x; a[i++] = n.y; a[i++] = n.z
        a[i++] = c.x; a[i++] = c.y; a[i++] = c.z
        a[i++] = anchor.x; a[i++] = anchor.y; a[i++] = anchor.z
        a[i++] = opticalMultiplier
        a[i++] = material.roughness; a[i++] = material.transmission; a[i] = material.emission
    }

    private fun triangle(a: Sample,b: Sample,c: Sample,color: SpatialPoint,material: SpatialMaterial = surfaceMaterial) {
        vertex(a.p,a.n,a.tint ?: color,material); vertex(b.p,b.n,b.tint ?: color,material); vertex(c.p,c.n,c.tint ?: color,material)
    }

    private data class Sample(val p: SpatialPoint,val n: SpatialPoint,val tint: SpatialPoint? = null)

    /**
     * Sculpted closed soma. The same directional function anchors its roots and sockets.
     * Cache grid vertices; finite-difference tangents follow the actual displaced surface,
     * including folds, rather than shading a smooth ellipsoid underneath the sculpt.
     */
    private fun sphere(center: SpatialPoint,radius: Float,color: SpatialPoint,seed: Int,form: String,
        detail: Int = 18,material: SpatialMaterial = surfaceMaterial,
        roots: List<SpatialPoint> = emptyList(),sockets: List<SpatialPoint> = emptyList()) {
        val phase=(seed.toUInt()%628u).toFloat()/100f
        val morph=spatialMorphology(seed)
        val shaped=form in listOf("Nucleus","Creature","ProgrammaticNeuron")
        val axes=if(shaped && form!="Nucleus") morph.shape else SpatialPoint(1f,1f,1f)
        val lobes=if(form=="Nucleus") 7 else morph.lobes
        val relief=if(form=="Nucleus") .26f else morph.relief
        fun offset(d: SpatialPoint)=if(shaped) spatialSomaOffset(d,axes,lobes,relief,phase,roots,sockets) else d
        fun sample(i: Int,j: Int): Sample {
            val phi=pi*i/detail
            val theta=pi*j/detail
            val d=when(i) {
                0 -> SpatialPoint(0f,1f,0f)
                detail -> SpatialPoint(0f,-1f,0f)
                else -> SpatialPoint(sin(phi)*cos(theta),cos(phi),sin(phi)*sin(theta))
            }
            val pos=offset(d)
            val normal=if(!shaped) d else {
                val side=d.cross(if(abs(d.y)>.9f) SpatialPoint(1f,0f,0f) else SpatialPoint(0f,1f,0f)).unit()
                val up=d.cross(side).unit()
                val du=offset((d+side*.002f).unit())-offset((d-side*.002f).unit())
                val dv=offset((d+up*.002f).unit())-offset((d-up*.002f).unit())
                du.cross(dv).unit().let { if(it==SpatialPoint.Origin) d else if(dot(it,d)<0f) it*(-1f) else it }
            }
            val warm=if(shaped) ((.12f-d.y)*.72f).coerceIn(0f,.78f) else 0f
            val grain=if(shaped) .88f+.12f*sin(d.x*19f+d.z*11f+phase)*sin(d.y*17f) else 1f
            val tint=(color*(1f-warm)+rgb(.97f,.29f,.105f)*warm)*grain
            return Sample(center+pos*radius,normal,tint)
        }
        val rings=List(detail+1) { i -> List(detail*2) { j -> sample(i,j) } }
        for(i in 0 until detail) for(j in 0 until detail*2) {
            val k=(j+1)%(detail*2)
            val a=rings[i][j];val b=rings[i+1][j];val c=rings[i+1][k];val d=rings[i][k]
            triangle(a,b,c,color,material);triangle(a,c,d,color,material)
        }
    }

    /** Transport one ring frame along the whole curve, sharing joints rather than leaving cracks. */
    fun tube(points: List<SpatialPoint>, width: Float, color: SpatialPoint, sides: Int = 7, material: SpatialMaterial = surfaceMaterial, tintAt: ((Float) -> SpatialPoint)? = null, profile: (Float) -> Float = { 1f }) {
        if (width <= 0f || !width.isFinite()) return
        val path = mutableListOf<SpatialPoint>()
        for (p in points) if (p.finite() && (path.isEmpty() || (p-path.last()).length() > .00001f)) path += p
        if (path.size < 2) return
        var right = SpatialPoint.Origin
        val rings = path.mapIndexed { i,p ->
            val incoming = if (i > 0) (p-path[i-1]).unit() else SpatialPoint.Origin
            val outgoing = if (i < path.lastIndex) (path[i+1]-p).unit() else SpatialPoint.Origin
            val tangent = (incoming+outgoing).unit().takeUnless { it == SpatialPoint.Origin } ?: outgoing
            val projected = (right-tangent*dot(right,tangent)).unit()
            right = if (projected != SpatialPoint.Origin) projected else tangent.cross(
                if (abs(tangent.y) > .9f) SpatialPoint(1f,0f,0f) else SpatialPoint(0f,1f,0f)).unit()
            val up = right.cross(tangent)
            List(sides) { j ->
                val angle = 2f*pi*j/sides
                val n = right*cos(angle)+up*sin(angle)
                Sample(p+n*(width*profile(i.toFloat()/path.lastIndex)),n,tintAt?.invoke(i.toFloat()/path.lastIndex))
            }
        }
        for (i in 1 until rings.size) for (j in 0 until sides) {
            val k = (j+1)%sides
            val a = rings[i-1][j]; val b = rings[i][j]; val c = rings[i][k]; val d = rings[i-1][k]
            triangle(a,b,c,color,material); triangle(a,c,d,color,material)
        }
    }

    /**
     * The deep field: far cells of every size and hue, with little detail (the optics blur them a great deal) and no fringe, a few embers
     * in each, so the water behind the colony is layered with soft shapes. See [substrateDeepLayout].
     */
    fun deepSubstrate(cells: List<SubstrateCell>) {
        opticalAnchor = null; opticalMultiplier = 1f
        val detail = 6
        for (cell in cells) {
            val anatomy = substrateAnatomy(cell.id)
            val body = deepHue(cell)
            fun at(d: SpatialPoint) = cell.position + substrateSurface(cell.id, d, anatomy) * cell.size
            fun dir(i: Int, j: Int): SpatialPoint {
                val phi = pi * i / detail; val theta = pi * j / detail
                return when (i) { 0 -> SpatialPoint(0f,1f,0f); detail -> SpatialPoint(0f,-1f,0f); else -> SpatialPoint(sin(phi)*cos(theta), cos(phi), sin(phi)*sin(theta)) }
            }
            val rings = List(detail + 1) { i -> List(detail * 2) { j -> val d = dir(i, j); Sample(at(d), d, body) } }
            for (i in 0 until detail) for (j in 0 until detail * 2) {
                val k = (j + 1) % (detail * 2)
                val a = rings[i][j]; val b = rings[i + 1][j]; val c = rings[i + 1][k]; val d = rings[i][k]
                triangle(a, b, c, body, SpatialMaterials.Membrane); triangle(a, c, d, body, SpatialMaterials.Membrane)
            }
            for (organ in anatomy.organs.take(3)) {
                val center = cell.position + substrateSurface(cell.id, organ.direction, anatomy) * (cell.size * .96f)
                sphere(center, cell.size * organ.radius, if (organ.ember) rgb(1f,.608f,.408f) else rgb(.396f,.757f,.831f), cell.id * 7, "Pocket", 6, SpatialMaterials.Organelle)
            }
        }
    }

    /**
     * The water, after the keeper's references: suspended motes in three size bands, each a small glowing octahedron, the smallest sharp
     * (sparks), and the larger ones soft, round and out of focus (orange bokeh). Nothing is wrapped round anything: no bubbles, no shells.
     */
    fun motes(seed: Int = 0) {
        opticalMultiplier = 1f; glass = true
        val ember = rgb(.93f,.58f,.43f); val aqua = rgb(.50f,.73f,.75f); val violet = rgb(.30f,.18f,.50f)
        val radii = floatArrayOf(.03f, .07f, .14f)
        val blur = floatArrayOf(0f, 1.6f, 3.2f)
        for (band in 0..2) for (mote in substrateMotes(band, quality)) {
            val r = radii[band]; val c = mote.position
            opticalAnchor = if (band == 0) null else c
            opticalMultiplier = blur[band].coerceAtLeast(1f)
            if (band == 2) { sphere(c, r, (if (mote.ember) ember else violet) * .75f, mote.position.x.toInt() + 3, "Eye", 8, SpatialMaterials.Organelle); continue }
            val top = Sample(c + SpatialPoint(0f,r,0f), SpatialPoint(0f,1f,0f)); val bottom = Sample(c + SpatialPoint(0f,-r,0f), SpatialPoint(0f,-1f,0f))
            val ring = List(4) { k -> val a = pi / 2f * k; val d = SpatialPoint(cos(a), 0f, sin(a)); Sample(c + d * r, d) }
            for (k in 0 until 4) {
                val a = ring[k]; val b = ring[(k + 1) % 4]
                triangle(top, a, b, if (mote.ember) ember else aqua, SpatialMaterials.Organelle)
                triangle(bottom, b, a, if (mote.ember) ember else aqua, SpatialMaterials.Organelle)
            }
        }
        // Large soft discs of colour, far and wide: the bokeh that fills the references' backgrounds. The widest blur there is.
        for (disc in substrateBokeh(quality, seed)) {
            opticalAnchor = disc.position; opticalMultiplier = 4f
            val colour = glowing(BOKEH_COLORS[disc.hue], disc.glow)
            sphere(disc.position, disc.radius, colour, disc.hue * 31 + disc.position.x.toInt(), "Eye", 6, SpatialMaterials.Organelle)
            // A light that burns has a hot heart, paler and smaller, as the orange discs of the references do.
            if (disc.glow > 1.05f) sphere(disc.position, disc.radius * .5f, glowing(colour, 1.5f), disc.hue * 17 + disc.position.y.toInt(), "Eye", 6, SpatialMaterials.Organelle)
        }
        glass = false
    }

    /**
     * The water behind everything: a huge dome, never lit or fogged. The shader paints it from the view direction (teal above, a violet and
     * pink haze below, in soft blotches), so the far water is not one flat colour.
     */
    fun sky() {
        opticalAnchor = null; opticalMultiplier = 0f
        surfaceMaterial = SpatialMaterials.Sky
        sphere(SpatialPoint.Origin, 160f, rgb(.06f, .23f, .27f), 1, "Eye", 12, SpatialMaterials.Sky)
    }

    /** The peripheral biosphere (SpatialSubstrate.kt): cells with luminous organs and swept tendrils, far out and out of focus. */
    fun substrate(cells: List<SubstrateCell>, exclusions: List<SpatialPoint>) {
        opticalAnchor = null; opticalMultiplier = 1f
        val teal = rgb(.133f,.369f,.447f); val pink = rgb(.659f,.310f,.471f)
        val fringe = mapOf(SubstratePigment.Teal to rgb(.22f,.553f,.60f), SubstratePigment.Coral to rgb(.812f,.443f,.361f), SubstratePigment.Violet to rgb(.459f,.333f,.678f))
        val cinematic = quality == SpatialQuality.Cinematic
        val detail = if (cinematic) 14 else 10
        for (cell in cells) {
            val anatomy = substrateAnatomy(cell.id)
            fun at(d: SpatialPoint) = cell.position + substrateSurface(cell.id, d, anatomy) * cell.size
            fun dir(i: Int, j: Int): SpatialPoint {
                val phi = pi * i / detail; val theta = pi * j / detail
                return when (i) { 0 -> SpatialPoint(0f,1f,0f); detail -> SpatialPoint(0f,-1f,0f); else -> SpatialPoint(sin(phi)*cos(theta), cos(phi), sin(phi)*sin(theta)) }
            }
            val rings = List(detail + 1) { i -> List(detail * 2) { j ->
                val d = dir(i, j)
                val side = d.cross(if (abs(d.y) > .9f) SpatialPoint(1f,0f,0f) else SpatialPoint(0f,1f,0f)).unit()
                val up = d.cross(side).unit()
                val du = at((d + side * .002f).unit()) - at((d - side * .002f).unit())
                val dv = at((d + up * .002f).unit()) - at((d - up * .002f).unit())
                val n = du.cross(dv).unit().let { if (it == SpatialPoint.Origin) d else if (dot(it, d) < 0f) it * (-1f) else it }
                val warmth = (max(0f, -d.y) * .55f + .18f * sin(d.x * 8f + d.z * 5f + anatomy.phase).let { it * it }).coerceIn(0f, 1f)
                Sample(at(d), n, teal * (1f - warmth) + pink * warmth)
            } }
            for (i in 0 until detail) for (j in 0 until detail * 2) {
                val k = (j + 1) % (detail * 2)
                val a = rings[i][j]; val b = rings[i + 1][j]; val c = rings[i + 1][k]; val d = rings[i][k]
                triangle(a, b, c, teal, SpatialMaterials.Membrane); triangle(a, c, d, teal, SpatialMaterials.Membrane)
            }
            for (organ in anatomy.organs) {
                val center = cell.position + substrateSurface(cell.id, organ.direction, anatomy) * (cell.size * .96f)
                sphere(center, cell.size * organ.radius, if (organ.ember) rgb(1f,.608f,.408f) else rgb(.396f,.757f,.831f), cell.id * 7, "Pocket", 8, SpatialMaterials.Organelle)
            }
            for (tendril in substrateFringe(cell, exclusions, if (cinematic) 6 else 4)) {
                val color = teal * .5f + fringe.getValue(tendril.pigment) * .5f
                val ratio = tendril.tipRadius / tendril.radius
                tube(catmullRom(tendril.points, 4), tendril.radius, color, 5, SpatialMaterials.Tissue) { t -> 1f - t * (1f - ratio) }
            }
        }
    }

    /**
     * A functional link as a stalk, like the ones the creatures hang from in the keeper's references: one thin, seamless tube that flares
     * into a funnel where it joins each creature, thins to a thread between them, and runs from teal at the dependency's start to orange
     * at its end (a transfer, which carries something, is orange throughout). Nothing is wrapped around it.
     */
    private fun axon(c: SpatialRenderCord) {
        val phase = (c.points.firstOrNull()?.let { it.x*2f+it.z*3f } ?: 0f)
        val teal = rgb(.12f,.55f,.54f); val warm = rgb(.78f,.30f,.14f)
        val transfer = c.kind == "Transfer"
        tube(c.points,c.width,cordTint(c.kind),12,if (transfer) SpatialMaterials.Transfer else SpatialMaterials.Membrane,{ u ->
            if (transfer) mix(warm, rgb(1f,.55f,.18f), u) else mix(teal, warm, ease(.35f,1f,u))
        }) { u ->
            val ends = (1f - sin(pi*u).coerceAtLeast(0f).pow(.5f))
            .42f + 2.6f*ends*ends + .08f*sin(u*9f+phase)
        }
    }

    /**
     * The memory network, after the keeper's references: thin orange-gold hyphae that follow each real association (so the web has the
     * shape of the data), beaded where they bend, with a violet-pink fuzz of fine hairs along them and a few glowing beads that sit in the
     * background. No spore is drawn in it. Added light, never solid.
     */
    private fun mycelium(c: SpatialRenderCord) {
        if (c.points.size < 2) return
        val gold = rgb(.4f,.17f,.02f); val bead = rgb(.45f,.24f,.05f); val fuzz = rgb(.22f,.08f,.22f)
        glassly {
            tube(c.points, c.width * .22f, gold, 3, SpatialMaterials.Mycelium)
            val cinematic = quality == SpatialQuality.Cinematic
            val every = if (cinematic) .4f else .7f
            val seed = (c.points.first().x * 977f + c.points.first().z * 131f).toInt()
            // Beaded joints, where the hypha bends.
            for (p in c.points.drop(1).dropLast(1)) speck(p, .012f + c.width * .1f, bead)
            var carried = (substrateNoise(seed) * every)
            var count = 0
            for ((a, b) in c.points.zipWithNext()) {
                val span = (b - a).length()
                var at = every - carried
                while (at < span) {
                    val k = at / span
                    val n = (seed + (at * 100f).toInt())
                    val here = a + (b - a) * k
                    // A tuft of fine violet-pink hairs leaning off the strand, on every other stop.
                    if (count++ % 6 == 0) {
                        val d = SpatialPoint(substrateNoise(n) - .5f, substrateNoise(n + 1) - .5f, substrateNoise(n + 2) - .5f).unit()
                        tube(listOf(here, here + d * .07f + SpatialPoint(0f, .02f, 0f), here + d * .13f), c.width * .05f, fuzz, 3, SpatialMaterials.Mycelium) { 1f - it * .8f }
                    } else if (substrateNoise(n + 4) > .93f) {
                        speck(here, .008f + c.width * .07f, bead)
                    }
                    at += every * (.6f + .8f * substrateNoise(n + 3))
                }
                carried = (carried + span) % every
            }
        }
    }

    /** A single small octahedron of light. */
    private fun speck(c: SpatialPoint, r: Float, color: SpatialPoint) {
        val top = Sample(c + SpatialPoint(0f,r,0f), SpatialPoint(0f,1f,0f)); val bottom = Sample(c + SpatialPoint(0f,-r,0f), SpatialPoint(0f,-1f,0f))
        val ring = List(4) { k -> val a = pi / 2f * k; val d = SpatialPoint(cos(a), 0f, sin(a)); Sample(c + d * r, d) }
        for (k in 0 until 4) {
            val a = ring[k]; val b = ring[(k + 1) % 4]
            triangle(top, a, b, color, SpatialMaterials.Mycelium); triangle(bottom, b, a, color, SpatialMaterials.Mycelium)
        }
    }

    /** Decorative tissue is sculpted independently of logical dependency and transfer overlays. */
    fun cord(c: SpatialRenderCord) {
        opticalAnchor = null
        opticalMultiplier = spatialBlurScale(c.blurScale)
        surfaceMaterial = when(c.kind) {
            "Transfer" -> SpatialMaterials.Transfer
            "Dependency", "Memory" -> SpatialMaterials.Solid
            "Attacked", "Burrowed" -> SpatialMaterials.Membrane
            else -> SpatialMaterials.Tissue
        }
        if (c.kind == "Memory") {
            mycelium(c)
            return
        }
        if (c.kind == "Dependency" || c.kind == "Transfer") {
            axon(c)
            return
        }
        if (c.kind == "ConditionalFailure" || c.kind == "ConditionalAny") {
            // Dashed: every other stretch of the strand, in the colour of what it waits for.
            for (i in 0 until c.points.size - 1 step 2) tube(listOf(c.points[i], c.points[i + 1]), c.width * 1.15f, cordTint(c.kind), 6)
            return
        }
        if (c.kind == "Attacked") {
            // Inflamed: thicker, uneven where it has been bitten.
            tube(c.points,c.width*2.4f,cordTint(c.kind),10) { u -> 1f+.35f*sin(pi*u*5f)*sin(pi*u) }
            return
        }
        if (c.kind == "Burrowed") {
            // Swollen where the Antagonist lies inside it.
            tube(c.points,c.width*2.6f,cordTint(c.kind),12) { u -> 1f+1.1f*sin(pi*u)*sin(pi*u) }
            return
        }
        val phase = (c.points.firstOrNull()?.let { it.x*2f+it.z*3f } ?: 0f)
        tube(c.points,c.width*2.1f,cordTint(c.kind),9) { spatialNeuriteProfile(it,phase) }
        if (c.points.size < 3) return
        for (strand in 0..1) {
            val path = c.points.mapIndexed { i,p ->
                val t = i.toFloat()/c.points.lastIndex
                val envelope = sin(pi*t)*c.width*.65f
                p+SpatialPoint(cos(t*19f+phase+strand*pi),sin(t*19f+phase+strand*pi),0f)*envelope
            }
            tube(path,c.width*.18f,if (strand==0) rgb(.72f,.22f,.09f) else rgb(.22f,.36f,.88f),5) { spatialNeuriteProfile(it,phase) }
        }
    }

    private fun direction(rng: Random): SpatialPoint {
        val y = rng.nextFloat()*2f-1f
        val angle = rng.nextFloat()*2f*pi
        val radial = sqrt((1f-y*y).coerceAtLeast(0f))
        return SpatialPoint(cos(angle)*radial,y,sin(angle)*radial)
    }

    /** Convex iris with radially varying pigment, a dark pupil and an irregular wet eyelid. */
    private fun eye(center: SpatialPoint,d: SpatialPoint,r: Float,seed: Int,membrane: SpatialPoint,
        socket: ((SpatialPoint) -> SpatialPoint)? = null) {
        val phase=(seed.toUInt()%628u).toFloat()/100f
        val side=d.cross(if(abs(d.y)>.9f) SpatialPoint(1f,0f,0f) else SpatialPoint(0f,1f,0f)).unit()
        val up=side.cross(d)
        // The iris is part of what is generated, so it varies with the seed: orange, red, teal or violet.
        val iris=when((seed.toUInt()%4u).toInt()) {
            0 -> rgb(.94f,.29f,.065f)
            1 -> rgb(.88f,.17f,.25f)
            2 -> rgb(.13f,.62f,.69f)
            else -> rgb(.56f,.23f,.69f)
        }
        val globe=center+d*(r*(if(socket!=null) -.16f else .26f))
        sphere(globe,r,membrane,seed,"Eye",16,SpatialMaterials.Cornea)
        val pupil=.31f+.07f*sin(phase*2f)
        fun sample(t: Float,angle: Float): Sample {
            val radial=side*cos(angle)+up*sin(angle)
            val n=(d*sqrt((1f-t*t).coerceAtLeast(0f))+radial*t).unit()
            val shade=when {
                t<=pupil -> rgb(.012f,.025f,.038f)
                t>=.82f -> rgb(.16f,.065f,.09f)
                else -> iris*(.69f+.31f*sin(angle*37f+phase+t*13f).let { it*it })
            }
            return Sample(globe+n*(r*1.035f),n,shade)
        }
        val bands=floatArrayOf(0f,pupil*.94f,pupil+.015f,.57f,.79f,.88f)
        val lid=mutableListOf<SpatialPoint>()
        for(j in 0..48) {
            val angle=2f*pi*j/48
            val (opening,height)=spatialEyelidProfile(angle,phase)
            lid+=globe+(side*cos(angle)+up*sin(angle))*(r*opening)+d*(r*height)
            if(j==48) continue
            val next=2f*pi*(j+1)/48
            for(i in 0 until bands.lastIndex) {
                val a=sample(bands[i],angle); val b=sample(bands[i+1],angle)
                val c=sample(bands[i+1],next); val e=sample(bands[i],next)
                triangle(a,b,c,iris,SpatialMaterials.Iris); triangle(a,c,e,iris,SpatialMaterials.Iris)
            }
        }
        if(socket!=null) {
            // A fleshy annular skirt blends the irregular opening into the actual soma.
            // The outer ring lies just inside the sculpt, so it never floats above the body.
            val collar=List(4) { ring ->
                val t=ring/3f
                List(48) { j ->
                    val angle=2f*pi*j/48
                    val radial=side*cos(angle)+up*sin(angle)
                    val outer=socket(center+radial*(r*1.48f))
                    val inner=lid[j]
                    val p=outer+(inner-outer)*t+d*(r*.13f*sin(pi*t))
                    val n=(radial*(.68f-.36f*t)+d*(.5f+.5f*t)).unit()
                    val tint=membrane*(1f-.25f*t)+rgb(.76f,.20f,.07f)*(.25f*t)
                    Sample(p,n,tint)
                }
            }
            for(i in 0 until collar.lastIndex) for(j in 0 until 48) {
                val k=(j+1)%48
                val a=collar[i][j];val b=collar[i+1][j];val c=collar[i+1][k];val e=collar[i][k]
                triangle(a,b,c,membrane,SpatialMaterials.Membrane)
                triangle(a,c,e,membrane,SpatialMaterials.Membrane)
            }
        }
        tube(lid,r*.085f,membrane,6)
    }

    /**
     * A memory clerk: a water bear. A plump, translucent, segmented body on four pairs of stubby claw-tipped legs, a blunt head with a
     * round mouth, a small way off the ground it hauls spores over. Pale, so it reads against the network's dark and warm greens.
     */
    // ---- The agents, from the keeper's references: a small wet bulb on one long thin stalk, big glassy eyes, sparse curling hair. ----

    private fun mix(a: SpatialPoint, b: SpatialPoint, t: Float) = a + (b - a) * t.coerceIn(0f, 1f)
    private fun ease(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    /** One hair: a hair-thin filament that curls and drifts the way the creature's wind blows, sometimes forking once. */
    private fun filament(root: SpatialPoint, dir: SpatialPoint, length: Float, curl: Float, wind: SpatialPoint, rng: Random, width: Float, color: SpatialPoint, fork: Boolean = true) {
        val points = ArrayList<SpatialPoint>()
        var p = root; var d = dir.unit(); points += p
        val steps = 7
        for (k in 1..steps) {
            d = (d + SpatialPoint(rng.nextFloat() - .5f, rng.nextFloat() - .5f, rng.nextFloat() - .5f) * curl + wind * .16f).unit()
            p += d * (length / steps); points += p
            if (fork && k == 3 && rng.nextFloat() < .7f) {
                val side = (d + SpatialPoint(rng.nextFloat() - .5f, rng.nextFloat() - .5f, rng.nextFloat() - .5f) * 1.4f).unit()
                filament(p, side, length * .5f, curl, wind, rng, width * .7f, color, fork = false)
            }
        }
        tube(points, width, color, 3, SpatialMaterials.Hair) { u -> 1f - .85f * u }
        // Most hairs end in a tiny glassy droplet, like dew on a thread.
        if (rng.nextFloat() < .6f) sphere(points.last(), width * 2.6f, color * 1.25f, 1, "Eye", 4, SpatialMaterials.Spore)
    }

    /**
     * A veil: a crinkled, translucent wing of membrane flaring from a body's side, violet-pink and teal, rippling as it spreads. Drawn as
     * added light (face culling is off, so one winding is seen from both sides).
     */
    private fun veil(root: SpatialPoint, out: SpatialPoint, up: SpatialPoint, width: Float, length: Float, phase: Float, tintA: SpatialPoint, tintB: SpatialPoint) {
        val tangent = out.cross(up).unit()
        fun at(u: Float, v: Float): SpatialPoint =
            root + out * (length * v) + tangent * ((u - .5f) * width * (.3f + .9f * v)) +
                up * (length * .25f * v * v + length * .09f * v * sin(u * 11f + v * 6f + phase))
        val nu = 8; val nv = 6
        fun sample(i: Int, j: Int): Sample {
            val u = i.toFloat() / nu; val v = j.toFloat() / nv
            val du = (at((u + .02f).coerceAtMost(1f), v) - at((u - .02f).coerceAtLeast(0f), v)); val dv = (at(u, (v + .02f).coerceAtMost(1f)) - at(u, (v - .02f).coerceAtLeast(0f)))
            return Sample(at(u, v), du.cross(dv).unit())
        }
        glassly {
            for (i in 0 until nu) for (j in 0 until nv) {
                val a = sample(i, j); val b = sample(i + 1, j); val c = sample(i + 1, j + 1); val d = sample(i, j + 1)
                val col = mix(tintA, tintB, (i + j * .5f) / (nu + nv * .5f)) * (.16f + .14f * j / nv)
                triangle(a, b, c, col, SpatialMaterials.Veil); triangle(a, c, d, col, SpatialMaterials.Veil)
            }
        }
    }

    private fun agent(b: SpatialRenderBody) {
        // Inherited anatomy: the configuration seed shapes the body and eyes, the arbor seed the hair, the tail seed the stalk; the genome's
        // functional pigment and accent are the colours of the hair.
        val rng = Random(b.genome?.configurationSeed ?: b.seed)
        val arborRng = Random(b.genome?.arborSeed ?: b.seed)
        val tailRng = Random(b.genome?.tailSeed ?: b.seed)
        val pigment = b.genome?.pigment?.let(::signalTint); val accent = b.genome?.accent?.let(::signalTint)
        val r = b.radius * 1.5f; val c = b.position
        val variant = (b.seed.toUInt() % 4u).toInt() // 0 pear, 1 saucer, 2 cluster, 3 twin-eyed
        val phase = (b.seed.toUInt() % 628u).toFloat() / 100f
        // Colour is generated per creature (see agentColors): a skin from the family, a belly and hair that burn in pops of orange, red, magenta,
        // gold or pink, and a cool pop of cyan, electric blue or violet, none of them the same from one creature to the next.
        val colors = agentColors(b.seed)
        val skin = colors.skin; val warm = colors.pop; val ember = colors.second; val cyan = colors.cool
        val belly = if (variant == 2) warm else colors.belly
        val windAngle = rng.nextFloat() * 2f * pi
        val wind = SpatialPoint(cos(windAngle), .25f, sin(windAngle)).unit()
        surfaceMaterial = SpatialMaterials.Membrane

        // The spine runs from the top of the bulb down the stalk; the skin is one surface swept along it, so bulb and stalk are one piece.
        val bulbTop = r * (if (variant == 1) .5f else 1.05f)
        val bulbHeight = r * (if (variant == 1) 1.0f else 2.1f)
        val stalkLength = r * (2.4f + 2.2f * tailRng.nextFloat())
        val bendX = (tailRng.nextFloat() - .5f) * 2.2f; val bendZ = (tailRng.nextFloat() - .5f) * 2f
        val bulbRings = 16; val stalkRings = 40
        val spine = ArrayList<SpatialPoint>(); val radius = ArrayList<Float>(); val tint = ArrayList<SpatialPoint>()
        val bulbR = r * when (variant) { 1 -> 1.2f; 2 -> 1.05f; else -> .95f }
        val neck = r * .20f
        for (i in 0..bulbRings) {
            val w = i.toFloat() / bulbRings
            spine += c + SpatialPoint(0f, bulbTop - bulbHeight * w, 0f)
            val dome = if (w < .5f) sqrt((1f - ((.5f - w) / .5f) * ((.5f - w) / .5f)).coerceAtLeast(0f)) else 1f
            val taper = if (w < .5f) 1f else (1f - ease(.5f, 1f, w).pow(if (variant == 1) .6f else .85f)) * (1f - neck / bulbR) + neck / bulbR
            radius += (bulbR * dome * taper * (1f + .04f * sin(w * 9f + phase))).coerceAtLeast(.02f * r)
            tint += mix(skin, belly, ease(.4f, 1f, w) * .9f)
        }
        for (j in 1..stalkRings) {
            val s = j.toFloat() / stalkRings
            val sway = SpatialPoint(r * bendX * sin(s * pi * 1.7f) * s * 1.6f, 0f, r * bendZ * sin(s * pi * 1.2f) * s * 1.2f)
            spine += c + SpatialPoint(0f, bulbTop - bulbHeight - stalkLength * s, 0f) + sway
            radius += (neck * (1f - s).pow(1.7f) * (1f + .3f * sin(s * 11f + phase) * (1f - s)) + .012f * r)
            tint += mix(belly, ember, ease(.15f, 1f, s) * .95f)
        }
        tube(spine, 1f, skin, 22, SpatialMaterials.Membrane, { u -> tint[(u * (tint.size - 1)).toInt().coerceIn(0, tint.size - 1)] }) { u -> radius[(u * (radius.size - 1)).toInt().coerceIn(0, radius.size - 1)] }
        fun surfacePoint(angle: Float, w: Float): SpatialPoint {
            val i = (w * bulbRings).toInt().coerceIn(0, bulbRings)
            return spine[i] + SpatialPoint(cos(angle), 0f, sin(angle)) * radius[i]
        }
        fun outward(angle: Float, w: Float): SpatialPoint {
            val i = (w * bulbRings).toInt().coerceIn(1, bulbRings - 1)
            val slope = (radius[i + 1] - radius[i - 1]) / (bulbHeight / bulbRings * 2f)
            return (SpatialPoint(cos(angle), 0f, sin(angle)) + SpatialPoint(0f, slope, 0f)).unit()
        }
        val face = pi / 2f + (rng.nextFloat() - .5f) * 1.8f
        // Small bead swellings along the stalk, like drops strung on a thread.
        for (j in listOf(9, 19, 29)) {
            val i = bulbRings + j
            sphere(spine[i], radius[i] * 1.9f + .01f * r, glowing(mix(belly, ember, .8f), 1.15f), b.seed + j, "Eye", 8, SpatialMaterials.Membrane)
        }
        // Veils: crinkled translucent wings, on every saucer and on about a third of the others.
        if (variant == 1 || (b.seed.toUInt() % 3u) == 0u) {
            val violet = mix(colors.second, cyan, .5f); val aqua = mix(skin, cyan, .4f)
            for (k in listOf(-1f, 1f)) {
                val a = face + k * (pi / 2f + .25f * (rng.nextFloat() - .5f))
                val root = surfacePoint(a, if (variant == 1) .5f else .4f)
                val out = outward(a, .45f)
                veil(root, SpatialPoint(out.x, out.y * .3f + .15f, out.z).unit(), SpatialPoint(0f, 1f, 0f), r * (.9f + .4f * rng.nextFloat()), r * (1.0f + .5f * rng.nextFloat()), rng.nextFloat() * 6f, violet, aqua)
            }
        }

        // Eyes: large and glassy, in a fleshy lid, each with a bright catchlight.
        fun catchlight(at: SpatialPoint, d: SpatialPoint, eyeRadius: Float) {
            val up = SpatialPoint(0f, 1f, 0f); val side = d.cross(up).unit().let { if (it == SpatialPoint.Origin) SpatialPoint(1f, 0f, 0f) else it }
            sphere(at + (d * .86f + up * .38f + side * .22f).unit() * (eyeRadius * 1.0f), eyeRadius * .1f, rgb(.85f, 1f, 1f), 7, "Eye", 6, SpatialMaterials.Catchlight)
        }
        when (variant) {
            3 -> for (k in listOf(-.5f, .5f)) {
                val a = face + k; val d = outward(a, .46f); val er = r * .34f
                eye(surfacePoint(a, .46f), d, er, rng.nextInt(), skin); catchlight(surfacePoint(a, .46f) + d * (er * .26f), d, er)
            }
            2 -> for (k in 0 until 5) {
                val a = face + k * 1.25f + rng.nextFloat() * .3f; val w = .28f + .5f * ((k * 37 % 5) / 5f); val d = outward(a, w); val sp = surfacePoint(a, w); val er = r * (.13f + .05f * (k % 2))
                val ring = List(25) { j -> val t = 2f * pi * j / 24f; val side = d.cross(SpatialPoint(0f, 1f, 0f)).unit(); val up = side.cross(d); sp + d * (er * .1f) + (side * cos(t) + up * sin(t)) * (er * 1.45f) }
                tube(ring, er * .3f, mix(warm, cyan, .15f), 6, SpatialMaterials.Membrane)
                eye(sp, d, er, rng.nextInt(), warm)
            }
            else -> { val d = outward(face, .42f); val er = r * (.38f + .1f * rng.nextFloat()); eye(surfacePoint(face, .42f), d, er, rng.nextInt(), skin); catchlight(surfacePoint(face, .42f) + d * (er * .26f), d, er) }
        }
        // Periscope eyes: thin curved stalks ending in a small bead of an eye.
        repeat(if (variant == 2) 0 else rng.nextInt(0, 3)) {
            val a = face + pi * (.5f + rng.nextFloat()); val root = surfacePoint(a, .12f); val up = SpatialPoint(0f, 1f, 0f)
            val out = SpatialPoint(cos(a), 0f, sin(a))
            val path = (0..10).map { s -> val t = s / 10f; root + up * (r * 1.5f * t) + out * (r * .45f * sin(t * pi * .9f)) + SpatialPoint(0f, 0f, 0f) }
            tube(path, r * .075f, skin, 6, SpatialMaterials.Membrane) { u -> 1f - .45f * u }
            val d = (path.last() - path[path.size - 2]).unit()
            eye(path.last(), d, r * .17f, rng.nextInt(), skin)
        }
        // A small pink-purple horn on some.
        if (variant != 1 && rng.nextFloat() < .35f) tube(listOf(spine[0] + SpatialPoint(0f, -r * .05f, 0f), spine[0] + SpatialPoint(r * .12f, r * .55f, 0f), spine[0] + SpatialPoint(r * .3f, r * 1.0f, 0f)), r * .13f, rgb(.78f, .42f, .74f), 7, SpatialMaterials.Tissue) { u -> 1f - .95f * u }

        // Hair, sparse and hair-thin: a crest on top, a plume swept the wind's way, and a fine splay at the stalk's end.
        val hairWidth = r * .02f
        fun hairColor(): SpatialPoint {
            val pick = arborRng.nextFloat()
            val c = when {
                pigment != null && pick < .2f -> pigment
                accent != null && pick < .4f -> accent
                pick < .6f -> mix(warm, ember, arborRng.nextFloat())
                pick < .8f -> mix(cyan, rgb(.55f, .55f, .95f), arborRng.nextFloat())
                else -> mix(ember, cyan, arborRng.nextFloat() * .5f)
            }
            // Fine hair catches the light, so it is lit brighter than the skin, and a pop burns.
            return if (c == pigment || c == accent) c else glowing(c, 1.25f)
        }
        repeat((if (variant == 1) 18 else 30) + arborRng.nextInt(0, 14)) {
            val a = arborRng.nextFloat() * 2f * pi
            filament(surfacePoint(a, .1f), SpatialPoint(cos(a) * .5f, 1f, sin(a) * .5f), r * (.6f + .6f * arborRng.nextFloat()), .95f, wind, arborRng, hairWidth, hairColor())
        }
        repeat(12 + arborRng.nextInt(0, 8)) {
            val a = face + pi + (arborRng.nextFloat() - .5f) * 1.6f; val w = .3f + .4f * arborRng.nextFloat()
            filament(surfacePoint(a, w), SpatialPoint(cos(a) * .7f, -.25f, sin(a) * .7f), r * (1.2f + .9f * arborRng.nextFloat()), .8f, wind, arborRng, hairWidth, hairColor())
        }
        if (variant == 1) {
            val rim = (0..96).map { j -> val t = 2f * pi * j / 96f; spine[(bulbRings * .5f).toInt()] + SpatialPoint(cos(t) * (bulbR * .99f), sin(t * 9f) * r * .05f, sin(t) * (bulbR * .99f)) }
            tube(rim, r * .07f, mix(skin, cyan, .55f), 6, SpatialMaterials.Membrane)
            for (j in 0 until 40) { val t = 2f * pi * j / 40f; filament(rim[j * 2], SpatialPoint(cos(t), -.35f, sin(t)), r * .32f, .3f, wind, arborRng, hairWidth * .8f, if (j % 2 == 0) (accent ?: cyan) else (pigment ?: ember), fork = false) }
        }
        val tip = spine.last()
        repeat(10) { val a = arborRng.nextFloat() * 2f * pi; filament(tip, SpatialPoint(cos(a) * .9f, -.5f, sin(a) * .9f), r * (.9f + .6f * arborRng.nextFloat()), .5f, wind, arborRng, hairWidth, glowing(mix(cyan, warm, arborRng.nextFloat() * .6f), 1.2f)) }
    }

    /** Three crossed rings about the origin, in the selection yellow; a mover sets them on the selected creature. */
    private fun marker(b: SpatialRenderBody) {
        val r = b.radius
        val yellow = rgb(.94f,.83f,.16f)
        for (axis in 0..2) {
            val ring = List(33) { i ->
                val a = 2f * pi * i / 32f
                when (axis) {
                    0 -> SpatialPoint(cos(a) * r, sin(a) * r, 0f)
                    1 -> SpatialPoint(cos(a) * r, 0f, sin(a) * r)
                    else -> SpatialPoint(0f, cos(a) * r, sin(a) * r)
                }
            }
            tube(ring, .022f, yellow, 5, SpatialMaterials.Organelle)
        }
    }

    /**
     * The queen, after the keeper's workspace mockups: not a body but a small luminous starburst where the links converge. A hot white-orange
     * core, and rays of added light that curve out from it, orange at the root and pink then violet at the tips, with a fine hair of
     * filaments between them and a few lit beads on the rays. Nothing is wrapped round it.
     */
    private fun queen(b: SpatialRenderBody) {
        val r = b.radius; val c = b.position
        val rng = Random(b.seed)
        val white = rgb(1.5f, 1.1f, .75f); val hot = rgb(1.25f, .6f, .2f); val pink = rgb(.95f, .3f, .5f); val violet = rgb(.5f, .26f, .95f)
        sphere(c, r * .42f, white, b.seed, "Eye", 14, SpatialMaterials.Organelle)
        val rays = 52
        glassly {
            // A hot orange heart: short, fat petals of light round the core.
            repeat(16) {
                val d = direction(rng)
                val side = d.cross(if (abs(d.y) > .9f) SpatialPoint(1f, 0f, 0f) else SpatialPoint(0f, 1f, 0f)).unit()
                val path = (0..6).map { k -> val t = k / 6f; c + d * (r * .2f + r * 1.0f * t) + side * (r * .25f * t * sin(it + t * 3f)) }
                tube(path, r * .16f, hot, 6, SpatialMaterials.Membrane, { t -> mix(white, hot, ease(0f, .8f, t)) }) { t -> 1f - .85f * t }
            }
            repeat(rays) { i ->
                val d = direction(rng)
                val side = d.cross(if (abs(d.y) > .9f) SpatialPoint(1f, 0f, 0f) else SpatialPoint(0f, 1f, 0f)).unit()
                val reach = r * (1.1f + 2.1f * rng.nextFloat() * rng.nextFloat() + (if (i % 9 == 0) 1.2f else 0f))
                val curl = (rng.nextFloat() - .5f) * 1.4f; val phase = rng.nextFloat() * 2f * pi
                val path = (0..12).map { k ->
                    val t = k / 12f
                    c + d * (r * .22f + reach * t) + side * (reach * curl * .3f * t * sin(phase + t * 3f)) + SpatialPoint(0f, -reach * .08f * t * t, 0f)
                }
                val tail = if (i % 3 == 0) violet else pink
                tube(path, r * (.05f + .05f * rng.nextFloat()), hot, 5, SpatialMaterials.Membrane, { t -> mix(hot, tail, ease(.15f, .95f, t)) }) { t -> 1f - .9f * t }
            }
        }
        // Fine hairs between the rays, and a few lit beads strung on some of them.
        repeat(46) {
            val d = direction(rng)
            val reach = r * (.8f + 1.3f * rng.nextFloat())
            val bend = direction(rng) * (reach * .25f)
            val path = (0..7).map { k -> val t = k / 7f; c + d * (r * .25f + reach * t) + bend * (t * t) }
            tube(path, r * .012f, mix(hot, pink, rng.nextFloat()) * 1.2f, 3, SpatialMaterials.Hair) { t -> 1f - .85f * t }
        }
        repeat(9) {
            val d = direction(rng)
            sphere(c + d * (r * (.55f + .9f * rng.nextFloat())), r * .06f, hot, b.seed + it, "Eye", 7, SpatialMaterials.Organelle)
        }
    }

    /** A single small, wet, glowing spore: a bead of light with a faint halo. Drawn only while it is flying or being pulled from. */
    private fun sporeBead(b: SpatialRenderBody, color: SpatialPoint) {
        sphere(b.position, b.radius, color, b.seed, "Eye", 9, SpatialMaterials.Organelle)
        glassly { sphere(b.position, b.radius * 2.4f, color * .35f, b.seed + 1, "Eye", 8, SpatialMaterials.Membrane) }
    }

    /**
     * A memory clerk, after the keeper's tardigrades: a plump, ridged, translucent body, rim-lit, with its organs showing through it
     * (a stylet at the head, an orange gut, green granules), stubby clawed legs, and stiff bristles along the back.
     */
    private fun tardigrade(b: SpatialRenderBody) {
        val r = b.radius
        val c = b.position
        val skin = rgb(.07f,.2f,.2f); val rim = rgb(.3f,.19f,.07f)
        val spans = listOf(1.15f, .95f, .8f, .62f)
        val xs = ArrayList<Float>()
        var x = r * 1.3f
        for (k in spans) { xs += x; x -= r * k * 1.25f }
        // The body: overlapping translucent segments (the ridges), added light with a warm rim on the back.
        glassly {
            spans.forEachIndexed { i, k ->
                sphere(c + SpatialPoint(xs[i], 0f, 0f), r * k, if (i % 2 == 0) skin else skin * .8f, b.seed + i, "Tardigrade", 14, SpatialMaterials.Membrane)
                sphere(c + SpatialPoint(xs[i], r * k * .28f, 0f), r * k * .86f, rim, b.seed + 5 * i, "Tardigrade", 10, SpatialMaterials.Membrane)
            }
            sphere(c + SpatialPoint(r * 2.5f, r * .05f, 0f), r * .62f, skin, b.seed + 77, "Tardigrade", 12, SpatialMaterials.Membrane)
        }
        // Organs, seen through the skin.
        val stylet = rgb(.78f,.45f,.85f); val gutColor = rgb(.95f,.42f,.12f); val granule = rgb(.45f,.92f,.32f)
        tube(listOf(c + SpatialPoint(r * 3.0f, 0f, 0f), c + SpatialPoint(r * 2.2f, r * .02f, 0f), c + SpatialPoint(r * 1.6f, 0f, 0f)), r * .05f, stylet, 5, SpatialMaterials.Tissue)
        sphere(c + SpatialPoint(r * 1.5f, 0f, 0f), r * .16f, stylet, b.seed + 41, "Tardigrade", 8, SpatialMaterials.Tissue)
        tube(List(9) { i -> c + SpatialPoint(r * (1.0f - i * .38f), r * .03f * sin(i * 1.3f), 0f) }, r * .22f, gutColor, 7, SpatialMaterials.Tissue) { u -> .6f + .4f * sin(pi * u) }
        repeat(14) { k ->
            val gx = r * (1.1f - k * .24f); val gz = r * .34f * sin(k * 2.3f); val gy = r * .22f * cos(k * 1.7f)
            sphere(c + SpatialPoint(gx, gy, gz), r * (.05f + .03f * (k % 3)), if (k % 3 == 0) gutColor else granule, b.seed + 17 * k, "Tardigrade", 6, SpatialMaterials.Organelle)
        }
        // Four pairs of stubby legs, each ending in tiny pink claws.
        val claw = rgb(.95f,.55f,.62f)
        spans.forEachIndexed { i, k ->
            for (side in listOf(-1f, 1f)) {
                val hip = c + SpatialPoint(xs[i], -r * k * .6f, side * r * k * .62f)
                val foot = c + SpatialPoint(xs[i] - r * .06f * (i - 1.5f), -r * 1.15f, side * r * k * .92f)
                tube(listOf(hip, (hip + foot) * .5f, foot), r * .21f, skin * 1.4f, 7, SpatialMaterials.Membrane) { u -> 1f - .25f * u }
                for (t in -1..1) tube(listOf(foot, foot + SpatialPoint(t * r * .08f, -r * .1f, side * r * .12f)), r * .03f, claw, 4, SpatialMaterials.Solid) { 1f - it * .8f }
            }
        }
        // Stiff bristles along the back.
        for (i in 0 until 4) for (j in -2..2) {
            val root = c + SpatialPoint(xs[i] + j * r * .1f, r * spans[i] * .98f, j * r * spans[i] * .22f)
            tube(listOf(root, root + SpatialPoint(-r * .05f, r * .22f, 0f)), r * .018f, rim * 1.5f, 3, SpatialMaterials.Hair) { 1f - it * .8f }
        }
        // A clerk collecting carries the spores it is fetching: a small glowing bundle on its back.
        if (b.state == ClerkState.Collecting.name) repeat(5) { k ->
            val at = c + SpatialPoint(r * (.4f + .45f * k), r * (1.15f + .22f * (k % 2)), r * .22f * (k - 2))
            sphere(at, r * .2f, rgb(1.1f,.85f,.3f), b.seed + 31 * k, "Eye", 7, SpatialMaterials.Organelle)
        }
    }

    /**
     * What the old hive drew on a creature, as rings in the world: a held output is ringed in white; a fevered Echo wears a dashed warm
     * ring (it has stopped listening). A sick Echo and a creature waiting on the keeper are light, not geometry ([spatialLights]).
     */
    private fun marks(b: SpatialRenderBody) {
        val saved = surfaceMaterial
        surfaceMaterial = SpatialMaterials.Solid
        fun circle(radius: Float, tilt: Float, from: Float = 0f, to: Float = 2f * pi) = (0..24).map { i ->
            val a = from + (to - from) * i / 24f
            b.position + SpatialPoint(cos(a) * radius, sin(a) * radius * sin(tilt), sin(a) * radius * cos(tilt))
        }
        if (SPATIAL_MARK_HELD in b.marks) tube(circle(b.radius * 1.35f, .5f), b.radius * .06f, rgb(.95f,.95f,.95f), 6)
        if (SPATIAL_MARK_FEVERED in b.marks) {
            // Eight dashes round the creature, each a short arc.
            for (d in 0 until 8) {
                val start = d * 2f * pi / 8f
                tube(circle(b.radius * 1.5f, 1.1f, start, start + pi / 8f).take(8), b.radius * .065f, rgb(.85f,.46f,.16f), 6)
            }
        }
        surfaceMaterial = saved
    }

    /**
     * The Antagonist's body, after the keeper's reference: a glossy black, deeply ribbed worm lying in a loose coil, its head an open
     * round maw ringed by two ranks of long, curved, pale fangs over a black throat. This is its form only: where it lies (at rest,
     * at the tissue it attacks, against the creature it has taken) and the tissue's state are decided by the run's records, never here.
     */
    private fun antagonist(b: SpatialRenderBody) {
        val rng = Random(b.seed)
        val length = b.radius * 8f
        val phase = rng.nextFloat() * 2f * pi
        val spine = List(321) { i ->
            val u = i / 320f
            b.position + SpatialPoint(length * (u - .5f), b.radius * .85f * sin(u * 2f * pi * 1.3f + phase),
                b.radius * .55f * cos(u * 2f * pi * 1.3f + phase))
        }
        val black = rgb(.045f, .045f, .055f)
        val segments = 40f
        // Head end (u = 1) is the widest; the tail tapers. Each rib is a deep ridge between pinches.
        tube(spine, b.radius * .62f, black, 16, SpatialMaterials.Slick) { u ->
            val taper = .22f + .78f * sin((.15f + .85f * u) * pi / 2f).let { it * it }
            val ridge = .84f + .16f * cos(u * segments * 2f * pi)
            taper * ridge
        }
        val head = spine.last()
        val forward = (spine.last() - spine[spine.lastIndex - 2]).unit()
        val side = forward.cross(if (abs(forward.y) > .9f) SpatialPoint(1f, 0f, 0f) else SpatialPoint(0f, 1f, 0f)).unit()
        val up = forward.cross(side)
        val mouth = b.radius * .62f
        // Ribs of the lip, black, then the throat.
        for (ring in 0 until 3) {
            val radius = mouth * (1.02f - .18f * ring)
            val centre = head - forward * (b.radius * .12f * ring)
            val loop = List(25) { j ->
                val angle = 2f * pi * j / 24f
                centre + side * (radius * cos(angle)) + up * (radius * sin(angle))
            }
            tube(loop, b.radius * (.07f - .012f * ring), black, 7, SpatialMaterials.Slick)
        }
        sphere(head - forward * (b.radius * .4f), mouth * .62f, rgb(.0f, .0f, .0f), b.seed, "Antagonist", 12, SpatialMaterials.Slick)
        // Two ranks of long curved fangs, the outer longer, all curling inward over the throat.
        val enamel = rgb(1.7f, 1.5f, 1.3f)
        for ((rank, spec) in listOf(18 to 1f, 12 to .62f).withIndex()) {
            val teeth = spec.first; val reach = spec.second
            for (tooth in 0 until teeth) {
                val angle = 2f * pi * (tooth + .5f * rank) / teeth
                val ringRadius = mouth * (.98f - .22f * rank)
                val root = head - forward * (b.radius * .1f * rank) + side * (ringRadius * cos(angle)) + up * (ringRadius * sin(angle))
                val inward = (head - forward * (b.radius * .3f) - root).unit()
                val tip = root + inward * (b.radius * .44f * reach) + forward * (b.radius * .2f * reach)
                val mid = (root + tip) * .5f + forward * (b.radius * .14f * reach)
                tube(listOf(root, mid, tip), b.radius * .075f * (.7f + .3f * reach), enamel, 6, SpatialMaterials.Enamel) { 1f - it * .93f }
            }
        }
    }

    fun organism(b: SpatialRenderBody) {
        opticalAnchor = b.position
        opticalMultiplier = spatialBlurScale(b.blurScale)
        if (b.form == "Antagonist") { surfaceMaterial = SpatialMaterials.Membrane; antagonist(b); return }
        if (b.form == TARDIGRADE_FORM) { surfaceMaterial = SpatialMaterials.Membrane; tardigrade(b); return }
        if (b.form == SELECTION_MARKER_FORM) { marker(b); return }
        if (b.form == RELEASED_SPORE_FORM) { sporeBead(b, rgb(1.1f,.8f,.3f)); return }
        if (b.form == BLUE_BEAD_FORM) { sporeBead(b, rgb(.3f,.55f,1.3f)); return }
        if (b.marks.isNotEmpty()) marks(b)
        if (b.form == "Nucleus") { queen(b); return }
        val c = b.position; val color = bodyTint(b); val r = b.radius
        val organic = b.form in listOf("Nucleus","Creature","ProgrammaticNeuron")
        surfaceMaterial = when {
            organic -> SpatialMaterials.Membrane
            b.form == "Spore" -> SpatialMaterials.Spore
            b.form == "Egg" -> SpatialMaterials.Membrane
            else -> SpatialMaterials.Solid
        }
        if (organic && b.form != "Nucleus") { agent(b); return }
        if(!organic) {
            // A spore is not drawn: the mycelium is a cloud of faint strands (see [mycelium]); only a spore being collected is seen, on its clerk.
            if(b.form=="Spore") return
            sphere(c,r,color,b.seed,b.form,18)
            return
        }
        val rng=Random(b.genome?.configurationSeed ?: b.seed)
        val morph=spatialMorphology(b.seed)
        val arbor=spatialMorphology(b.genome?.arborSeed ?: b.seed)
        val tail=spatialMorphology(b.genome?.tailSeed ?: b.seed)
        val arborRng=b.genome?.let { Random(it.arborSeed) } ?: rng
        val tailRng=b.genome?.let { Random(it.tailSeed) } ?: rng
        val nucleus=b.form=="Nucleus"
        val shape=if(nucleus) SpatialPoint(1f,1f,1f) else morph.shape
        val phase=(b.seed.toUInt()%628u).toFloat()/100f
        val rootCount=if(nucleus) 12 else arbor.roots
        val hasDominantAxon=!nucleus && tail.dominantAxon
        // Where present, a long dominant axon may hang downward, lean sideways or be inverted. This is
        // immutable seeded anatomy, not movement or a new workflow connection.
        val axis=if(((b.genome?.tailSeed ?: b.seed).toUInt()%5u)==0u) 1f else -1f
        val primary=SpatialPoint((tailRng.nextFloat()-.5f)*.72f,axis,(tailRng.nextFloat()-.5f)*.72f).unit()
        val rootDirs=mutableListOf<SpatialPoint>()
        val eyeDirs=mutableListOf<SpatialPoint>()
        fun spaced(existing: List<SpatialPoint>, source: Random): SpatialPoint {
            var best=direction(source)
            fun crowd(d: SpatialPoint)=existing.maxOfOrNull { dot(it,d) } ?: -1f
            repeat(12) {
                val candidate=direction(source)
                if(crowd(candidate)<crowd(best)) best=candidate
            }
            return best
        }
        repeat(rootCount) { i -> rootDirs+=if(i==0&&hasDominantAxon) primary else spaced(rootDirs,arborRng) }
        if(!nucleus) repeat(morph.eyes) { i ->
            val preferred=if(morph==SpatialMorphology.Canopy && i==0) SpatialPoint(.35f,-axis,.28f).unit() else null
            eyeDirs+=preferred ?: spaced(eyeDirs+rootDirs.take(1),rng)
        }
        sphere(c,r,color,b.seed,b.form,24,SpatialMaterials.Membrane,rootDirs,eyeDirs)
        fun offset(d: SpatialPoint)=spatialSomaOffset(d,shape,if(nucleus) 7 else morph.lobes,
            if(nucleus) .26f else morph.relief,phase,rootDirs,eyeDirs)
        fun surface(d: SpatialPoint)=c+offset(d)*(r*.91f)
        fun surfaceThrough(p: SpatialPoint): SpatialPoint {
            val local=p-c
            val d=SpatialPoint(local.x/shape.x,local.y/shape.y,local.z/shape.z).unit()
            return surface(d)
        }
        rootDirs.forEachIndexed { i,d ->
            val a=surface(d)
            val outward=(a-c).unit()
            val dominant=i==0&&hasDominantAxon
            val source=if(dominant) tailRng else arborRng
            val bend=direction(source)
            val length=r*(if(dominant) 1.65f+source.nextFloat()*.85f else .48f+source.nextFloat()*.48f)
            val bendPhase=source.nextFloat()*2f*pi
            val path=(0..16).map { step ->
                val t=step/16f
                a+outward*(length*t)+bend*(length*.24f*sin(pi*t)*sin(bendPhase+t*4f))
            }
            val rootColor=b.genome?.accent?.let(::signalTint) ?: color
            tube(path,r*(if(dominant) .26f else .18f),rootColor,10,SpatialMaterials.Tissue) { t ->
                spatialRootProfile(t,bendPhase)
            }
        }
        if (nucleus) {
            repeat(11) { k ->
                val d = direction(rng)
                val a = surface(d)
                val lobeRadius=r*(.29f+rng.nextFloat()*.14f)
                sphere(a,lobeRadius,color,b.seed+k,"Nucleus",16)
                val pocket=a+d*(lobeRadius*.73f)
                sphere(pocket,lobeRadius*.56f,rgb(1.45f,.55f,.13f),b.seed+k,"Eye",14,SpatialMaterials.Organelle)
            }
            // Veins of light across the nucleus, each a lifted arc between two points of its surface.
            val veins = Random(b.seed + 77)
            repeat(8) {
                val d1 = direction(veins); val d2 = direction(veins)
                val arc = (0..14).map { step -> val t = step / 14f; surface((d1 * (1f - t) + d2 * t).unit()) * 1f }
                tube(arc.map { p -> c + (p - c) * 1.03f }, r * .022f, rgb(1.1f,.42f,.12f), 5, SpatialMaterials.Organelle)
            }

        } else {
            eyeDirs.forEachIndexed { k,d ->
                val center=surface(d)
                val outward=(center-c).unit()
                val eyeRadius=r*morph.eye*(if(k==0) 1.78f else .48f+rng.nextFloat()*.62f)
                eye(center,outward,eyeRadius,rng.nextInt(),color,::surfaceThrough)
            }
            repeat(morph.stalks) {
                val d = SpatialPoint(rng.nextFloat()-.5f,-axis*(.7f+rng.nextFloat()),rng.nextFloat()-.5f).unit()
                val a = surface(d)
                val bend = direction(rng)
                val length = r*(.7f+rng.nextFloat()*.65f)
                val path = (0..12).map { i ->
                    val t=i/12f
                    a+d*(length*t)+bend*(r*.35f*sin(pi*t)*sin(t*4.8f+.7f))
                }
                tube(path,r*.12f,color,8) { t -> .45f+.55f*(1f-t) }
                eye(path.last(),d,r*morph.eye*.72f,rng.nextInt(),color)
            }
        }
        // Individual roots, lengths, curl, thickness and tint; no uniform radial spikes.
        val count = if (nucleus) 84 else 48+(arbor.hair*32f).toInt()
        repeat(count) { index ->
            val random = direction(arborRng)
            val d = (random+SpatialPoint(.15f,-axis*arbor.crown*.55f,-.18f)).unit()
            val a = surface(d)
            val side = d.cross(if (abs(d.y)>.9f) SpatialPoint(1f,0f,0f) else SpatialPoint(0f,1f,0f)).unit()
            val up = side.cross(d)
            val phase = arborRng.nextFloat()*2f*pi
            val sample = arborRng.nextFloat()
            val length = r*(.14f+arbor.hair*sample*sample*(if (index%7==0) 2.0f else 1.12f))
            val width = r*(.0025f+arborRng.nextFloat()*.006f)
            val path = (0..7).map { i ->
                val t = i/7f
                a+d*(length*(t-.30f*t*t))+side*(length*.26f*t*sin(phase+t*6f))+
                    up*(length*.17f*t*cos(phase*.7f+t*5f)+length*.06f*t*sin(phase+t*17f))
            }
            val tint = if(index%4==0 && b.genome!=null) signalTint(b.genome.accent ?: b.genome.pigment) else when(index%4) {
                0 -> rgb(.85f,.22f,.075f)
                1 -> rgb(.22f,.32f,.91f)
                2 -> rgb(.56f,.16f,.59f)
                else -> rgb(.19f,.62f,.63f)
            }
            tube(path,width,tint,4,SpatialMaterials.Hair) { t -> 1f-.92f*t }
            if(index%4==0) {
                // A fork begins on the parent centerline, not on an unrelated floating point.
                val fork=3+index%3
                val origin=path[fork]
                val tangent=(path[fork+1]-origin).unit()
                val branchDirection=(tangent+side*(if(index%8==0) .85f else -.85f)+up*.35f).unit()
                val branchLength=length*(.28f+.22f*sample)
                val branch=(0..4).map { j ->
                    val t=j/4f
                    origin+branchDirection*(branchLength*t)+up*(branchLength*.22f*sin(pi*t))
                }
                tube(branch,width*.46f,tint,4,SpatialMaterials.Hair) { t -> 1f-.94f*t }
            }
        }
    }

}

/** OpenGL ES 3 / WebGL2 share the same projection and material shaders. */
internal const val SPATIAL_VERTEX_SHADER = """#version 300 es
precision highp float;
in vec3 p; in vec3 n; in vec3 c; in vec4 optical; in vec3 material;
uniform vec3 eye,forward,right,up;
uniform vec3 offset;
uniform float aspect,motionPhase,focusDepth,aperture;
out vec3 normal,color,world,rest,materialResponse,anchorRest;
out float blurAmount;
${SPATIAL_MOTION_GLSL}
${SPATIAL_ELEMENT_BLUR_GLSL}
void main(){
    vec3 moved=deformSpatial(p,motionPhase)+offset;
    // Hair tips lag the body's sway: nothing at the root, most at the tip, in a rhythm of their own.
    if(motionPhase!=0.&&abs(material.x-${SPATIAL_HAIR_ROUGHNESS})<.002){
        float w=clamp((length(p-optical.xyz)-.45)*.9,0.,1.);w*=w;
        moved+=vec3(sin(motionPhase*9.+p.y*3.),cos(motionPhase*7.+p.x*3.),sin(motionPhase*8.+p.z*3.))*.06*w;
    }
    vec3 d=moved-eye; float z=dot(d,forward);
    gl_Position=vec4(dot(d,right)/(.52*aspect),dot(d,up)/.52,1.0002*z-.20002,z);
    normal=n; color=c; world=moved; rest=p; materialResponse=material; anchorRest=optical.xyz;
    blurAmount=elementBlur(deformSpatial(optical.xyz,motionPhase)+offset,eye,focusDepth,aperture,optical.w);
}"""

internal const val SPATIAL_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec3 normal,color,world,rest,materialResponse,anchorRest;
in float blurAmount;
uniform vec4 highlight;
uniform vec3 eye;
uniform float encodeBlur;
uniform float glassGain;
uniform float motionPhase;
uniform int lightCount;
uniform vec4 lightPosition[${MAX_SPATIAL_LIGHTS}];
uniform vec4 lightColor[${MAX_SPATIAL_LIGHTS}];
out vec4 frag;
void main(){
    vec3 n=normalize(normal),v=normalize(eye-world);
    float rough=clamp(materialResponse.x,.06,1.);
    float transmission=clamp(materialResponse.y,0.,1.);
    float emission=max(0.,materialResponse.z);
    // Wet patches: a slow field over the rest surface makes some tissue glossier, as the prototype's wetness map does.
    vec3 qw=rest*vec3(5.3,6.1,4.7);
    float wet=.5+.5*sin(qw.x+1.3*sin(qw.y+qw.z))*sin(qw.z*.8+1.1*sin(qw.x));
    rough=clamp(rough*(1.-.38*wet*transmission),.06,1.);
    // Fine membrane relief remains anchored to the undeformed geometry, rather than swimming
    // through the material as the creature sways. Derivatives are not needed for the pattern.
    vec3 q=rest*vec3(38.,47.,43.);
    float grain=sin(q.x+1.7*sin(q.y))*sin(q.z+.8*sin(q.x));
    vec3 bump=vec3(cos(q.x+1.7*sin(q.y)),cos(q.y+q.z*.7),cos(q.z+.8*sin(q.x)));
    n=normalize(n+(bump-n*dot(bump,n))*.055*transmission);
    // The prototype's rig: a sky and ground hemisphere, and three coloured lights (cyan from the upper front left,
    // ember from below right, violet from behind), so the creatures are lit in teal, coral and violet.
    vec3 l1=normalize(vec3(-5.,5.,7.)),l2=normalize(vec3(4.,-3.,2.)),l3=normalize(vec3(0.,4.,-7.));
    vec3 key=l1,fill=l3;
    float ndv=max(.001,abs(dot(n,v)));
    float rim=pow(1.-ndv,2.4);
    float fresnel=.035+.965*pow(1.-ndv,5.);
    vec3 ambient=mix(vec3(.388,.196,.282),vec3(.608,.863,.859),.5+.5*n.y)*.64;
    vec3 direct=vec3(.329,.843,.925)*1.9*max(0.,dot(n,l1))+vec3(1.,.58,.42)*1.35*max(0.,dot(n,l2))+vec3(.51,.58,1.)*2.6*max(0.,dot(n,l3));
    float back=max(0.,dot(-n,l1))*.6+max(0.,dot(-n,l3))*.4;
    float gloss=mix(140.,12.,rough);
    float spec=pow(max(0.,dot(n,normalize(key+v))),gloss);
    float specFill=pow(max(0.,dot(n,normalize(fill+v))),gloss*.67);
    vec3 pigment=max(vec3(0.),color)*(.94+.06*grain*transmission);
    vec3 lit=pigment*(ambient*.32+direct*.17);
    // Thin tissue transmits more warm light at grazing angles and through backlit surfaces.
    // This approximates subsurface scattering; it does not sample geometry behind the membrane.
    vec3 transmitted=mix(pigment,vec3(1.,.30,.075),.44);
    lit+=transmitted*transmission*(.24+.52*back+.26*rim);
    lit+=vec3(.16,.56,.72)*rim*transmission*.43;
    lit+=vec3(.68,.88,1.)*(spec*.95+specFill*.48)*(1.-rough*.6);
    lit+=vec3(.17,.43,.57)*fresnel*(1.-rough*.75);
    // Clearcoat: a second, finer normal over wet tissue, a reflection of a small studio-water environment (a sky-to-deep
    // gradient and two soft windows, the stand-in for the prototype's reflection map) and a tight second highlight.
    float coat=transmission*.55;
    vec3 coatBump=vec3(cos(rest.x*13.+rest.y*5.),cos(rest.y*11.+rest.z*7.),cos(rest.z*12.+rest.x*4.));
    vec3 nc=normalize(n+(coatBump-n*dot(coatBump,n))*.035);
    vec3 refl=reflect(-v,nc);
    float skyward=.5+.5*refl.y;
    vec3 env=mix(vec3(.05,.13,.17),vec3(.45,.82,.86),skyward*skyward)
        +vec3(1.,.9,.8)*pow(max(0.,dot(refl,normalize(vec3(-.4,.7,.6)))),24.)*.9
        +vec3(.8,.5,1.)*pow(max(0.,dot(refl,normalize(vec3(.5,.2,-.8)))),30.)*.5;
    lit+=env*(.03+fresnel)*coat*(1.-rough*.5);
    lit+=vec3(.78,.93,1.)*pow(max(0.,dot(nc,normalize(l1+v))),190.)*coat*.8;
    // Luminous organs breathe: a slow pulse, each out of step with its neighbours.
    lit+=pigment*emission*(1.+.22*sin(motionPhase*6.+rest.x*2.3+rest.z*1.7));
    // The run's own signals (SpatialLights.kt): soft additive lights near a point, none when the count is zero.
    for(int i=0;i<lightCount;i++){
        float reach=length(world-lightPosition[i].xyz)/max(lightPosition[i].w,.001);
        lit+=lightColor[i].rgb*exp(-reach*reach*2.4);
    }
    // The selected creature is highlighted, not the rest dimmed: brighter, with a warm rim.
    float picked=highlight.w*step(length(anchorRest-highlight.xyz),.02);
    lit+=picked*(lit*.45+vec3(1.,.86,.4)*rim*.55+pigment*.12);
    lit=lit/(vec3(1.)+lit*.45);
    // Exponential-squared fog toward the prototype's teal haze (#103b45), so the far side of the colony sinks into the water.
    float fog=exp(-pow(length(eye-world)*.028,2.));
    // Translucent geometry (glassGain > 0) is added to what is behind it, faded by the same fog; the rest replaces it.
    vec3 shown=glassGain>0.?lit*fog*glassGain:mix(vec3(.063,.231,.271),lit,fog);
    // The sky dome (roughness .97): the water's far haze from the view direction, not lit and not fogged.
    if(abs(materialResponse.x-.97)<.002){
        vec3 dir=normalize(world-eye);
        float low=smoothstep(.2,-.8,dir.y);
        float blotch=.5+.5*sin(dir.x*3.1+dir.y*2.3)*sin(dir.z*2.7-dir.x*1.9);
        vec3 teal=vec3(.043,.188,.220),violet=vec3(.17,.085,.24),pink=vec3(.24,.10,.15);
        shown=mix(teal,mix(violet,pink,blotch*.6),low*(.55+.35*blotch));
    }
    frag=vec4(shown,mix(1.,(128.+127.*blurAmount)/255.,encodeBlur));
}"""

package com.hereliesaz.geministrator

import kotlinx.serialization.Serializable

/** The world's two build levels (the prototype's tiers): more motes, tendrils and detail at the second, for a device that can afford them. */
enum class SpatialQuality { Lean, Balanced, Cinematic }

/**
 * What a device builds the world with unless the keeper asks for more: a phone builds [SpatialQuality.Lean] (the far water is about 40 MB of
 * vertices at Balanced, which a phone's heap could not hold twice while it rebuilt), a computer or a large screen [SpatialQuality.Balanced].
 */
internal fun defaultSpatialQuality(): SpatialQuality = if (isDesktopClassDevice()) SpatialQuality.Balanced else SpatialQuality.Lean

/** The most memories and associations the world draws at once: the strongest, so the mesh stays bounded however long the memory is. */
internal const val SPATIAL_MAX_SPORES = 1_200
internal const val SPATIAL_MAX_ASSOCIATIONS = 3_000

/** Minimal, renderer-only geometry. Memory bodies, task objectives and commands never cross this boundary. */
@Serializable
internal data class SpatialRenderBody(
    val id: String, val position: SpatialPoint, val seed: Int, val form: String,
    val state: String, val growth: Float, val radius: Float,
    val blurScale: Float = 1f,
    val genome: SpatialAgentGenome? = null,
    /** Marks drawn on the body (see [spatialMarks]); empty for most. */
    val marks: List<String> = emptyList(),
)

@Serializable
internal data class SpatialRenderCord(val points: List<SpatialPoint>, val width: Float, val kind: String,
    val blurScale: Float = 1f, val startsAtTail: Boolean = false,
    /** What [points] are made of, when they are a strand between two spores (a memory association): the native core builds them from this and never reads [points]. */
    val hypha: SpatialHypha? = null)

@Serializable
internal data class SpatialRenderFrame(
    val bodies: List<SpatialRenderBody>, val spores: List<SpatialRenderBody>, val cords: List<SpatialRenderCord>,
    /**
     * What moves all the time (the memory clerks): each built once at the origin, and placed every frame by the
     * renderer itself from the offsets it is given, so their movement never rebuilds or re-sends the world.
     */
    val movers: List<SpatialRenderBody> = emptyList(),
    /** Seeds the peripheral biosphere (decorative cells, see SpatialSubstrate.kt); null draws none. */
    val substrateSeed: Int? = null,
    /** How much the world is built with: [SpatialQuality.Balanced] keeps a phone smooth, [SpatialQuality.Cinematic] adds motes, tendrils and detail. */
    val quality: SpatialQuality = SpatialQuality.Balanced,
    /** Where the keeper is looking (the selected creature or note): the bodies near it are built with the most detail ([spatialDetails]). Null: nothing selected. */
    val focus: SpatialPoint? = null,
    /**
     * The [bodies] that walk (shared creatures, `CreatureRoam.kt`). They stay in [bodies], to be picked and labelled where the run has
     * them, but are built like [movers], after them, so that a walk places them every frame and never rebuilds the world.
     */
    val riders: List<String> = emptyList(),
) {
    /** The [riders]' bodies, in the order of [riders]. */
    fun riderBodies(): List<SpatialRenderBody> = riders.mapNotNull { id -> bodies.firstOrNull { it.id == id } }

    fun withoutMovers(): SpatialRenderFrame = if (movers.isEmpty() && riders.isEmpty()) this
        else copy(bodies = bodies.filterNot { it.id in riders }, movers = emptyList(), riders = emptyList())
}

@Serializable
internal data class SpatialRenderCamera(val eye: SpatialPoint, val gaze: SpatialPoint, val memory: Boolean,
    val motionPhase: Float = 0f, val focusPoint: SpatialPoint = gaze,
    /** The creature the keeper selected, by where it is: the shader brightens it (the selection is highlighted, nothing else is dimmed). */
    val highlight: SpatialPoint? = null,
    /** The lens: its focal length (mm), the tan of half the field it frames (from the window's crop of the sensor), and the pixels in a dp. See [SpatialLens]. */
    val focalMm: Float = SpatialLens.DEFAULT_FOCAL_MM, val tanHalf: Float = SPATIAL_FOCAL_SCALE, val density: Float = 1f)

/** Input messages are requests for presentation changes only, never engine or memory operations. */
@Serializable
internal data class SpatialRenderInput(val type: String, val id: String = "", val x: Float = 0f, val y: Float = 0f, val z: Float = 0f,
    /** A drag that takes hold of the world: "grabStart" is the touch-down at ([x], [y]); "grab" is the finger now at ([x2], [y2]) (x and y unused), in height units (see [spatialGrabPoint]). */
    val x2: Float = 0f, val y2: Float = 0f)

/** The radius a body is drawn with, by its form (the rule [spatialFramePartsInKotlin] and `aive_core::frame` share). */
private fun SpatialCreature.renderRadius(): Float = when (form) {
    SpatialForm.Nucleus -> .42f
    SpatialForm.Site -> .19f
    SpatialForm.Antagonist -> .5f
    SpatialForm.Egg -> .26f + .15f * growth.coerceIn(0f, 1f)
    SpatialForm.WitheredEgg -> .29f
    else -> (.43f + (morphologySeed and 255) / 255f * .2f) * .65f
}

/** The nucleus, then the creatures, as the renderer's bodies, each with the [radii] the frame worked out. */
private fun SpatialHiveScene.renderBodies(radii: List<Float>): List<SpatialRenderBody> = (listOf(nucleus) + creatures).mapIndexed { i, body ->
    SpatialRenderBody(body.id, body.position, body.morphologySeed, body.form.name, body.state.name, body.growth, radii[i], genome = body.genome,
        marks = body.marks)
}

/**
 * What the world works out of a scene when it builds a frame: each body's radius, the memory spores it draws and every cord, in drawing
 * order. Everything else in a [SpatialRenderFrame] is the scene's own value.
 */
internal class SpatialFrameParts(val radii: List<Float>, val spores: List<SpatialRenderBody>, val cords: List<SpatialRenderCord>, val substrateSeed: Int)

/**
 * [SpatialFrameParts] of [scene], [branches] being the journal's recorded branches and [previewStrand] the tether being previewed.
 *
 * On Android and the desktop this is one call into Rust (`aive_core::frame::build_frame` through `rust/crates/aive-ffi`): the scene's flat
 * lists go across in one batch and numbers and indices come back; if the native library cannot be loaded it throws [NativeCoreUnavailable]
 * and does not fall back.
 * `NativeFrameParityTest` keeps them equal.
 */
internal expect fun spatialFrameParts(
    scene: SpatialHiveScene, branches: List<SpatialTissueBranch>, previewStrand: Pair<String, String>?, focus: SpatialPoint?,
): SpatialFrameParts

/** The Kotlin rule, kept as the oracle the Rust port is tested against. */
internal fun spatialFramePartsInKotlin(
    scene: SpatialHiveScene, branches: List<SpatialTissueBranch>, previewStrand: Pair<String, String>?, focus: SpatialPoint?,
    selectMemory: (List<SpatialSpore>, List<SpatialAssociation>, SpatialPoint?) -> DrawnMemory = { spores, links, at -> drawnMemoryInKotlin(spores, links, at) },
): SpatialFrameParts = with(scene) {
    val radii = (listOf(nucleus) + creatures).map { it.renderRadius() }
    val bodies = renderBodies(radii)
    // A long-lived memory holds tens of thousands of notes and associations; drawing them all exhausts the heap. The world draws a budget of
    // them (the memory itself is untouched): those nearest where the keeper is looking, and the strongest overall (see drawnMemory).
    val (drawn, drawnAssociations) = selectMemory(memory.spores, memory.associations, focus)
    val spores = drawn.map { spore ->
        SpatialRenderBody(spore.id, spore.position, spatialSeed(spore.id), "Spore", spore.group.name, 0f,
            .055f + .09f * kotlin.math.sqrt(spore.weight.coerceIn(0f, 1.5f)))
    }
    val bodyById = bodies.associateBy { it.id }
    val cords = branches.withoutAntagonist().map { SpatialRenderCord(it.points, .065f, it.style.name) } +
        connections.mapNotNull { link ->
            val source = bodyById[link.from] ?: return@mapNotNull null
            val a = source.outgoingTissueOrigin()
            val b = bodyById[link.to]?.position ?: return@mapNotNull null
            val tissue = attacked?.takeIf { it.from == link.from && it.to == link.to }
            SpatialRenderCord(spatialHyphaPoints("link:" + link.from + ":" + link.to, a, b),
                if (previewStrand == (link.from to link.to)) .095f else .06f,
                when {
                    // The tissue the Antagonist is attacking, then the one it has burrowed into: recorded in the run, drawn here.
                    tissue?.stage == com.hereliesaz.geministrator.domain.AntagonistStage.Assessing -> "Burrowed"
                    tissue != null -> "Attacked"
                    // A tether that waits for failure or for any outcome, not success: dashed, in the colour of what it waits for.
                    link.knot == TerrariumKnot.OnFailure.name -> "ConditionalFailure"
                    link.knot == TerrariumKnot.OnAnyOutcome.name -> "ConditionalAny"
                    link.activeTransfer -> "Transfer"
                    else -> "Dependency"
                },
                startsAtTail = a != source.position,
            )
        } + drawnAssociations.map { SpatialRenderCord(it.points, .015f + .032f * it.weight, "Memory", hypha = (it.points as? LazyHyphaPoints)?.hypha()) }
    SpatialFrameParts(radii, spores, cords, spatialSeed(workflowId))
}

internal fun SpatialHiveScene.renderFrame(
    journal: SpatialTissueJournal, movers: List<SpatialMover> = emptyList(),
    quality: SpatialQuality = SpatialQuality.Balanced, previewStrand: Pair<String, String>? = null,
    /** Where the keeper is looking (the selected creature, or a note): the memory network draws what lies near it first. Null draws the strongest. */
    focus: SpatialPoint? = null,
    /** Works out what the frame is made of; the native core in the app, replaceable so a test can stand in for a native core that will not load. */
    parts: (SpatialHiveScene, List<SpatialTissueBranch>, Pair<String, String>?, SpatialPoint?) -> SpatialFrameParts = ::spatialFrameParts,
): SpatialRenderFrame {
    require(journal.runId == runId)
    val made = parts(this, journal.branches, previewStrand, focus)
    // The movers, at the origin: the renderer places each one itself, every frame.
    val moving = movers.map { SpatialRenderBody(it.id, SpatialPoint.Origin, it.seed, it.form, it.state.name, 0f, it.radius) }
    return SpatialRenderFrame(renderBodies(made.radii), made.spores, withSynapseStrength(made.cords, journal) + consultationCords(), moving, made.substrateSeed, quality, focus)
}

/** [cords] with each dependency's strand as thick as its use has made it. The frame lists the journal's branches, then the tethers in the scene's order. */
private fun SpatialHiveScene.withSynapseStrength(cords: List<SpatialRenderCord>, journal: SpatialTissueJournal): List<SpatialRenderCord> {
    if (connections.all { it.strength == 1f }) return cords
    val bodies = creatures.mapTo(mutableSetOf(nucleus.id)) { it.id }
    val tethers = connections.filter { it.from in bodies && it.to in bodies }
    val first = journal.branches.withoutAntagonist().size
    return cords.mapIndexed { i, cord -> tethers.getOrNull(i - first)?.let { cord.copy(width = cord.width * it.strength) } ?: cord }
}

/** A thin strand from each asker to the creature it consulted. Nothing travels along it: a pulse is a delivery, and a consultation is not one. */
private fun SpatialHiveScene.consultationCords(): List<SpatialRenderCord> {
    val at = creatures.associate { it.id to it.position }
    return consultations.mapNotNull { (asker, asked) ->
        SpatialRenderCord(spatialHyphaPoints("consult:$asker:$asked", at[asker] ?: return@mapNotNull null, at[asked] ?: return@mapNotNull null), .028f, "Consultation")
    }
}

/**
 * [renderFrame] where the native core may be missing: the frame, or the [NativeCoreUnavailable] that stopped it. The world is built
 * once per change, so the caller catches here, once, instead of every element; there is no frame built some other way.
 */
internal fun SpatialHiveScene.renderFrameOrNativeFailure(
    journal: SpatialTissueJournal, movers: List<SpatialMover> = emptyList(),
    quality: SpatialQuality = SpatialQuality.Balanced, previewStrand: Pair<String, String>? = null, focus: SpatialPoint? = null,
    parts: (SpatialHiveScene, List<SpatialTissueBranch>, Pair<String, String>?, SpatialPoint?) -> SpatialFrameParts = ::spatialFrameParts,
): Result<SpatialRenderFrame> = try {
    Result.success(renderFrame(journal, movers, quality, previewStrand, focus, parts))
} catch (unavailable: NativeCoreUnavailable) {
    Result.failure(unavailable)
}

/** Select only IDs in the currently mounted world; a stale DOM event cannot select another run. */
internal fun SpatialRenderFrame.accepts(input: SpatialRenderInput): Boolean = when (input.type) {
    "agent" -> bodies.any { it.id == input.id }
    "memory" -> spores.any { it.id == input.id }
    "orbit", "pan", "zoom" -> input.x.isFinite() && input.y.isFinite() && input.z.isFinite()
    "grab", "grabStart" -> input.x.isFinite() && input.y.isFinite() && input.x2.isFinite() && input.y2.isFinite()
    "cycle" -> input.x.isFinite() && bodies.isNotEmpty()
    "empty", "error" -> true
    else -> false
}

/** The creature a keeper reaches by Tab (step 1) or Shift+Tab (step -1) from [currentId]: the next in the hive's order, wrapping round; the first when none is selected. */
internal fun SpatialRenderFrame.cycledFrom(currentId: String?, step: Int): String? {
    if (bodies.isEmpty()) return null
    val at = bodies.indexOfFirst { it.id == currentId }
    val next = if (at < 0) (if (step >= 0) 0 else bodies.lastIndex) else ((at + step) % bodies.size + bodies.size) % bodies.size
    return bodies[next].id
}

/** A selected moving element can retain optical focus while the Keeper manually aims the camera. */
internal fun SpatialCameraState.renderCamera(motionPhase: Float = 0f, focus: SpatialPoint? = null): SpatialRenderCamera {
    val gaze = if (manual) pose.gaze else spatialMotionPoint(pose.gaze, motionPhase)
    // The eye is always the pose's own: how far back a narrow surface needs it is the pose's destination ([SpatialCameraState.fit]), travelled to.
    return SpatialRenderCamera(pose.eye(), gaze, mode == SpatialCameraMode.Memory, motionPhase,
        focus?.let { spatialMotionPoint(it, motionPhase) } ?: gaze)
}

/** The tissue a journal recorded before the Antagonist was ruled to have none: branches to or from it, and any grown from those, are not drawn. */
internal fun List<SpatialTissueBranch>.withoutAntagonist(): List<SpatialTissueBranch> {
    val dropped = mutableSetOf<Long>()
    do {
        val before = dropped.size
        for (b in this) if (b.id !in dropped && (b.from.organismId == SPATIAL_ANTAGONIST_ID || b.to.organismId == SPATIAL_ANTAGONIST_ID ||
                b.from.branchId in dropped || b.to.branchId in dropped)) dropped += b.id
    } while (dropped.size != before)
    return filter { it.id !in dropped }
}

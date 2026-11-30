package com.hereliesaz.geministrator

import kotlinx.serialization.Serializable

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
    /** What the keeper reads on it: the creature's name and what it is doing (empty for tissue and spores). */
    val label: String = "", val taskLabel: String = "",
)

@Serializable
internal data class SpatialRenderCord(val points: List<SpatialPoint>, val width: Float, val kind: String,
    val blurScale: Float = 1f)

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
) {
    fun withoutMovers(): SpatialRenderFrame = if (movers.isEmpty()) this else copy(movers = emptyList())
}

@Serializable
internal data class SpatialRenderCamera(val eye: SpatialPoint, val gaze: SpatialPoint, val memory: Boolean,
    val motionPhase: Float = 0f, val focusPoint: SpatialPoint = gaze)

/** Input messages are requests for presentation changes only, never engine or memory operations. */
@Serializable
internal data class SpatialRenderInput(val type: String, val id: String = "", val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)

internal fun SpatialHiveScene.renderFrame(journal: SpatialTissueJournal, movers: List<SpatialMover> = emptyList()): SpatialRenderFrame {
    require(journal.runId == runId)
    val bodies = (listOf(nucleus) + creatures).map { body ->
        val radius = when (body.form) {
            SpatialForm.Nucleus -> 1.15f
            SpatialForm.Site -> .19f
            SpatialForm.Antagonist -> .5f
            SpatialForm.Egg -> .26f + .15f * body.growth.coerceIn(0f, 1f)
            SpatialForm.WitheredEgg -> .29f
            else -> .43f + (body.morphologySeed and 255) / 255f * .2f
        }
        SpatialRenderBody(body.id, body.position, body.morphologySeed, body.form.name, body.state.name, body.growth, radius, genome = body.genome,
            marks = body.marks, label = body.label, taskLabel = body.taskLabel.orEmpty())
    }
    // A long-lived memory holds tens of thousands of notes and associations; drawing them all exhausts the heap. The world draws the
    // strongest ones (the memory itself is untouched), and only the associations whose two ends are both drawn.
    val drawn = memory.spores.sortedWith(compareByDescending<SpatialSpore> { it.weight }.thenBy { it.id }).take(SPATIAL_MAX_SPORES)
    val drawnIds = drawn.mapTo(HashSet()) { it.id }
    val drawnAssociations = memory.associations.filter { it.from in drawnIds && it.to in drawnIds }
        .sortedWith(compareByDescending<SpatialAssociation> { it.weight }.thenBy { it.id }).take(SPATIAL_MAX_ASSOCIATIONS)
    val spores = drawn.map { spore ->
        SpatialRenderBody(spore.id, spore.position, spatialSeed(spore.id), "Spore", spore.group.name, 0f,
            .055f + .09f * kotlin.math.sqrt(spore.weight.coerceIn(0f, 1.5f)))
    }
    val positions = bodies.associate { it.id to it.position }
    val cords = journal.branches.map { SpatialRenderCord(it.points, .065f, it.style.name) } +
        connections.mapNotNull { link ->
            val a = positions[link.from] ?: return@mapNotNull null
            val b = positions[link.to] ?: return@mapNotNull null
            val tissue = attacked?.takeIf { it.from == link.from && it.to == link.to }
            SpatialRenderCord(spatialHyphaPoints("link:" + link.from + ":" + link.to, a, b), .06f,
                when {
                    // The tissue the Antagonist is attacking, then the one it has burrowed into: recorded in the run, drawn here.
                    tissue?.stage == com.hereliesaz.geministrator.domain.AntagonistStage.Assessing -> "Burrowed"
                    tissue != null -> "Attacked"
                    // A tether that waits for failure or for any outcome, not success: dashed, in the colour of what it waits for.
                    link.knot == TerrariumKnot.OnFailure.name -> "ConditionalFailure"
                    link.knot == TerrariumKnot.OnAnyOutcome.name -> "ConditionalAny"
                    link.activeTransfer -> "Transfer"
                    else -> "Dependency"
                })
        } + drawnAssociations.map { SpatialRenderCord(it.points, .015f + .032f * it.weight, "Memory") }
    // The movers, at the origin: the renderer places each one itself, every frame.
    val groups = memory.spores.associate { it.id to it.group.name }
    val moving = movers.map { SpatialRenderBody(it.id, SpatialPoint.Origin, it.seed, TARDIGRADE_FORM, groups[it.id] ?: "Working", 0f, .2f) }
    return SpatialRenderFrame(bodies, spores, cords, moving, spatialSeed(workflowId))
}

/** Select only IDs in the currently mounted world; a stale DOM event cannot select another run. */
internal fun SpatialRenderFrame.accepts(input: SpatialRenderInput): Boolean = when (input.type) {
    "agent" -> bodies.any { it.id == input.id }
    "memory" -> spores.any { it.id == input.id }
    "orbit", "pan", "zoom" -> input.x.isFinite() && input.y.isFinite() && input.z.isFinite()
    "empty", "error" -> true
    else -> false
}

/** A selected moving element can retain optical focus while the Keeper manually aims the camera. */
internal fun SpatialCameraState.renderCamera(motionPhase: Float = 0f, focus: SpatialPoint? = null, fitDistance: Float = 0f): SpatialRenderCamera {
    val gaze = if (manual) pose.gaze else spatialMotionPoint(pose.gaze, motionPhase)
    // Until the keeper takes the camera, a narrow surface (a phone held upright) stands back far enough to hold the whole world.
    val eye = if (manual || fitDistance <= pose.distance) pose.eye() else pose.copy(distance = fitDistance).eye()
    return SpatialRenderCamera(eye, gaze, mode == SpatialCameraMode.Memory, motionPhase,
        focus?.let { spatialMotionPoint(it, motionPhase) } ?: gaze)
}

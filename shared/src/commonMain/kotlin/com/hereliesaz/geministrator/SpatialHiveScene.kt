package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2SwarmIdentityKind
import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationship
import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.queen.canPassToTakeover
import com.hereliesaz.geministrator.memory.WebGraph
import com.hereliesaz.geministrator.memory.WebLayout
import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.memory.webLayoutNatively

/** Render forms are not agent identities, roles, or new runtime states. */
internal enum class SpatialForm { Nucleus, Creature, ProgrammaticNeuron, Egg, WitheredEgg, Site, Antagonist }

/** The Antagonist's body, in the scene only once the run records it at work (see [projectSpatialHive]): a distinct identity from any task or host. */
internal const val SPATIAL_ANTAGONIST_ID = "role:antagonist"

internal data class SpatialCreature(
    val id: String,
    val label: String,
    val taskLabel: String?,
    val position: SpatialPoint,
    val morphologySeed: Int,
    val state: H2g2WorkflowState,
    val form: SpatialForm,
    val growth: Float = 0f,
    val genome: SpatialAgentGenome? = null,
    /** What the old hive showed on a creature, from its own records: [SPATIAL_MARK_INSANE] and the rest. Never a judgement of its work. */
    val marks: List<String> = emptyList(),
)

internal data class SpatialSpore(val id: String, val group: WebGroup, val kind: String, val weight: Float, val position: SpatialPoint)
internal data class SpatialAssociation(val id: String, val from: String, val to: String, val relation: String, val weight: Float, val points: List<SpatialPoint>)
internal data class SpatialMemoryProjection(val spores: List<SpatialSpore>, val associations: List<SpatialAssociation>)
internal data class SpatialConnection(
    val from: String, val to: String, val kind: H2g2TerrariumRelationshipKind, val activeTransfer: Boolean,
    /** What this tether waits for when it is not simply on success (`OnFailure`, `OnAnyOutcome`); null for on success. */
    val knot: String? = null,
    /** How thick its strand is drawn, from what crossed it over the hive's settled runs ([synapseStrength]); 1 where nothing is recorded. */
    val strength: Float = 1f,
)

/** Marks on a creature, from the tissue's own records (docs/Ecology-and-the-Swarm.md): its Echo state, a held output, waiting on the keeper, failed work, and what [TissueLife] reads. */
internal const val SPATIAL_MARK_INSANE = "Insane"
internal const val SPATIAL_MARK_FEVERED = "Fevered"
internal const val SPATIAL_MARK_HELD = "Held"
internal const val SPATIAL_MARK_SURFACE = "Surface"
internal const val SPATIAL_MARK_FAILED = "Failed"
internal const val SPATIAL_MARK_CLEARED = "Cleared"
internal const val SPATIAL_MARK_CUT_OFF = "CutOff"
internal const val SPATIAL_MARK_REFIRING = "Refiring"
internal const val SPATIAL_MARK_OVERDRIVEN = "Overdriven"
internal const val SPATIAL_MARK_CROWDED = "Crowded"
internal const val SPATIAL_MARK_LOW_BUDGET = "LowBudget"
internal const val SPATIAL_MARK_SOURCE_FEVER = "SourceFever"
internal const val SPATIAL_MARK_OVERFED = "Overfed"
internal const val SPATIAL_MARK_ASLEEP = "Asleep"

/** The marks the tissue records for [id]. Echo's two quiet states (grounded, self-absorbed) draw nothing, as before. */
internal fun spatialMarks(tissue: TissueScene, id: String): List<String> = buildList {
    when (tissue.echo[id]) {
        EchoState.Insane -> add(SPATIAL_MARK_INSANE)
        EchoState.Fevered -> add(SPATIAL_MARK_FEVERED)
        else -> Unit
    }
    if (id in tissue.held) add(SPATIAL_MARK_HELD)
    if (id in tissue.atSurface) add(SPATIAL_MARK_SURFACE)
    // A failure its recovery step has dealt with is no longer left in the graph.
    if (id in tissue.life.cleared) add(SPATIAL_MARK_CLEARED) else if (id in tissue.failed) add(SPATIAL_MARK_FAILED)
    if (id in tissue.life.cutOff) add(SPATIAL_MARK_CUT_OFF)
    if (id in tissue.life.refiring) add(SPATIAL_MARK_REFIRING)
    if (id in tissue.life.overdriven) add(SPATIAL_MARK_OVERDRIVEN)
    if (id in tissue.life.crowded) add(SPATIAL_MARK_CROWDED)
    if (id in tissue.life.lowBudget) add(SPATIAL_MARK_LOW_BUDGET)
    if (id in tissue.life.sourceFever) add(SPATIAL_MARK_SOURCE_FEVER)
    if (id in tissue.life.overfed) add(SPATIAL_MARK_OVERFED)
}

/** The marks the queen wears for the whole hive: a spend cap that stopped it, and its sleep. */
internal fun queenMarks(tissue: TissueScene): List<String> = buildList {
    if (tissue.life.spendStopped) add(SPATIAL_MARK_LOW_BUDGET)
    if (tissue.asleep) add(SPATIAL_MARK_ASLEEP)
}

/**
 * One read-only world, derived from the authoritative workflow and memory projections.
 * It contains no provider credentials, memory bodies, task objectives, execution commands or fake
 * backend. Run identity is separate from the workflow's layout. This is not yet a growth journal.
 */
internal data class SpatialHiveScene(
    val runId: String,
    val workflowId: String,
    val nucleus: SpatialCreature,
    val creatures: List<SpatialCreature>,
    val connections: List<SpatialConnection>,
    val memory: SpatialMemoryProjection,
    /** The connecting tissues the Antagonists are attacking or burrowed into, from the run's record of their cases. */
    val attacked: List<SpatialAttackedTissue> = emptyList(),
    /** The bodies of shared creatures (`CreatureRoam.kt`), each with the task it came from; null when it has not moved. */
    val riders: Map<String, String?> = emptyMap(),
    /** Who consulted whom, as (asker, asked) creature ids: a strand of its own, never a dependency. */
    val consultations: List<Pair<String, String>> = emptyList(),
    /** The Sources' capillaries, each feeding only creatures that are in the world. */
    val veins: List<TissueCapillary> = emptyList(),
)

/**
 * Most memories the world lays out and draws at once; a larger bank shows its largest, the rest stay in the bank (docs/architecture/BOUNDED_MEMORY.md).
 * Rust keeps them (`spatial` in aive-memory `web`: valid nodes only, the largest of them, the links among those with finite weights).
 */
internal const val SPATIAL_MEMORY_NODE_LIMIT: Int = 6_000

/** How many force iterations a graph of this size gets. */
internal fun spatialLayoutIterations(nodeCount: Int): Int = if (nodeCount > 2_000) 90 else 240

/**
 * Project only actual recorded memory nodes and associations, with no proximity-created links. [graph] is the one the world draws (Rust's
 * `spatial`: every link joins two of its nodes); [cached] is a finished layout (made in sleep) for it.
 */
internal fun projectSpatialMemory(graph: WebGraph, cached: WebLayout? = null): SpatialMemoryProjection {
    val nodes = graph.nodes
    val edges = graph.edges
    val layout = cached ?: webLayoutNatively(graph, iterations = spatialLayoutIterations(nodes.size))
    val points = nodes.associate { node ->
        val p = layout.positions.getValue(node.id)
        node.id to spatialSporePosition(node.id, p.x, p.y, layout.radius)
    }
    val spores = nodes.map { node ->
        SpatialSpore(node.id, node.group, node.kind, node.size, points.getValue(node.id))
    }
    val occurrences = mutableMapOf<String, Int>()
    val associations = edges.map { edge ->
        val key = listOf(edge.from, edge.to, edge.relation).joinToString("") { "${it.length}:$it" }
        val occurrence = occurrences.getOrPut(key) { 0 }
        occurrences[key] = occurrence + 1
        val id = "$key:$occurrence"
        SpatialAssociation(id, edge.from, edge.to, edge.relation, edge.weight,
            lazyHyphaPoints(id, points.getValue(edge.from), points.getValue(edge.to)))
    }
    return SpatialMemoryProjection(spores, associations)
}

/**
 * Translate the live terrarium into the new spatial world, respecting its existing birth and
 * roaming projections. The orchestrator becomes the one central nucleus, never a second creature.
 * Only recorded active transfers can pulse. No scene event can mutate workflow or memory state.
 */
internal fun projectSpatialHive(
    projection: WorkflowTerrariumProjection,
    relationships: List<H2g2TerrariumRelationship>,
    tissue: TissueScene,
    run: WorkflowRun,
    layout: SpatialHiveLayoutStore,
    memory: SpatialMemoryProjection,
    persistLayout: Boolean = true,
): SpatialHiveScene {
    val queen = projection.subjects.single { it.identityKind == H2g2SwarmIdentityKind.Orchestrator }
    // The Antagonist keeps a site of its own in the layout, but its body is not in the world until the run records it at work on the connecting tissue.
    val sites = projection.subjects.map { it.node.id } + SPATIAL_ANTAGONIST_ID
    val positions = if (persistLayout) layout.resolve(run.workflowDefinitionId, sites, queen.node.id)
        else spatialCreaturePositions(run.workflowDefinitionId.value, sites, queen.node.id)
    val nucleus = SpatialCreature(queen.node.id, queen.node.label, queen.node.subtitle, SpatialPoint.Origin,
        spatialSeed(queen.identitySeed), queen.node.state, SpatialForm.Nucleus, marks = queenMarks(tissue))
    val creatures = projection.subjects.mapNotNull { subject ->
        val node = subject.node
        if (node.id == nucleus.id) return@mapNotNull null
        val birth = tissue.births[node.id]
        if (birth is CreatureBirth.Hidden) return@mapNotNull null
        val form = when {
            birth is CreatureBirth.Egg -> SpatialForm.Egg
            birth is CreatureBirth.Withered -> SpatialForm.WitheredEgg
            tissue.roaming.roam[node.id] is CreatureRoam.Site -> SpatialForm.Site
            node.id in projection.programmaticNodeIds -> SpatialForm.ProgrammaticNeuron
            else -> SpatialForm.Creature
        }
        val genome = projection.agentGenomes[node.id]
        SpatialCreature(node.id, node.label, node.subtitle, positions.getValue(node.id), genome?.bodySeed ?: spatialSeed(subject.identitySeed),
            node.state, form, (birth as? CreatureBirth.Egg)?.growth ?: 0f, genome, spatialMarks(tissue, node.id))
    }
    val visible = creatures.mapTo(mutableSetOf()) { it.id }.apply { add(nucleus.id) }
    val connections = relationships.filter { it.from in visible && it.to in visible }.map { link ->
        // A tether that waits for something other than success is drawn dashed; the tissue records it from upstream to downstream.
        val knot = (tissue.knots[link.from to link.to] ?: tissue.knots[link.to to link.from])?.takeIf { it != TerrariumKnot.OnSuccess }
        SpatialConnection(link.from, link.to, link.kind, link.kind == H2g2TerrariumRelationshipKind.Transfer && link.active, knot?.name,
            synapseStrength(tissue.synapses[link.from to link.to]))
    }
    val everywhere = positions + (nucleus.id to SpatialPoint.Origin)
    val attacked = attackedTissues(run, connections, everywhere)
    // One body for each Antagonist the run records at work.
    val antagonists = (attacked.map { it.seat } + run.takeovers.map { it.seat }).distinct().sorted().map { seat ->
        val id = antagonistBodyId(seat)
        val resting = positions.getValue(SPATIAL_ANTAGONIST_ID) + SpatialPoint(seat * ANTAGONIST_SEAT_SPACING, 0f, 0f)
        SpatialCreature(id, "Antagonist", null,
            antagonistSite(run, resting, everywhere, attacked.firstOrNull { it.seat == seat }, seat),
            spatialSeed(id), H2g2WorkflowState.Pending, SpatialForm.Antagonist)
    }
    val riders = creatures.mapNotNull { creature ->
        (tissue.roaming.roam[creature.id] as? CreatureRoam.Rider)?.let { creature.id to it.from?.takeIf(visible::contains) }
    }.toMap()
    // A creature sits in the tree of the Source that feeds it; one not in the world is in none.
    val veins = tissue.capillaries.mapNotNull { vein ->
        val fed = vein.fed.filter { it in visible }
        if (fed.isEmpty()) null else vein.copy(fed = fed, working = vein.working.filter { it in visible })
    }
    return SpatialHiveScene(run.id.value, run.workflowDefinitionId.value, nucleus, creatures + antagonists, connections, memory, attacked, riders,
        tissue.consultations.filter { (asker, asked) -> asker in visible && asked in visible }, veins)
}

/** How far from a host creature's centre the Antagonist's body lies once it has taken the creature's role. */
internal val ANTAGONIST_HOST_OFFSET = SpatialPoint(1.3f, 0.8f, 0f)

/** The connecting tissue the case of the Antagonist in [seat] is against: [from] to [to], and how far it has got. */
internal data class SpatialAttackedTissue(
    val from: String, val to: String, val stage: com.hereliesaz.geministrator.domain.AntagonistStage, val seat: Int = 0,
)

/** How far apart the resting sites of two Antagonists are. */
internal const val ANTAGONIST_SEAT_SPACING = 1.6f

/** The body of the Antagonist in [seat]; the first keeps the plain identity. */
internal fun antagonistBodyId(seat: Int): String = if (seat == 0) SPATIAL_ANTAGONIST_ID else "$SPATIAL_ANTAGONIST_ID:$seat"

/**
 * For each case the run records, one of the connecting tissues attached to the creature of the role it is against: the first, by id,
 * of the connections touching that role's tasks that no earlier case lies over (the first at all when they all do). A case whose
 * creature has no connection in the scene is left out.
 */
internal fun attackedTissues(run: WorkflowRun, connections: List<SpatialConnection>, positions: Map<String, SpatialPoint>): List<SpatialAttackedTissue> {
    val found = mutableListOf<SpatialAttackedTissue>()
    for (attack in run.antagonistAttacks.sortedBy { it.seat }) {
        val nodes = run.taskRuns.values.filter { it.assignedRoleId == attack.hostRoleId }.map { it.taskDefinitionId.value }.toSet()
        val links = connections.filter { (it.from in nodes || it.to in nodes) && it.from in positions && it.to in positions }
            .sortedWith(compareBy({ it.from }, { it.to }))
        val link = links.firstOrNull { link -> found.none { it.from == link.from && it.to == link.to } } ?: links.firstOrNull() ?: continue
        found += SpatialAttackedTissue(link.from, link.to, attack.stage, attack.seat)
    }
    return found
}

/** The point on the attacked tissue's own cord that the Antagonist attacks and burrows at: its middle. */
internal fun tissuePoint(tissue: SpatialAttackedTissue, positions: Map<String, SpatialPoint>): SpatialPoint? {
    val a = positions[tissue.from] ?: return null
    val b = positions[tissue.to] ?: return null
    return pointAlong(spatialHyphaPoints("link:" + tissue.from + ":" + tissue.to, a, b), .5f)
}

/** How far above the tissue the Antagonist's body lies while it attacks it and writes its audit; burrowed, it lies in the tissue. */
internal val ANTAGONIST_ATTACK_OFFSET = SpatialPoint(0f, .75f, 0f)

/**
 * Where the body of the Antagonist in [seat] is, drawn only from the run's records. Once a takeover is recorded, against the creature whose work it
 * acts for (the first task it has started in the taken role, else the first of that role's work not yet begun). Before that, while the
 * run records a case: attacking one of the connecting tissues of the creature (writing its audit), then burrowed into that tissue
 * (the queen hearing both sides); it does not enter the creature until a takeover is accepted. Otherwise at its own resting site.
 * Anything the runtime has not recorded (searching, approaching) moves nothing, so the scene never shows more than happened.
 */
internal fun antagonistSite(
    run: WorkflowRun, resting: SpatialPoint, positions: Map<String, SpatialPoint>, attacked: SpatialAttackedTissue? = null, seat: Int = 0,
): SpatialPoint {
    val takeover = run.takeovers.firstOrNull { it.seat == seat }
    if (takeover == null) {
        val tissue = attacked ?: return resting
        val at = tissuePoint(tissue, positions) ?: return resting
        return if (tissue.stage == com.hereliesaz.geministrator.domain.AntagonistStage.Auditing) at + ANTAGONIST_ATTACK_OFFSET else at
    }
    // With several takeovers, the steps this one acts in are those the run's own copy of the hive gave its host.
    val given = run.definitionSnapshot?.tasks.orEmpty().filter { it.roleId == takeover.hostRoleId }.map { it.id }.toSet()
    val acting = run.taskRuns.values.filter {
        it.assignedRoleId == com.hereliesaz.geministrator.domain.BuiltInRoles.Antagonist.id &&
            (run.takeovers.size == 1 || it.taskDefinitionId in given)
    }.sortedBy { it.taskDefinitionId.value }
    val waiting = run.taskRuns.values.filter {
        it.assignedRoleId == takeover.hostRoleId && it.canPassToTakeover()
    }.sortedBy { it.taskDefinitionId.value }
    val host = (acting + waiting).firstNotNullOfOrNull { positions[it.taskDefinitionId.value] } ?: return resting
    return SpatialPoint(host.x + ANTAGONIST_HOST_OFFSET.x, host.y + ANTAGONIST_HOST_OFFSET.y, host.z + ANTAGONIST_HOST_OFFSET.z)
}

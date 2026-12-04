package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.CreatureAnatomy
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.RoleAuthority
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Visual anatomy recovered from the original organismMorphology.ts prototype. The sequence
 * and proportions are stable across platforms, and say nothing about a creature's capabilities.
 */
internal enum class SpatialMorphology(
    val shape: SpatialPoint, val lobes: Int, val relief: Float,
    val eyes: Int, val eye: Float, val stalks: Int, val roots: Int,
    val hair: Float, val crown: Float,
    /** A dominant long tapered body extension, rather than several short roots. */
    val dominantAxon: Boolean = false,
) {
    Compact(SpatialPoint(1.05f,.93f,.94f),3,.15f,4,.23f,0,7,.85f,.48f),
    Elongated(SpatialPoint(.70f,1.56f,.79f),2,.12f,3,.20f,1,4,.90f,.62f,dominantAxon=true),
    Knotted(SpatialPoint(1.09f,1.10f,.98f),5,.25f,6,.19f,0,6,1.16f,.55f),
    Canopy(SpatialPoint(1.65f,.43f,1.22f),4,.19f,2,.17f,1,5,1.13f,.20f,dominantAxon=true),
    Swept(SpatialPoint(1.06f,.95f,1.14f),3,.18f,4,.30f,0,5,1.40f,.78f),
    Lobed(SpatialPoint(1.31f,.81f,1.02f),6,.29f,5,.21f,2,6,.77f,.42f),
    Slender(SpatialPoint(.67f,1.22f,.69f),2,.13f,2,.23f,2,3,.63f,.60f,dominantAxon=true),
}

private val morphologySequence = listOf(
    SpatialMorphology.Knotted, SpatialMorphology.Compact, SpatialMorphology.Elongated,
    SpatialMorphology.Canopy, SpatialMorphology.Lobed, SpatialMorphology.Slender,
    SpatialMorphology.Knotted, SpatialMorphology.Swept, SpatialMorphology.Compact,
    SpatialMorphology.Swept, SpatialMorphology.Lobed, SpatialMorphology.Canopy,
    SpatialMorphology.Elongated, SpatialMorphology.Compact, SpatialMorphology.Slender,
    SpatialMorphology.Elongated,
)

/** Negative seeds retain the prototype's mathematical modulo convention. */
internal fun spatialMorphology(seed: Int): SpatialMorphology =
    morphologySequence[((seed % morphologySequence.size) + morphologySequence.size) % morphologySequence.size]

/** Broad rooted ends and an asymmetric, irregular, narrow midsection. */
internal fun spatialNeuriteProfile(fraction: Float, phase: Float): Float {
    val t = fraction.coerceIn(0f,1f)
    val a = .14f + .045f*sin(phase)
    val b = .16f + .055f*cos(phase+1.3f)
    val left = exp(-(t/a).pow(1.7f))
    val right = exp(-((1f-t)/b).pow(1.7f))
    val neck = .19f+.10f*(.5f+.5f*sin(phase*1.7f))
    return (neck+(1f-neck)*maxOf(left,right))*(1f+.18f*sin(PI.toFloat()*t)*sin(phase+t*11f))
}

/** Nonplanar asymmetric eyelid opening: radial extent and axial height. */
internal fun spatialEyelidProfile(angle: Float, phase: Float): Pair<Float,Float> =
    (.86f+.045f*sin(angle+phase)+.026f*cos(3f*angle-phase)) to
        (.43f+.085f*sin(angle-phase)+.035f*sin(2f*angle+phase))

/**
 * A direction-space sculpt shared by soma vertices and their anatomical attachments.
 * Root cones pull the membrane out into flared shoulders; ocular cones form depressions
 * under embedded eyes. Direction-space relief has no UV seam or pinched pole. All
 * coordinates are local to the body, with no authority over its persisted world site.
 */
internal fun spatialSomaOffset(
    direction: SpatialPoint, shape: SpatialPoint, lobes: Int, relief: Float, phase: Float,
    roots: List<SpatialPoint>, sockets: List<SpatialPoint>,
): SpatialPoint {
    val n=direction.unit()
    if(n==SpatialPoint.Origin) return n
    val theta=atan2(n.z,n.x)
    val equator=sqrt((1f-n.y*n.y).coerceAtLeast(0f))
    val broad=sin(theta*lobes+phase)*equator*(.62f-.42f*n.y*n.y)
    val folds=.065f*sin(n.x*19f+n.y*11f+phase)*cos(n.z*13f-n.y*8f)
    val pits=.045f*sin(n.x*31f-n.z*23f+phase)*sin(n.y*27f+n.z*17f)
    fun influence(axis: SpatialPoint, threshold: Float): Float {
        val alignment=n.x*axis.x+n.y*axis.y+n.z*axis.z
        val t=((alignment-threshold)/(1f-threshold)).coerceIn(0f,1f)
        return t*t*(3f-2f*t)
    }
    val shoulder=roots.maxOfOrNull { influence(it,.77f) } ?: 0f
    val recess=sockets.maxOfOrNull { influence(it,.88f) } ?: 0f
    val contour=(1f+relief*broad+folds+pits+.27f*shoulder-.19f*recess).coerceIn(.65f,1.48f)
    val skew=.09f*n.y*n.y*sin(phase)
    return SpatialPoint((n.x*contour+skew)*shape.x,n.y*contour*shape.y,
        (n.z*contour+.055f*n.y*cos(phase))*shape.z)
}

/** Broad living root, with a narrow neck and local swellings rather than a straight cable. */
internal fun spatialRootProfile(t: Float, phase: Float): Float {
    val u=t.coerceIn(0f,1f)
    val remaining=1f-u
    return .025f+.975f*remaining.pow(1.65f)+
        .09f*sin(PI.toFloat()*u).pow(2)*(.5f+.5f*sin(phase+u*17f))
}

/**
 * Visible functional families backed by a role's actual declared authorities and required
 * capabilities. They describe configuration, not successful execution, new authority,
 * or a physiological simulation. Unimplemented cell functions have no invented allele.
 */
@Serializable
internal enum class SpatialCellSignal { Excitatory, Inhibitory, Modulatory, Unclassified }

/**
 * Renderer-safe expression of the existing agent configuration and existing stable inheritance.
 * Part seeds preserve the body, tendrils and tail loci independently. Configuration seed
 * excludes role identity, display name and run identity: a true clone is not made genetically
 * different by a new name. It is a visual seed, never a credential or kinship measurement.
 */
@Serializable
internal data class SpatialAgentGenome(
    val configurationSeed: Int,
    val bodySeed: Int,
    val arborSeed: Int,
    val tailSeed: Int,
    val pigment: SpatialCellSignal,
    val accent: SpatialCellSignal?,
    val generation: Int = 0,
)

/**
 * Read, never mutate, the role and its assigned creature. The stable owns anatomy, while
 * the role owns real functionality. Buying or assigning a breed cannot grant permissions.
 * Programmatic roles deliberately have no agent genome. Model tier, tolerance, actual
 * synaptic capacity, resilience and physiological behavior are not inferred from artwork.
 */
internal fun spatialAgentGenome(
    role: RoleDefinition,
    stable: Stable? = null,
    inherited: CreatureAnatomy? = role.inheritedAnatomy,
): SpatialAgentGenome? {
    if(role.executionSource != RoleExecutionSource.Agent) return null
    val authorities=role.authorities
    val capabilities=role.capabilitiesRequired
    val signals=buildList {
        if(authorities.any { it in setOf(RoleAuthority.RejectPlan,RoleAuthority.Verify,RoleAuthority.ReviewCode) })
            add(SpatialCellSignal.Inhibitory)
        if(authorities.any { it in setOf(RoleAuthority.ProposePlan,RoleAuthority.Implement,RoleAuthority.AuthorTests) })
            add(SpatialCellSignal.Excitatory)
        if(capabilities.any { it in setOf(AgentCapability.Messaging,AgentCapability.Research) })
            add(SpatialCellSignal.Modulatory)
        if(capabilities.any { it in setOf(AgentCapability.Testing,AgentCapability.TestAuthoring) })
            add(SpatialCellSignal.Inhibitory)
        if(capabilities.any { it in setOf(AgentCapability.PlanGeneration,AgentCapability.RepositoryWrite) })
            add(SpatialCellSignal.Excitatory)
    }.distinct()
    // Canonical, length-delimited fields. Only the visual integer survives the projection.
    // No role instructions, tool names, provider ids or surface contents cross the GPU boundary.
    val configurationSeed=spatialSeed(buildList {
        add(role.instructions)
        add(role.keeperInstructions)
        add(role.preferredProviderId?.value.orEmpty())
        add(role.effectiveTokenBudget()?.toString().orEmpty())
        add(authorities.map { it.name }.sorted().joinToString(","))
        add(capabilities.map { it.name }.sorted().joinToString(","))
        add(role.toolCeiling.distinct().sorted().joinToString("") { "${it.length}:$it" })
        add(role.surfaces.map { it.alias }.sorted().joinToString("") { "${it.length}:$it" })
    }.joinToString("") { "${it.length}:$it" })
    val key = stable?.assignments?.get(role.id.value) ?: stable?.starter?.takeIf { inherited == null }
    val bred = stable?.bred?.firstOrNull { it.id == key }
    fun seed(part: String?): Int = part?.let { spatialSeed("breed:$it") } ?: configurationSeed
    val parts = if (key == null && inherited != null) inherited else CreatureAnatomy(
        seed(bred?.body ?: key), seed(bred?.tendrils ?: key), seed(bred?.tail ?: key),
    )
    return SpatialAgentGenome(configurationSeed, parts.body, parts.tendrils, parts.tail,
        signals.firstOrNull() ?: SpatialCellSignal.Unclassified, signals.getOrNull(1), inherited?.generation ?: 0)
}

/** Apply the stable's whole-part rule to the parents already selected by the hatchery. */
private fun inheritedParts(role: RoleDefinition, parents: List<CreatureAnatomy>): CreatureAnatomy? {
    val body = parents.firstOrNull() ?: return null
    val arbor = parents.getOrElse(1) { body }
    val tail = parents.getOrNull(2) ?: parents[(spatialSeed("tail:${role.id.value}").toUInt() % parents.size.toUInt()).toInt()]
    val generation = parents.maxOf { it.generation }.coerceIn(0, Int.MAX_VALUE - 1) + 1
    return CreatureAnatomy(body.body, arbor.tendrils, tail.tail, generation)
}

/**
 * Resolve old births from recorded parents still present in the roster. An incomplete or cyclic
 * lineage falls back to the existing founder expression instead of silently choosing other parents.
 */
internal fun spatialLineageGenomes(
    roles: Map<RoleDefinitionId, RoleDefinition>,
    stable: Stable?,
): Map<RoleDefinitionId, SpatialAgentGenome> {
    val resolved = mutableMapOf<RoleDefinitionId, SpatialAgentGenome>()
    val visiting = mutableSetOf<RoleDefinitionId>()
    fun resolve(id: RoleDefinitionId): SpatialAgentGenome? {
        resolved[id]?.let { return it }
        val role = roles[id] ?: return null
        if (!visiting.add(id)) return null
        val inherited = role.inheritedAnatomy ?: if (role.hatchedFromRunId != null && role.parents.isNotEmpty()) {
            val parents = role.parents.distinct().map { resolve(it)?.anatomy }
            if (parents.any { it == null }) {
                visiting.remove(id)
                return null
            }
            inheritedParts(role, parents.filterNotNull())
        } else null
        visiting.remove(id)
        return spatialAgentGenome(role, stable, inherited)?.also { resolved[id] = it }
    }
    return roles.mapNotNull { (id, role) ->
        (resolve(id) ?: spatialAgentGenome(role, stable))?.let { id to it }
    }.toMap()
}

private val SpatialAgentGenome.anatomy: CreatureAnatomy
    get() = CreatureAnatomy(bodySeed, arborSeed, tailSeed, generation)

internal fun RoleDefinition.withInheritedAnatomy(
    roles: Map<RoleDefinitionId, RoleDefinition>,
    stable: Stable?,
): RoleDefinition {
    val genomes = spatialLineageGenomes(roles, stable)
    val parents = parents.distinct().map { id -> genomes[id]?.anatomy ?: return this }
    return copy(inheritedAnatomy = inheritedParts(this, parents))
}

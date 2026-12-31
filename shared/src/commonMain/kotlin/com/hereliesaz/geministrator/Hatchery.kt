package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/**
 * Birth (docs/Node-Creature-Genome.md "Birth"): a run that clears
 * hatches one new config from the agents that did its work. With one contributor it is a clone;
 * with more, it takes the two that did the most work, however alike or unlike they
 * are. Nothing refuses a birth: a child that cannot do its parents' work is born and fails at it. The child is born unadopted (disabled), with its parents and the run recorded; the person adopts it from the lineage. Nothing is invented: the
 * child is made from its parents' configs, with bounded instruction, tool and model-source mutation at birth.
 */
internal fun hatchFromRun(
    run: WorkflowRun, roles: Collection<RoleDefinition>, echo: Map<RoleDefinitionId, Int> = emptyMap(),
    reports: List<ProviderUsageRecorded> = emptyList(),
    configuredModels: Map<AgentProviderId, String> = emptyMap(),
): RoleDefinition? {
    if (run.status != WorkflowRunStatus.Completed) return null
    val contributors = hatchContributors(run, roles)
    val first = contributors.firstOrNull() ?: return null
    val childId = RoleDefinitionId("hatch-${run.id.value}")
    val ids = contributors.map { it.id }.toSet()
    if (contributors.size == 1) return mutateHatchedGenome(run, first.copy(
        id = childId,
        name = "${first.name} · clone",
        enabled = false,
        dormant = false,
        parents = listOf(first.id),
        // Freeze the parent's effective allowance at birth, independently of later keeper edits.
        budgetClass = null,
        tokenBudget = null,
        geneticTokenCap = first.effectiveTokenBudget(),
        hatchedFromRunId = run.id.value,
    ), EchoBirthSeed(run.id, ids, echo, emptyMap(), emptyMap()), reports, configuredModels)
    // Likeness is not inferred from the currently edited roster or provider names: without the run's own it stays unknown.
    val kinships = if (run.roleSnapshot.isEmpty()) emptyMap() else hatchKinships(run, contributors, reports)
    val matches = if (run.roleSnapshot.isEmpty()) emptyMap() else hatchMatches(run, contributors, reports)
    val (a, b) = contributors
    // Empty means no ceiling, so ceilings with nothing in common leave the first parent's: an empty one would widen it.
    val ceiling = when {
        a.toolCeiling.isEmpty() -> b.toolCeiling
        b.toolCeiling.isEmpty() -> a.toolCeiling
        else -> a.toolCeiling.filter { it in b.toolCeiling }.ifEmpty { a.toolCeiling }
    }
    val pairChild = a.copy(
        id = childId,
        name = "${a.name} × ${b.name}",
        instructions = listOf(a.instructions, b.instructions).filter(String::isNotBlank).distinct().joinToString("\n\n"),
        toolCeiling = ceiling,
        tokenBudget = null,
        geneticTokenCap = medianParentalCap(a.effectiveTokenBudget(), b.effectiveTokenBudget()),
        budgetClass = null,
        preferredProviderId = b.preferredProviderId ?: a.preferredProviderId,
        capabilitiesRequired = a.capabilitiesRequired + b.capabilitiesRequired,
        surfaces = (a.surfaces + b.surfaces).distinctBy { it.alias },
        enabled = false,
        dormant = false,
        parents = listOf(a.id, b.id),
        hatchedFromRunId = run.id.value,
    )
    val grown = withExtraParents(run, pairChild, contributors.drop(2))
    return mutateHatchedGenome(run, grown, EchoBirthSeed(run.id, ids, echo, kinships, matches), reports, configuredModels)
}

/** A child has at most this many parents, the same bound a pollinated child has. */
internal const val MAX_HATCH_PARENTS = 8

/**
 * The functional loci a contributor outside the chosen pair can give (docs/Node-Creature-Genome.md,
 * Birth: "each other contributor gives one part locus"). Each one only adds to the child, and none
 * touches its authorities or its tool ceiling, so an extra parent can never widen what the child may do.
 */
internal enum class ExtraLocus { Instructions, Capabilities, Surfaces, Source }

/**
 * Give each additional contributor one functional locus, in the order of work done. The locus is a
 * stable draw from the run and the contributor, so retrying a hatch gives the same child. A contributor
 * is a parent only if it actually changed the child: a locus that adds nothing, an Antagonist, and a
 * contributor whose completed work needs an authority the child lacks are passed over, and are not
 * recorded as parents.
 */
internal fun withExtraParents(run: WorkflowRun, child: RoleDefinition, extras: List<RoleDefinition>): RoleDefinition {
    val tasks = run.definitionSnapshot?.tasks?.associateBy { it.id }.orEmpty()
    var grown = child
    for (extra in extras) {
        if (grown.parents.size >= MAX_HATCH_PARENTS) break
        if (!heritable(extra)) continue
        val needed = run.taskRuns.values.filter { it.assignedRoleId == extra.id && it.status == TaskRunStatus.Completed && it.byAgent }
            .mapNotNull { tasks[it.taskDefinitionId]?.requiredRoleAuthority }
        if (needed.any { it !in grown.authorities }) continue
        val locus = ExtraLocus.entries[(("${run.id.value}:${extra.id.value}:extra-locus-v1").hashCode().toUInt() %
            ExtraLocus.entries.size.toUInt()).toInt()]
        val changed = when (locus) {
            ExtraLocus.Instructions -> extra.instructions.takeIf { it.isNotBlank() && it !in grown.instructions }?.let {
                grown.copy(instructions = listOf(grown.instructions, it).filter(String::isNotBlank).joinToString("\n\n"))
            }
            ExtraLocus.Capabilities -> (extra.capabilitiesRequired - grown.capabilitiesRequired).takeIf { it.isNotEmpty() }?.let {
                grown.copy(capabilitiesRequired = grown.capabilitiesRequired + it)
            }
            ExtraLocus.Surfaces -> {
                val merged = grown.surfaces + extra.surfaces
                // A conflicting alias cannot recombine, the same rule the pair obeys.
                if (extra.surfaces.isEmpty() || merged.groupBy { it.alias }.values.any { it.distinct().size > 1 }) null
                else merged.distinctBy { it.alias }.takeIf { it.size > grown.surfaces.size }?.let { grown.copy(surfaces = it) }
            }
            ExtraLocus.Source -> extra.preferredProviderId?.takeIf { grown.preferredProviderId == null }?.let {
                grown.copy(preferredProviderId = it)
            }
        } ?: continue
        grown = changed.copy(parents = grown.parents + extra.id)
    }
    return grown
}

/**
 * Median of two finite effective parent caps, rounded down to whole tokens without overflow.
 * An unlimited parent has no finite observation: use the other parent's cap, or null if neither
 * has one. The result is a birth default, not a keeper override or a mutation locus.
 */
internal fun medianParentalCap(a: Long?, b: Long?): Long? {
    if (a == null || b == null) return a ?: b
    val lower = minOf(a, b)
    val upper = maxOf(a, b)
    return lower + (upper - lower) / 2
}

/**
 * Whether an agent did this work. Programmatic work (a script, a test run, a deployment, a nested
 * workflow, an action) is the neuron's: it counts toward the run like any other, but the neuron has
 * no genes, so it is never a parent (docs/Node-Creature-Genome.md, Birth).
 */
internal val TaskRun.byAgent: Boolean
    get() = executor.let { it == null || it.isAgent }

/** Whether the executor (including a distributed delegate) is agentic rather than programmatic. */
internal val TaskExecutor.isAgent: Boolean
    get() = when (this) {
        is TaskExecutor.RoleAgent -> true
        is TaskExecutor.Distributed -> delegate.isAgent
        else -> false
    }

/** Actual completed agent contributors, ordered by work count then ID; deterministic work is not a parent. */
internal fun hatchContributors(run: WorkflowRun, roles: Collection<RoleDefinition>): List<RoleDefinition> {
    val rolesById = (run.roleSnapshot.ifEmpty { roles.toList() }).associateBy(RoleDefinition::id)
    val tasks = run.definitionSnapshot?.tasks?.associateBy { it.id }.orEmpty()
    return run.taskRuns.values.filter { task ->
        task.status == TaskRunStatus.Completed && task.byAgent &&
            (tasks[task.taskDefinitionId]?.effectiveExecutor()?.let { task.executor ?: it }?.isAgent != false)
    }.mapNotNull { it.assignedRoleId }.groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<RoleDefinitionId, Int>> { it.value }.thenBy { it.key.value })
        .mapNotNull { rolesById[it.key] }.filter(::heritable)
}

/**
 * The one provider and reported model of each of [contributors] across ALL its completed agent sessions in this run.
 * Missing or mixed sessions give none.
 */
private fun hatchProfiles(
    run: WorkflowRun, contributors: List<RoleDefinition>, reports: List<ProviderUsageRecorded>,
): Map<RoleDefinitionId, Pair<String, String>> {
    val models = reportedSessionModels(run, reports)
    return contributors.mapNotNull { role ->
        val sessions = run.taskRuns.values.filter { it.assignedRoleId == role.id &&
            it.status == TaskRunStatus.Completed && it.byAgent }
        val identities = sessions.map { task ->
            val provider = task.assignedProviderId?.value
            val model = models[task.taskDefinitionId]
            if (provider == null || model == null) null else provider to model
        }
        if (identities.isEmpty() || identities.any { it == null }) return@mapNotNull null
        identities.filterNotNull().distinct().singleOrNull()?.let { role.id to it }
    }.toMap()
}

/** Pairwise configuration kinship of the contributors with a known profile: what says which are near-clones. */
internal fun hatchKinships(
    run: WorkflowRun, contributors: List<RoleDefinition>, reports: List<ProviderUsageRecorded>,
): Map<Set<RoleDefinitionId>, Int> {
    val profiles = hatchProfiles(run, contributors, reports)
    return contributors.flatMapIndexed { i, a ->
        contributors.drop(i + 1).mapNotNull { b ->
            val x = profiles[a.id] ?: return@mapNotNull null
            val y = profiles[b.id] ?: return@mapNotNull null
            configurationKinship(a, x.first, b, y.first, x.second, y.second)
                ?.let { setOf(a.id, b.id) to it }
        }
    }.toMap()
}

/** What is heritable about one role of the run (the genome, docs/Procedural-Ecosystem.md section 5). */
@Serializable
private data class CreatureGenes(
    val id: String,
    val source: String?,
    val model: String?,
    val authorities: List<String>,
    val tools: List<String>,
    val parents: List<String>,
)

@Serializable
private data class MatchAsk(val creatures: List<CreatureGenes>, val of: List<String>)

@Serializable
private data class SharedGenes(val a: String, val b: String, val share: Int)

/**
 * How many of their genes each pair of contributors has in common, as a percentage (`evolution.match`): Source, model,
 * authorities, tool ceiling and the memory banks they were born remembering. Instructions are not genes. A pair is left out
 * where either Source or model is unknown.
 */
internal fun hatchMatches(
    run: WorkflowRun, contributors: List<RoleDefinition>, reports: List<ProviderUsageRecorded>,
): Map<Set<RoleDefinitionId>, Int> {
    val profiles = hatchProfiles(run, contributors, reports)
    if (profiles.size < 2) return emptyMap()
    val creatures = run.roleSnapshot.map { role ->
        CreatureGenes(
            role.id.value,
            profiles[role.id]?.first,
            profiles[role.id]?.second,
            role.authorities.map { it.name },
            role.toolCeiling,
            role.parents.map { it.value },
        )
    }
    return askQueenRules<MatchAsk, List<SharedGenes>>("evolution.match", MatchAsk(creatures, contributors.map { it.id.value }))
        .associate { setOf(RoleDefinitionId(it.a), RoleDefinitionId(it.b)) to it.share }
}

/**
 * First functional mutation locus: change how the child approaches work, never what it may do.
 * The chance is the generator's amount plus what the child's Echo adds ([mutationDraw]). The run-ID draw
 * makes retrying a hatch reproducible. Only the new disabled configuration is changed.
 */
private fun mutateHatchedInstructions(
    run: WorkflowRun, child: RoleDefinition, echo: Int,
): RoleDefinition {
    if (!mutationDraw(run, echo, "instruction")) return child
    val variants = listOf(
        "Within the assigned scope, compare plausible explanations against the available evidence before choosing an approach.",
        "Within the assigned scope, prefer a small falsifiable check of a material assumption before committing to an approach.",
        "When otherwise comparable approaches are available within the assigned scope, favor reversible choices and identify material trade-offs.",
    ).filterNot { it in child.instructions }
    if (variants.isEmpty()) return child
    val choice = (("${run.id.value}:instruction-variant-v1").hashCode().toUInt() % variants.size.toUInt()).toInt()
    return child.copy(
        name = if (child.parents.size == 1) child.name.removeSuffix(" · clone") + " · variant" else child.name,
        instructions = listOf(child.instructions, variants[choice]).filter(String::isNotBlank).joinToString("\n\n"),
    )
}

@Serializable
private data class MutationAsk(val echo: Int)

/** The chance of a mutation, in hundredths of a percent: the generator's amount, and what the child's own [echo] adds (`evolution.mutationChance`). */
internal fun mutationChance(echo: Int): Int = askQueenRules("evolution.mutationChance", MutationAsk(echo))

/** Each functional locus has its own stable, independently keyed draw. */
private fun mutationDraw(run: WorkflowRun, echo: Int, locus: String): Boolean {
    val chance = mutationChance(echo)
    return ("${run.id.value}:$locus-mutation-v1").hashCode().toUInt() % 10_000u < chance.toUInt()
}

/**
 * Persist actual instruction, tool and model-source changes. An empty ceiling means unrestricted,
 * so never remove its last member. A model-source variant is restricted to a solo parent's own
 * successful sessions on different currently configured models. No arbitrary model name or
 * capability is invented. The regular provider selection and approval checks still govern work.
 */
private fun mutateHatchedGenome(
    run: WorkflowRun, child: RoleDefinition, seed: EchoBirthSeed,
    reports: List<ProviderUsageRecorded>, configuredModels: Map<AgentProviderId, String>,
): RoleDefinition {
    val echo = seed.atBirth(child.parents)
    var variant = mutateHatchedInstructions(run, child, echo)
    val ceiling = child.toolCeiling.distinct().sorted()
    if (ceiling.size > 1 && mutationDraw(run, echo, "tool")) {
        val index = (("${run.id.value}:tool-variant-v1").hashCode().toUInt() % ceiling.size.toUInt()).toInt()
        variant = variant.copy(toolCeiling = ceiling.filterIndexed { i, _ -> i != index })
    }
    val parent = child.parents.singleOrNull()
    if (parent != null && mutationDraw(run, echo, "source")) {
        val models = reportedSessionModels(run, reports)
        val observed = run.taskRuns.values.filter { it.assignedRoleId == parent &&
            it.status == TaskRunStatus.Completed && it.byAgent }.mapNotNull { task ->
            val provider = task.assignedProviderId ?: return@mapNotNull null
            val model = models[task.taskDefinitionId] ?: return@mapNotNull null
            if (configuredModels[provider] == model) provider to model else null
        }
        val unambiguous = observed.groupBy({ it.first }, { it.second })
            .mapNotNull { (provider, values) -> values.distinct().singleOrNull()?.let { provider to it } }
            .toMap()
        val baseline = child.preferredProviderId ?: observed.groupingBy { it.first }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<AgentProviderId, Int>> { it.value }
                .thenBy { it.key.value }).firstOrNull()?.key
        val baselineModel = baseline?.let(unambiguous::get)
        if (baselineModel != null) {
            val alternatives = unambiguous.entries.filter { it.key != baseline && it.value != baselineModel }
                .sortedBy { it.key.value }
            if (alternatives.isNotEmpty()) {
                val index = (("${run.id.value}:source-variant-v1").hashCode().toUInt() % alternatives.size.toUInt()).toInt()
                variant = variant.copy(preferredProviderId = alternatives[index].key)
            }
        }
    }
    if (variant != child && child.parents.size == 1) {
        variant = variant.copy(name = child.name.removeSuffix(" · clone") + " · variant")
    }
    return variant
}

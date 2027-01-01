package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.events.ProviderUsageRecorded

/*
 * The reviewer as pollinator (docs/Node-Creature-Genome.md, "The reviewer pollinates"). A reviewer visits the work
 * it reviews and carries the producers' genes forward: its nth review in a workflow is born to the reviewer and to
 * every distinct producer it has reviewed so far (reviews 1 to n, across runs). Everything here is read from the
 * runs' own records; no review is inferred.
 */

/** The Antagonist does not improve genetically: it neither pollinates nor is pollen, and it never leads a child. */
internal fun heritable(role: RoleDefinition): Boolean =
    role.executionSource == RoleExecutionSource.Agent && !isAntagonist(role)

/**
 * The Antagonist makes no feedback loops of its own: it does not mutate, give
 * birth, fall silent or die, and it builds no Echo. It is known by its id as well as its name, so a rename does not change that.
 * When it takes over a task it does so still as the Antagonist: what that task does is the Antagonist's, never the
 * role it stood in for.
 */
internal fun isAntagonist(role: RoleDefinition): Boolean =
    role.id == com.hereliesaz.geministrator.domain.BuiltInRoles.Antagonist.id ||
        classifyNodeCreatureRole(role.name) == NodeCreatureRoleKind.Antagonist

/** Reviewers whose reviews pollinate: the reviewer kinds, minus the Antagonist. */
private fun pollinates(role: RoleDefinition): Boolean = heritable(role) && isReviewerRoleName(role.name)

/** One attributable review: [reviewer]'s role reviewed [producer]'s role's work, whatever the verdict. */
internal data class PollenVisit(
    val reviewer: RoleDefinitionId,
    val producer: RoleDefinitionId,
    val atEpochMillis: Long,
    val consumerTask: String,
)

/**
 * The run's attributable reviews, in the order the review sessions first received the producer's work. Only a
 * single-source review with a stated, attributable verdict ([reportedReviewVerdict]) counts, so a multi-source or
 * unverdicted review is not a visit. Replayed work and stale sessions are excluded by the delivery evidence.
 */
internal fun pollenVisits(run: WorkflowRun, reports: List<ProviderUsageRecorded>): List<PollenVisit> {
    val definition = run.definitionSnapshot ?: return emptyList()
    val roles = run.roleSnapshot.associateBy { it.id }
    if (roles.isEmpty()) return emptyList()
    val deliveries = reportedArtifactDeliveries(run, reports)
    val tasks = definition.tasks.associateBy { it.id }
    val visits = mutableListOf<PollenVisit>()
    for (consumer in definition.tasks) {
        val target = run.taskRuns[consumer.id] ?: continue
        if (!(target.executor ?: consumer.effectiveExecutor()).isAgent) continue
        val reviewer = target.assignedRoleId?.let(roles::get)?.takeIf(::pollinates) ?: continue
        val sourceId = consumer.dependsOn.singleOrNull() ?: continue
        val source = run.taskRuns[sourceId] ?: continue
        val sourceDef = tasks[sourceId] ?: continue
        if (!(source.executor ?: sourceDef.effectiveExecutor()).isAgent) continue
        val producer = source.assignedRoleId?.let(roles::get)?.takeIf(::heritable) ?: continue
        // Reviewing its own role's work, a reviewer carries no producer's genes: nothing to pollinate with.
        if (producer.id == reviewer.id) continue
        reportedReviewVerdict(run, sourceId, consumer, deliveries) ?: continue
        val artifacts = source.artifacts.filter { it.taskRunId == source.id }.map { it.id.value }.toSet()
        val time = reports.asSequence().filter { event ->
            event.workflowRunId == run.id && event.taskDefinitionId == consumer.id &&
                event.providerId == target.assignedProviderId && event.providerRunId == target.providerRunId &&
                event.tokensAvoided == 0L && event.deliveredArtifactIds.orEmpty().any { it in artifacts }
        }.minOfOrNull { it.occurredAtEpochMillis } ?: continue
        visits += PollenVisit(reviewer.id, producer.id, time, consumer.id.value)
    }
    return visits.sortedWith(compareBy({ it.atEpochMillis }, { it.consumerTask }))
}

/** The nth review a reviewer performed in a workflow, and who its child is born to. */
internal data class Pollination(
    val workflow: WorkflowDefinitionId,
    val reviewer: RoleDefinitionId,
    /** 1 for the reviewer's first review in the workflow. */
    val index: Int,
    /** The reviewer first, then the distinct producers it has reviewed through review [index], oldest first. */
    val parents: List<RoleDefinitionId>,
    val sourceRun: WorkflowRunId,
    /** How many children make one block, of which one follows the reviewer: as it stood when [sourceRun] was made. */
    val block: Int = POLLEN_BLOCK,
) {
    val childId: RoleDefinitionId get() = RoleDefinitionId("pollen-${workflow.value}-${reviewer.value}-$index")
}

/** Most parents a child carries unless an agent queen sets another number: the reviewer and the seven most recently reviewed distinct producers. */
internal const val MAX_POLLEN_PARENTS = 8

/**
 * Per-workflow tally of what each reviewer has reviewed, across the workflow's settled runs. Feed it only runs of
 * one workflow, oldest first. Replaying a run is a no-op, so a rebuilt history gives the same pollinations.
 */
internal data class PollenHistory(
    val workflow: WorkflowDefinitionId,
    private val reviewed: Map<RoleDefinitionId, List<RoleDefinitionId>> = emptyMap(),
    val pollinations: List<Pollination> = emptyList(),
    private val seen: Set<WorkflowRunId> = emptySet(),
) {
    fun advance(run: WorkflowRun, reports: List<ProviderUsageRecorded>): PollenHistory {
        if (run.id in seen || run.workflowDefinitionId != workflow) return this
        val tally = reviewed.toMutableMap()
        val born = pollinations.toMutableList()
        val values = EcologyValueBook.at(run.createdAtEpochMillis)
        for (visit in pollenVisits(run, reports)) {
            val list = tally[visit.reviewer].orEmpty() + visit.producer
            tally[visit.reviewer] = list
            // Newest last; a producer reviewed again moves to its newest position, and the reviewer is never its own pollen.
            val producers = list.filter { it != visit.reviewer }.asReversed().distinct().asReversed()
            val parents = listOf(visit.reviewer) + producers.takeLast(values.pollenParents - 1)
            born += Pollination(workflow, visit.reviewer, list.size, parents, run.id, values.pollenBlock)
        }
        return PollenHistory(workflow, tally, born, seen + run.id)
    }
}

/** Children per reviewer lineage in each block unless an agent queen sets another number: one follows the reviewer, the other four a producer. */
internal const val POLLEN_BLOCK = 5

/**
 * Exactly one child in every block of [POLLEN_BLOCK] (reviews 1 to 5, 6 to 10, ...) of a reviewer in a workflow follows
 * the reviewer's own line: one out of every five. A stable hash of the workflow, the reviewer and the block picks which
 * of the five it is, so the position varies but the ratio never does.
 */
internal fun followsReviewer(p: Pollination): Boolean {
    val block = (p.index - 1) / p.block
    val slot = ("${p.workflow.value}:${p.reviewer.value}:$block:lead-v2").hashCode().toUInt() % p.block.toUInt()
    return (p.index - 1) % p.block == slot.toInt()
}

/**
 * The child of one pollination, born unadopted (disabled) like every hatch, or null when there is nothing to make it
 * from: a parent missing from [roles] or not an agent. Ceilings with nothing in common leave the lead's (or the first parent's that
 * has one), and where one surface alias is bound two ways the first parent's binding stands, the lead's before the rest.
 * [followsReviewer] decides whose line it follows: one in five follows the reviewer, so the reviewer lineage can itself
 * improve, and the other four follow one of the producers. The child takes its lead's name, authorities and
 * instructions; the other parents add capabilities and surfaces. It never gains an authority.
 */
internal fun pollinatedChild(pollination: Pollination, roles: Map<RoleDefinitionId, RoleDefinition>): RoleDefinition? {
    val parents = pollination.parents.map { roles[it] ?: return null }
    if (parents.any { !heritable(it) }) return null
    val reviewer = parents.first()
    val producers = parents.drop(1)
    val id = pollination.childId
    val lead = if (producers.isEmpty() || followsReviewer(pollination)) reviewer
        else producers[(("${id.value}:producer-v1").hashCode().toUInt() % producers.size.toUInt()).toInt()]
    val ordered = listOf(lead) + parents.filter { it.id != lead.id }
    // Empty means no ceiling, so ceilings with nothing in common leave the first one: an empty one would widen it.
    val ceilings = ordered.map { it.toolCeiling }.filter { it.isNotEmpty() }
    val ceiling = ceilings.reduceOrNull { kept, next -> kept.filter { it in next } }?.ifEmpty { ceilings.first() }
    val caps = parents.mapNotNull { it.effectiveTokenBudget() }.sorted()
    val cap = when {
        caps.isEmpty() -> null
        caps.size % 2 == 1 -> caps[caps.size / 2]
        else -> medianParentalCap(caps[caps.size / 2 - 1], caps[caps.size / 2])
    }
    return lead.copy(
        id = id,
        name = "${lead.name} · pollen ${pollination.index}",
        toolCeiling = ceiling.orEmpty(),
        tokenBudget = null,
        budgetClass = null,
        geneticTokenCap = cap,
        preferredProviderId = lead.preferredProviderId ?: ordered.firstNotNullOfOrNull { it.preferredProviderId },
        capabilitiesRequired = parents.flatMapTo(linkedSetOf()) { it.capabilitiesRequired },
        surfaces = ordered.flatMap { it.surfaces }.distinctBy { it.alias },
        enabled = false,
        dormant = false,
        parents = pollination.parents,
        hatchedFromRunId = pollination.sourceRun.value,
    )
}

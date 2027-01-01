package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.holding
import com.hereliesaz.geministrator.domain.recordsOf
import com.hereliesaz.geministrator.domain.sessionsOf
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.queen.TRAINING_DRAFT_SUFFIX
import com.hereliesaz.geministrator.workflow.ArtifactVerdict
import com.hereliesaz.geministrator.workflow.ArtifactVerdicts
import com.hereliesaz.geministrator.workflow.GATE_VERDICT_BLOCKED
import com.hereliesaz.geministrator.workflow.HALL_MONITOR_REPORT_ID_METADATA
import com.hereliesaz.geministrator.workflow.HALL_MONITOR_REVIEW_VERDICT_METADATA
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The swarm as an ecology (docs/Ecology-and-the-Swarm.md): a creature's four needs, read from the run and nothing else
 * (docs/Ecology-and-the-Swarm.md, the binding rule). A need with no data behind it is null and shown
 * as not reported, never estimated.
 *
 * Cumulative Echo uses recorded artifact delivery and model evidence. Delivery does not establish
 * semantic reliance, memory reads, contamination, sepsis, independence or a completed review.
 */
internal data class CreatureNeeds(
    /** Diagnostic ratio of current comparable delivered input paths; not the cumulative health score. */
    val echo: Int,
    val echoState: EchoState,
    /** 0..100: its reliability in this run; retries and failures cost it. */
    val integrity: Int,
    /** 0..100 of its agent's token budget left in this run; null when the user set no budget. */
    val budget: Int?,
    /** Tokens its provider has reported spending on it; null when none were reported. */
    val tokensSpent: Long?,
    /** Percentage of reporting downstream sessions with matching delivery; null if none report. */
    val outputUsed: Int?,
    /** Another task with high configuration overlap and matching reported provider/model. */
    val nearClone: String?,
    /** Completed, attributable review outcomes from reviewers with near-identical configurations. */
    val selfReviews: Int,
    val reviews: Int,
    /** Number of comparable active paths. Zero means Echo exposure is not reported. */
    val echoComparablePaths: Int = 0,
    /** Whether there is a planned downstream path, distinct from unknown delivery. */
    val hasDownstream: Boolean = false,
    /** Attributable stated review outcomes, not independent proof of work quality or approval authority. */
    val reviewApprovals: Int = 0,
    val reviewRevisions: Int = 0,
    val reviewRejections: Int = 0,
    /** Cumulative recorded Echo in hundredths of one point; null when no comparable history exists. */
    val echoHundredths: Int? = null,
    /** Cumulative Resonance in hundredths (see Resonance.kt); null when no downstream evidence exists. */
    val resonanceHundredths: Int? = null,
    /** Distinct stored memory nodes carried in this task's successful requests (MemoryProvenance.kt); null when unreported. */
    val memoryNodesCarried: Int? = null,
    /** Delivered inputs whose producer's role is septic (Echo 85 or more): each costs this task 2 integrity. */
    val septicInputs: Int = 0,
    /** Distinct partner tasks (upstream and downstream) against what its token allowance lets it hold; null for a programmatic task. */
    val synapses: Int? = null,
    val synapseCapacity: Int? = null,
    /** Partners beyond its capacity: each costs 2 integrity. */
    val synapseExcess: Int = 0,
    /** Observed model tier, tolerance, resilience and signal efficiency (OperationalGenome.kt); null where there is no evidence. */
    val traits: OperationalTraits? = null,
)

internal enum class EchoState { Grounded, SelfAbsorbed, Fevered, Insane }

/** [echo] is in hundredths of a point; the three thresholds are values an agent queen may set. */
internal fun echoStateOf(echo: Int, values: EcologyValues = EcologyValues()): EchoState = when {
    echo >= values.echoSeptic -> EchoState.Insane
    echo >= values.echoFevered -> EchoState.Fevered
    echo >= values.echoSelfAbsorbed -> EchoState.SelfAbsorbed
    else -> EchoState.Grounded
}

/** The kinds whose work is reviewing others' work: Echo counts them, and the Swarm filters on them. */
internal val REVIEWER_KINDS = setOf(
    NodeCreatureRoleKind.QaEngineer,
    NodeCreatureRoleKind.AdversarialReviewer,
    NodeCreatureRoleKind.CodeReviewer,
    NodeCreatureRoleKind.CrashTestDummy,
    NodeCreatureRoleKind.Antagonist,
    NodeCreatureRoleKind.HallMonitor,
    NodeCreatureRoleKind.ComplianceOfficer,
)

/** Whether a role, by its name, is a reviewer (see [REVIEWER_KINDS]). */
internal fun isReviewerRoleName(roleName: String): Boolean = classifyNodeCreatureRole(roleName) in REVIEWER_KINDS

/**
 * Resolve only consistent model reports bound to the run's exact current task session.
 * Old, missing, mixed and replayed reports cannot establish a single model. This is
 * provider-reported identity, not independent attestation or an exhaustive inference trace.
 */
internal fun reportedSessionModels(run: WorkflowRun, reports: List<ProviderUsageRecorded>): Map<TaskDefinitionId,String> {
    val grouped=reports.filter { event ->
        val task=run.taskRuns[event.taskDefinitionId]
        event.workflowRunId==run.id && task!=null &&
            event.providerId==task.assignedProviderId && event.providerRunId==task.providerRunId
    }.groupBy { it.taskDefinitionId }
    return grouped.mapNotNull { (id, events) ->
        if(events.any { it.modelConsistent!=true || it.model.isNullOrBlank() || it.tokensAvoided!=0L }) null
        else events.mapNotNull { it.model }.distinct().singleOrNull()?.let { id to it }
    }.toMap()
}

/**
 * Exact current-session delivery evidence from the existing journal. Missing evidence is unknown.
 * Duplicate reports cannot amplify the set; replayed work is excluded.
 */
internal fun reportedArtifactDeliveries(run: WorkflowRun, reports: List<ProviderUsageRecorded>): Map<TaskDefinitionId, Set<String>> =
    reports.filter { event ->
        val task = run.taskRuns[event.taskDefinitionId]
        event.workflowRunId == run.id && task != null && event.providerId == task.assignedProviderId &&
            event.providerRunId == task.providerRunId && task.status != TaskRunStatus.Ready &&
            event.tokensAvoided == 0L && event.deliveredArtifactIds != null
    }.groupBy { it.taskDefinitionId }.mapValues { (_, events) ->
        events.flatMap { it.deliveredArtifactIds.orEmpty() }.toSet()
    }

/**
 * Null means unreported; only exact current producer artifact IDs can match. The hive's light reads the same rule's "yes" in Rust
 * (`aive_core::signals`); NativeRunSignalsTest holds the two together.
 */
internal fun artifactDelivered(
    run: WorkflowRun, producer: TaskDefinitionId, consumer: TaskDefinitionId,
    deliveries: Map<TaskDefinitionId, Set<String>>,
): Boolean? {
    val source = run.taskRuns[producer] ?: return null
    if (source.status != TaskRunStatus.Completed) return null
    val ids = deliveries[consumer] ?: return null
    // Providers hand over only artifacts with text, so a producer with none had nothing to deliver: that is
    // "cannot be shown", unknown, not "passed over".
    val deliverable = source.artifacts.filter { it.taskRunId == source.id && !it.textContent.isNullOrBlank() }
    if (deliverable.isEmpty()) return null
    return deliverable.any { it.id.value in ids }
}

/**
 * Read a stated outcome on a single-source review path. A multi-source review has no reliable
 * per-source attribution in the generic verdict format, so do not distribute its verdict to every
 * producer. A Hall Monitor review must additionally name the actual delivered report.
 * The current consumer must have finished, or have been failed specifically by a blocking verdict.
 * No outcome grants authority or establishes that the producer subsequently received the review.
 */
internal fun reportedReviewVerdict(
    run: WorkflowRun,
    producer: TaskDefinitionId,
    review: TaskDefinition,
    deliveries: Map<TaskDefinitionId, Set<String>>,
): ArtifactVerdict? {
    if (review.dependsOn != setOf(producer)) return null
    if (artifactDelivered(run, producer, review.id, deliveries) != true) return null
    val source = run.taskRuns[producer] ?: return null
    val consumer = run.taskRuns[review.id] ?: return null
    val blocked = consumer.status == TaskRunStatus.Failed && consumer.blockingReason?.code == GATE_VERDICT_BLOCKED
    if (consumer.status != TaskRunStatus.Completed && !blocked) return null
    val deliveredIds = deliveries[review.id] ?: return null
    val sourceArtifacts = source.artifacts.filter { it.taskRunId == source.id && it.id.value in deliveredIds }
    // Unknown additional inputs make even a single planned dependency ambiguous.
    if (sourceArtifacts.map { it.id.value }.toSet() != deliveredIds) return null
    val verdicts = consumer.artifacts
        .filter { it.taskRunId == consumer.id && it.kind in setOf(ArtifactKind.Review, ArtifactKind.Verification, ArtifactKind.HallMonitorReview) }
        .map { artifact ->
            val hallVerdict = artifact.metadata[HALL_MONITOR_REVIEW_VERDICT_METADATA]
            if (artifact.kind == ArtifactKind.HallMonitorReview || hallVerdict != null) {
                val reportId = artifact.metadata[HALL_MONITOR_REPORT_ID_METADATA] ?: return null
                val matches = sourceArtifacts.filter { it.kind == ArtifactKind.HallMonitorReport &&
                    (it.metadata[HALL_MONITOR_REPORT_ID_METADATA] ?: it.id.value) == reportId }
                if (matches.size != 1) return null
                ArtifactVerdicts.parse(hallVerdict ?: return null)
            } else ArtifactVerdicts.of(artifact)
        }
    val verdict = verdicts.distinct().singleOrNull() ?: return null
    return verdict.takeUnless { blocked && !it.blocks }
}

/** Shared run-correlated journal projection for the inspector and tissue, never the GPU. */
/** The newest observed peer-note events, for a creature card's Collaboration line (empty where none are served). */
internal val LocalPeerEvents = staticCompositionLocalOf<List<com.hereliesaz.geministrator.workflow.CognitiveEvent>> { emptyList() }

/** The disputes being settled at this moment, for the light on the ones in them (empty where none are served). */
internal val LocalDisputesInProgress = staticCompositionLocalOf<List<DisputeInProgress>> { emptyList() }

internal val LocalModelUsageReports = staticCompositionLocalOf<List<ProviderUsageRecorded>> { emptyList() }

/** Observed operational traits per agent role (OperationalGenome.kt), rebuilt like Echo. */
internal val LocalOperationalTraits = staticCompositionLocalOf<Map<RoleDefinitionId, OperationalTraits>> { emptyMap() }

/** Shared Resonance per agent role (Resonance.kt), rebuilt the same way as Echo. */
internal val LocalCumulativeResonance = staticCompositionLocalOf<Map<RoleDefinitionId, Int>> { emptyMap() }

/** What crossed each of the shown hive's dependencies over its settled runs (TissueLife.kt), by (upstream, downstream) task ids. */
internal val LocalSynapseUse = staticCompositionLocalOf<Map<Pair<String, String>, SynapseUse>> { emptyMap() }

/** The swarms judged poor: their Resonance counts them as barren, and a creature born of one says so. */
internal val LocalSwarmMarks = staticCompositionLocalOf { com.hereliesaz.geministrator.workflow.improvement.SwarmMarks() }

/** What each provider's requests usually took over the settled runs before the shown one (TissueLife.kt); a provider with too little record is absent. */
internal val LocalUsualPace = staticCompositionLocalOf<Map<com.hereliesaz.geministrator.domain.AgentProviderId, Long>> { emptyMap() }

/** Shared cumulative projection, keyed by actual agent role rather than task. */
internal val LocalCumulativeEcho = staticCompositionLocalOf<Map<RoleDefinitionId, Int>> { emptyMap() }

/**
 * Provisional overlap: provider 20 and model 30 retain the previous provider-half weight;
 * exact instructions 30 and declared capability/authority/tool/surface contract 20.
 * Missing model/provider evidence is unknown, not a clone or a stranger.
 */
internal fun configurationKinship(
    a: RoleDefinition, providerA: String?, b: RoleDefinition, providerB: String?,
    modelA: String?, modelB: String?,
    values: EcologyValues = EcologyValues(),
): Int? {
    if(a.executionSource!=RoleExecutionSource.Agent || b.executionSource!=RoleExecutionSource.Agent ||
        providerA.isNullOrBlank() || providerB.isNullOrBlank() ||
        modelA.isNullOrBlank() || modelB.isNullOrBlank()) return null
    val provider=if(providerA==providerB) values.kinshipSource else 0
    val model=if(modelA==modelB) values.kinshipModel else 0
    // Exact instruction text avoids treating a negated safety constraint as equivalent.
    val instructions=if(a.instructions==b.instructions && a.keeperInstructions==b.keeperInstructions) values.kinshipInstructions else 0
    val contract=if(a.capabilitiesRequired==b.capabilitiesRequired &&
        a.authorities==b.authorities && a.toolCeiling.toSet()==b.toolCeiling.toSet() &&
        a.surfaces==b.surfaces) values.kinshipContract else 0
    return provider+model+instructions+contract
}

/** Near-clone threshold from Node-Creature-Genome.md; applied only to comparable configurations. */
internal const val NEAR_CLONE_KINSHIP = 95

/** Above this match between its parents, the share of genes they have in common, a child is inbred (the owner, 2026-12-30). Being unlike never adds a risk. */
internal const val INBREEDING_KINSHIP = 60

/**
 * The Echo, in hundredths, that a child gets from its parents being alike: none up to [INBREEDING_KINSHIP], then 1.5 points for each
 * point of match, 60 points for identical parents (the rate is provisional). Echo adds to the chance of a mutation, so the inbred carry more.
 * Both numbers are values an agent queen may set.
 */
internal fun inbreedingEcho(match: Int, values: EcologyValues = EcologyValues()): Int =
    (match - values.inbreedingKinship).coerceIn(0, 100 - values.inbreedingKinship) * values.inbreedingRate

/** Settlement evidence for the actual persisted lineage, not a newly simulated hatch. */
internal data class EchoBirthSeed(
    val source: WorkflowRunId,
    val contributors: Set<RoleDefinitionId>,
    val balances: Map<RoleDefinitionId, Int>,
    /** Configuration kinship by pair ([hatchKinships]); it says which pairs are near-clones. */
    val kinships: Map<Set<RoleDefinitionId>, Int>,
    /** The share of genes by pair ([hatchMatches]); what makes a child inbred. */
    val matches: Map<Set<RoleDefinitionId>, Int>,
    val values: EcologyValues = EcologyValues(),
) {
    /** Solo copies the parent; near-clones sum both; other hybrids inherit a share (a quarter unless set) of the contributors' mean. A pair adds its [inbreedingEcho]. */
    fun inherited(parents: List<RoleDefinitionId>): Int? {
        val unique = parents.toSet()
        if (parents.size != unique.size || !contributors.containsAll(unique)) return null
        if (parents.size == 1) return balances[parents.single()].takeIf { contributors.size == 1 }
        // The first two are the pair the child was recombined from; later parents each gave one functional
        // locus (Hatchery.withExtraParents) and add nothing to the inherited Echo.
        val pair = parents.take(2)
        val kinship = kinships[pair.toSet()] ?: return null
        val match = matches[pair.toSet()] ?: return null
        if (kinship >= values.nearCloneKinship) {
            val a = balances[pair[0]] ?: return null
            val b = balances[pair[1]] ?: return null
            return (a + b + inbreedingEcho(match, values)).coerceAtMost(10_000)
        }
        val held = contributors.map { balances[it] ?: return null }
        val share = (held.sum().toLong() * values.inheritShare / (held.size * 100)).toInt()
        return (share + inbreedingEcho(match, values)).coerceAtMost(10_000)
    }

    /** What Echo adds to a birth's chance of mutating: the child's own, or, where a parent's balance is unknown, what the pair's likeness alone gives. */
    fun atBirth(parents: List<RoleDefinitionId>): Int =
        inherited(parents) ?: parents.take(2).takeIf { it.size == 2 }?.let { matches[it.toSet()] }?.let { inbreedingEcho(it, values) } ?: 0
}

/**
 * Pure projection over retained run snapshots and their existing journals. Replaying a run is
 * idempotent. Birth candidates have no effect until the actual lineage appears in a snapshot.
 * Missing historical snapshots, kinship or parental balances remain unreported.
 */
internal data class EchoHistory(
    val balances: Map<RoleDefinitionId, Int> = emptyMap(),
    private val births: Map<RoleDefinitionId, EchoBirthSeed> = emptyMap(),
    private val seen: Set<WorkflowRunId> = emptySet(),
) {
    /** Apply an observed hatch once; later changes to parents never rewrite the seed. */
    fun withBirths(roles: List<RoleDefinition>): EchoHistory {
        val next = balances.toMutableMap()
        for (role in roles) {
            val seed = births[role.id] ?: continue
            if (role.id !in next && role.executionSource == RoleExecutionSource.Agent &&
                role.hatchedFromRunId == seed.source.value) {
                seed.inherited(role.parents)?.let { next[role.id] = it }
            }
        }
        // A creature made from one parent outside a hatch (the queen's creature.make) is that parent again: it begins with
        // the parent's Echo, so making a copy launders nothing. A training draft is not a creature that is kept.
        val made = roles.filter {
            it.executionSource == RoleExecutionSource.Agent && it.hatchedFromRunId == null && it.parents.size == 1 &&
                !it.id.value.endsWith(TRAINING_DRAFT_SUFFIX)
        }
        do {
            var seeded = false
            for (role in made) {
                if (role.id in next) continue
                next[role.id] = next[role.parents.single()] ?: continue
                seeded = true
            }
        } while (seeded)
        return copy(balances = next)
    }

    /**
     * Count each positively reported source/current consumer session path once. Rates are
     * the documented bench rates in hundredths: own output +60, near-clone +40,
     * a stranger below 85 kinship -4 * (90 - kinship). The intermediate band is neutral.
     * Delivery is an exposure proxy, not proof of reliance.
     *
     * Beyond reads (see EchoEffects.kt): memory the creature's own role wrote, carried in its successful
     * requests ([memoryAuthors]: `memory-node:<id>` to the roles that wrote it), a criticism returned to the producer
     * that it received, a fevered creature ignoring that criticism, and a septic producer's contagion.
     */
    fun advance(
        run: WorkflowRun, reports: List<ProviderUsageRecorded>,
        memoryAuthors: Map<String, Set<RoleDefinitionId>> = emptyMap(),
    ): EchoHistory {
        if (run.id in seen) return this
        val seeded = withBirths(run.roleSnapshot)
        val definition = run.definitionSnapshot ?: return seeded
        val roles = run.roleSnapshot.associateBy { it.id }
        if (roles.isEmpty()) return seeded
        val tasks = definition.tasks.associateBy { it.id }
        val values = EcologyValueBook.at(run.createdAtEpochMillis)
        // A drained batch contains a set, not individual model calls. Count paths, not reports.
        val steps = mutableListOf<EchoStep>()
        // Every attempt is counted, not only the one each task holds now: another adds to what came before.
        for (consumer in definition.tasks) {
            for (target in run.sessionsOf(consumer.id)) {
                if (!(target.executor ?: consumer.effectiveExecutor()).isAgent) continue
                val own = target.assignedRoleId?.let(roles::get) ?: continue
                if (own.executionSource != RoleExecutionSource.Agent || isAntagonist(own)) continue
                val deliveries = reportedArtifactDeliveries(run.holding(target), reports)
                for (sourceId in consumer.dependsOn) {
                    // The latest record of the sender whose output this session was given.
                    val view = run.recordsOf(sourceId).asReversed().asSequence().map { run.holding(it, target) }
                        .firstOrNull { artifactDelivered(it, sourceId, consumer.id, deliveries) == true } ?: continue
                    val source = view.taskRuns.getValue(sourceId)
                    val sourceDef = tasks[sourceId] ?: continue
                    val sourceAgent = (source.executor ?: sourceDef.effectiveExecutor()).isAgent
                    val peer = source.assignedRoleId?.let(roles::get)
                    val models = reportedSessionModels(view, reports)
                    val score = if (sourceAgent) {
                        if (peer == null) continue
                        configurationKinship(own, target.assignedProviderId?.value, peer,
                            source.assignedProviderId?.value, models[consumer.id], models[sourceId], values) ?: continue
                    } else 0
                    val delta = when {
                        sourceAgent && own.id == peer?.id -> values.echoOwnOutput
                        score >= values.nearCloneKinship -> values.echoNearClone
                        score < values.echoStrangerBelow ->
                            -values.echoStrangerPerPoint * (values.echoStrangerFrom - score).coerceAtLeast(0)
                        else -> 0
                    }
                    val sourceArtifacts = source.artifacts.filter { it.taskRunId == source.id }.map { it.id.value }.toSet()
                    val time = reports.asSequence().filter { event ->
                        event.workflowRunId == run.id && event.taskDefinitionId == consumer.id &&
                            event.providerId == target.assignedProviderId && event.providerRunId == target.providerRunId &&
                            event.tokensAvoided == 0L && event.deliveredArtifactIds.orEmpty().any { it in sourceArtifacts }
                    }.minOfOrNull { it.occurredAtEpochMillis } ?: continue
                    steps += EchoStep(time, consumer.id.value, sourceId.value, own.id, delta, EchoStepKind.Read,
                        peer?.id.takeIf { sourceAgent })
                }
            }
        }
        steps += memoryEchoSteps(run, reports, roles, memoryAuthors)
        for (earlier in run.earlierAttempts.map { it.taskDefinitionId }.distinct()) {
            // The sessions the task no longer holds; the one it holds is in the step above.
            for (session in run.sessionsOf(earlier).filter { it.providerRunId != run.taskRuns[earlier]?.providerRunId }) {
                steps += memoryEchoSteps(run.holding(session), reports, roles, memoryAuthors).filter { it.a == earlier.value }
            }
        }
        steps += criticismEchoSteps(run, reports, roles)
        // One crossing to Rust (aive-core `advance_echo`) on the JVM targets.
        val next = applyEchoSteps(seeded.balances, steps, values)
        val contributors = hatchContributors(run, run.roleSnapshot)
        val newBirths = if (run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed &&
            contributors.isNotEmpty()) {
            val ids = contributors.map { it.id }.toSet()
            val seed = EchoBirthSeed(run.id, ids, next.filterKeys { it in ids },
                hatchKinships(run, contributors, reports), hatchMatches(run, contributors, reports), values)
            seeded.births + (RoleDefinitionId("hatch-${run.id.value}") to seed)
        } else seeded.births
        return EchoHistory(next, newBirths, seeded.seen + run.id)
    }
}

internal fun creatureNeeds(
    taskId: TaskDefinitionId,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
    modelReports: List<ProviderUsageRecorded> = emptyList(),
    cumulative: Map<RoleDefinitionId, Int> = emptyMap(),
    resonance: Map<RoleDefinitionId, Int> = emptyMap(),
    traits: Map<RoleDefinitionId, OperationalTraits> = emptyMap(),
): CreatureNeeds? {
    val tasks = definition.tasks.associateBy(TaskDefinition::id)
    val task = tasks[taskId] ?: return null
    // Historical runs keep their own configurations; later roster edits cannot rewrite their ancestry.
    val rolesById = if(run.roleSnapshot.isNotEmpty()) run.roleSnapshot.associateBy(RoleDefinition::id)
        else roles.associateBy(RoleDefinition::id)

    fun role(id: TaskDefinitionId): RoleDefinition? =
        (run.taskRuns[id]?.assignedRoleId ?: tasks[id]?.roleId)?.let(rolesById::get)

    fun agent(id: TaskDefinitionId): Boolean {
        val t=tasks[id] ?: return false
        return (run.taskRuns[id]?.executor ?: t.effectiveExecutor()).isAgent
    }

    val models=reportedSessionModels(run,modelReports)
    val values = EcologyValueBook.at(run.createdAtEpochMillis)
    fun kinship(other: TaskDefinitionId): Int? {
        if(!agent(taskId) || !agent(other)) return null
        val own=role(taskId) ?: return null
        val peer=role(other) ?: return null
        return configurationKinship(own,run.taskRuns[taskId]?.assignedProviderId?.value,
            peer,run.taskRuns[other]?.assignedProviderId?.value,models[taskId],models[other],values)
    }

    fun isReviewer(id: TaskDefinitionId): Boolean =
        agent(id) && role(id)?.let { isReviewerRoleName(it.name) } == true

    val dependents = definition.tasks.filter { taskId in it.dependsOn }.map(TaskDefinition::id)
    val deliveries = reportedArtifactDeliveries(run, modelReports)
    // Only incoming deliveries contribute to exposure. Outgoing review outcomes are separate:
    // a reviewer seeing work does not establish that its producer ever saw the review.
    val inputs = task.dependsOn.filter { artifactDelivered(run, it, taskId, deliveries) == true }
    val reviewOutcomes = dependents.mapNotNull { id ->
        val review = tasks[id] ?: return@mapNotNull null
        if (!isReviewer(id)) return@mapNotNull null
        reportedReviewVerdict(run, taskId, review, deliveries)?.let { id to it }
    }
    fun exposure(id: TaskDefinitionId): Int? {
        if(!agent(taskId)) return null
        // A completed programmatic dependency is a distinct source, not a model clone.
        return if(!agent(id)) 0 else kinship(id)
    }
    val voices=inputs.distinct().mapNotNull(::exposure)
    val reviewScores=reviewOutcomes.mapNotNull { (id, _) -> kinship(id) }
    val selfReviews=reviewScores.count { it>=values.nearCloneKinship }
    val echo=if(voices.isEmpty()) 0 else voices.count { it>=values.nearCloneKinship }*100/voices.size

    val taskRun = run.taskRuns[taskId]
    val attempt = taskRun?.attempt ?: 1
    val failed = taskRun?.status == TaskRunStatus.Failed || taskRun?.status == TaskRunStatus.Escalated
    val septicInputs = inputs.distinct().count { id ->
        val producer = run.taskRuns[id]?.assignedRoleId
        agent(taskId) && producer != null && producer != taskRun?.assignedRoleId && agent(id) &&
            (cumulative[producer] ?: 0) >= values.echoSeptic
    }
    // Synapses are the distinct tasks it is wired to, both ways. What its token allowance lets it hold is enforced as a
    // cost, never as a refusal: a workflow is not blocked for wiring a creature past its capacity.
    val partners = (task.dependsOn + dependents).filter { it != taskId }.toSet()
    val capacity = if (agent(taskId)) synapseCapacities(rolesById.values)[taskRun?.assignedRoleId ?: task.roleId] else null
    val synapseExcess = if (capacity == null) 0 else maxOf(0, partners.size - capacity)
    val integrity = (100 - values.integrityRetry * (attempt - 1) - (if (failed) values.integrityFailure else 0) -
        values.integritySeptic * septicInputs - values.integritySynapse * synapseExcess).coerceIn(0, 100)

    // The budget belongs to the agent (its role) and covers everything it spends in this run.
    val roleId = taskRun?.assignedRoleId ?: task.roleId
    val echoHundredths = if (agent(taskId)) taskRun?.assignedRoleId?.let(cumulative::get) else null
    val budgetLeft = roleId?.let(rolesById::get)?.effectiveTokenBudget()?.let { cap ->
        val spent = run.taskRuns.values.filter { it.assignedRoleId == roleId }.sumOf { it.usage?.totalTokens ?: 0 }
        (100 - spent * 100 / cap).coerceIn(0, 100).toInt()
    }

    val knownDeliveries = dependents.mapNotNull { artifactDelivered(run, taskId, it, deliveries) }
    val outputUsed = knownDeliveries.takeIf { it.isNotEmpty() }?.let { known ->
        known.count { it } * 100 / known.size
    }
    val nearClone = definition.tasks.asSequence()
        .filter { it.id != taskId }
        .mapNotNull { peer -> kinship(peer.id)?.let { peer to it } }
        .filter { (_, score) -> score >= values.nearCloneKinship }
        .sortedWith(compareByDescending<Pair<TaskDefinition,Int>> { it.second }.thenBy { it.first.id.value })
        .firstOrNull()?.first?.name

    return CreatureNeeds(
        echo = echo,
        echoState = echoStateOf(echoHundredths ?: 0, values),
        integrity = integrity,
        budget = budgetLeft,
        tokensSpent = taskRun?.usage?.totalTokens,
        outputUsed = outputUsed,
        nearClone = nearClone,
        selfReviews = selfReviews,
        reviews = reviewScores.size,
        echoComparablePaths = voices.size,
        hasDownstream = dependents.isNotEmpty(),
        reviewApprovals = reviewOutcomes.count { it.second == ArtifactVerdict.Approve },
        reviewRevisions = reviewOutcomes.count { it.second == ArtifactVerdict.Revise },
        reviewRejections = reviewOutcomes.count { it.second == ArtifactVerdict.Reject },
        echoHundredths = echoHundredths,
        resonanceHundredths = if (agent(taskId)) taskRun?.assignedRoleId?.let(resonance::get) else null,
        memoryNodesCarried = reportedMemoryReads(run, modelReports)[taskId]?.size,
        septicInputs = septicInputs,
        synapses = if (capacity == null) null else partners.size,
        synapseCapacity = capacity,
        synapseExcess = synapseExcess,
        traits = if (agent(taskId)) (taskRun?.assignedRoleId ?: task.roleId)?.let(traits::get) else null,
    )
}

package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.plusLeftOut
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.queen.failedAttempts
import com.hereliesaz.geministrator.workflow.CognitiveEvent
import com.hereliesaz.geministrator.workflow.CognitiveEventKind

/**
 * The life events a run records beside its deliveries (docs/Ecology-and-the-Swarm.md, "The ledger"): each set holds task ids, and
 * each is a plain reading of the run's own records. Nothing here changes routing, spending or approval.
 */
internal data class TissueLife(
    /** Its provider failed it: it waits before asking again, or it was moved to another provider and has not finished. */
    val cutOff: Set<String> = emptySet(),
    /** At least two of its attempts failed and it is still being tried. */
    val refiring: Set<String> = emptySet(),
    /** Work from [OVERDRIVEN_PRODUCERS] or more agents reached it, and none of them is a reviewer. */
    val overdriven: Set<String> = emptySet(),
    /** Ready to start, with every place the hive allows at once taken. */
    val crowded: Set<String> = emptySet(),
    /** It failed, and the step that waits for its failure has completed. */
    val cleared: Set<String> = emptySet(),
    /** Its role has [EcologyValues.lowBudgetPercent] or less of its token budget left, and it has not finished. */
    val lowBudget: Set<String> = emptySet(),
    /** Its provider is in trouble that is not this task's own ([SourceFever]), and it has not finished. */
    val sourceFever: Set<String> = emptySet(),
    /** Something of its request was left out or cut because it did not fit; ranked offers do not count ([RANKED_OFFERS]). */
    val overfed: Set<String> = emptySet(),
    /** A spend cap has stopped the run. */
    val spendStopped: Boolean = false,
)

/** One reviewer for about every four producers is the balance the ecology asks for, so four unreviewed producers are too many. */
internal const val OVERDRIVEN_PRODUCERS = 4

/** The queen warns when a role has spent 80 percent of its budget; the world shows the same moment. */
internal const val LOW_BUDGET_PERCENT = 20

/** What a provider in trouble does: it takes far longer than it usually does, or it fails task after task. */
internal enum class SourceFever { Slow, Failing }

/** One long request can be a large task; two in a row, whatever their tasks, are the provider. */
internal const val FEVER_REQUESTS = 2

/** Requests of one provider differ in length by a factor of two in ordinary work, so only past three times the usual is it the provider. */
internal const val FEVER_SLOWNESS = 3

/** The middle of fewer than five earlier requests is moved by a single odd one, so with fewer there is no usual and no fever. */
internal const val FEVER_MIN_RECORDS = 5

/** One task's failure can be its own doing; a second task's is not. */
internal const val FEVER_FAILED_TASKS = 2

/**
 * What search and recall offer by rank: they always find more than there is room for, so the rest being left out says nothing of a request.
 * It is recorded and shown on the card, and is no life event.
 */
private val RANKED_OFFERS = setOf(LeftOutKind.Memory, LeftOutKind.Passages)

private val ENDED = setOf(TaskRunStatus.Completed, TaskRunStatus.Failed, TaskRunStatus.Cancelled)

/** What fills one of the places a hive's `ConcurrencyPolicy` allows, as the engine counts it. */
private val IN_A_PLACE = setOf(TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying)

/** The time one report gives for real work: a replayed habit asked no provider anything. */
private fun ProviderUsageRecorded.workMillis(): Long? = latencyMillis?.takeIf { it > 0L && tokensAvoided == 0L }

/** What each provider's requests usually take, the median over [earlier] reports; a provider with fewer than [FEVER_MIN_RECORDS] has no usual. */
internal fun usualPace(earlier: List<ProviderUsageRecorded>, values: EcologyValues = EcologyValues()): Map<AgentProviderId, Long> =
    earlier.groupBy({ it.providerId }, { it.workMillis() }).mapValues { (_, times) -> times.filterNotNull().sorted() }
        .filterValues { it.size >= values.feverMinRecords }.mapValues { (_, times) -> times[times.size / 2] }

/**
 * The unfinished tasks of [run] whose provider is in trouble, by task id: its last [FEVER_REQUESTS] requests here each took
 * [FEVER_SLOWNESS] times its [usual] or more, or [FEVER_FAILED_TASKS] tasks have had to leave it.
 */
internal fun readSourceFever(run: WorkflowRun, reports: List<ProviderUsageRecorded>, usual: Map<AgentProviderId, Long>): Map<String, SourceFever> {
    val times = reports.filter { it.workflowRunId == run.id }.groupBy({ it.providerId }, { it.workMillis() }).mapValues { (_, all) -> all.filterNotNull() }
    val left = run.taskRuns.values.flatMap { it.failedProviders.distinct() }.groupingBy { it }.eachCount()
    val values = EcologyValueBook.at(run.createdAtEpochMillis)
    return run.taskRuns.values.mapNotNull { taskRun ->
        val provider = taskRun.assignedProviderId?.takeIf { taskRun.status !in ENDED } ?: return@mapNotNull null
        val lately = times[provider].orEmpty().takeLast(values.feverRequests)
        val usually = usual[provider]
        val fever = when {
            (left[provider] ?: 0) >= values.feverFailedTasks -> SourceFever.Failing
            usually != null && lately.size == values.feverRequests && lately.all { it >= usually * values.feverSlowness } -> SourceFever.Slow
            else -> return@mapNotNull null
        }
        taskRun.taskDefinitionId.value to fever
    }.toMap()
}

/** What was left out of each task's present request to fit, by task id, as its session reported it. A task absent here is unreported, not whole. */
internal fun reportedLeftOut(run: WorkflowRun, reports: List<ProviderUsageRecorded>): Map<String, Map<LeftOutKind, Int>> =
    reports.filter { event ->
        val taskRun = run.taskRuns[event.taskDefinitionId]
        event.workflowRunId == run.id && taskRun != null && event.leftOut.isNotEmpty() &&
            event.providerId == taskRun.assignedProviderId && event.providerRunId == taskRun.providerRunId
    }.groupBy { it.taskDefinitionId.value }.mapValues { (_, events) ->
        events.fold(emptyMap<LeftOutKind, Int>()) { all, event -> all.plusLeftOut(event.leftOut) }
    }

/**
 * Reads [TissueLife] from [run]; [budgetLeft] is each task's percentage of its role's token budget left, where it has one, [reports] the
 * run's usage reports and [usualPace] what each provider's requests usually take.
 */
internal fun projectLife(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
    budgetLeft: Map<String, Int>,
    reports: List<ProviderUsageRecorded> = emptyList(),
    usualPace: Map<AgentProviderId, Long> = emptyMap(),
): TissueLife {
    val tasks = definition.tasks.mapNotNull { task -> run.taskRuns[task.id]?.let { task to it } }
    val byId = tasks.associate { (task, taskRun) -> task.id to (task to taskRun) }
    val rolesById = roles.associateBy { it.id }
    val failures = tasks.map { it.first.id }.zip(failedAttempts(tasks.map { it.second })).toMap()
    fun ids(which: (TaskDefinition, TaskRun) -> Boolean): Set<String> =
        tasks.filter { (task, taskRun) -> which(task, taskRun) }.mapTo(mutableSetOf()) { (task, _) -> task.id.value }

    val values = EcologyValueBook.at(run.createdAtEpochMillis)
    val placesTaken = run.taskRuns.values.count { it.status in IN_A_PLACE }
    val noPlace = run.status == WorkflowRunStatus.Running && run.keeperPause == null && run.globalPause == null && run.spendPause == null &&
        placesTaken >= definition.concurrencyPolicy.maxConcurrentTasks
    return TissueLife(
        cutOff = ids { _, taskRun ->
            taskRun.status !in ENDED &&
                (taskRun.failedProviders.isNotEmpty() || (taskRun.status == TaskRunStatus.Retrying && taskRun.retryNotBefore != null))
        },
        refiring = ids { task, taskRun -> taskRun.status !in ENDED && (failures[task.id] ?: 0) >= 2 },
        overdriven = ids { task, _ ->
            val producers = task.dependsOn.mapNotNull(byId::get).filter { (source, sourceRun) ->
                (sourceRun.executor ?: source.effectiveExecutor()).isAgent && sourceRun.status == TaskRunStatus.Completed && sourceRun.artifacts.isNotEmpty()
            }
            producers.size >= values.overdrivenProducers && producers.none { (source, sourceRun) ->
                (sourceRun.assignedRoleId ?: source.roleId)?.let(rolesById::get)?.let { isReviewerRoleName(it.name) } == true
            }
        },
        crowded = if (!noPlace) emptySet() else ids { _, taskRun -> taskRun.status == TaskRunStatus.Ready },
        cleared = tasks.mapNotNullTo(mutableSetOf<String>()) { (task, taskRun) ->
            val failed = (task.condition as? TaskCondition.OnFailure)?.ofTask ?: return@mapNotNullTo null
            failed.value.takeIf { taskRun.status == TaskRunStatus.Completed && run.taskRuns[failed]?.status == TaskRunStatus.Failed }
        },
        lowBudget = ids { task, taskRun -> taskRun.status !in ENDED && (budgetLeft[task.id.value] ?: 100) <= values.lowBudgetPercent },
        sourceFever = readSourceFever(run, reports, usualPace).keys,
        overfed = reportedLeftOut(run, reports).filterValues { left -> left.keys.any { it !in RANKED_OFFERS } }.keys,
        spendStopped = run.spendPause != null,
    )
}

/**
 * Who consulted whom in [run], as (asker, asked) task ids, from the notes the mailbox recorded as sent or acknowledged. Both ends are
 * recorded by task run; a note answered by a dormant specialist has no body to be drawn at and is left out.
 */
internal fun projectConsultations(run: WorkflowRun, events: List<CognitiveEvent>): Set<Pair<String, String>> {
    val taskOfRun = run.taskRuns.values.associate { it.id.value to it.taskDefinitionId.value }
    return events.mapNotNullTo(linkedSetOf<Pair<String, String>>()) { event ->
        if (event.run != run.id.value || (event.kind != CognitiveEventKind.NoteSent && event.kind != CognitiveEventKind.NoteAcknowledged)) return@mapNotNullTo null
        val asker = event.fromTask?.let(taskOfRun::get) ?: return@mapNotNullTo null
        val asked = event.toTask?.let(taskOfRun::get) ?: return@mapNotNullTo null
        (asker to asked).takeIf { asker != asked }
    }
}

/** What crossed one dependency of a hive over its settled runs: runs in which the output was handed on, and runs in which it was passed over. */
internal data class SynapseUse(val crossed: Int = 0, val passedOver: Int = 0)

/** Adds one settled run to [use], by (producer, consumer) task ids. A path with no delivery report adds nothing: unknown is not unused. */
internal fun advanceSynapseUse(
    use: Map<Pair<String, String>, SynapseUse>, run: WorkflowRun, reports: List<ProviderUsageRecorded>,
): Map<Pair<String, String>, SynapseUse> {
    val definition = run.definitionSnapshot ?: return use
    val deliveries = reportedArtifactDeliveries(run, reports)
    val next = use.toMutableMap()
    for (consumer in definition.tasks) for (producer in consumer.dependsOn) {
        val delivered = artifactDelivered(run, producer, consumer.id, deliveries) ?: continue
        if (!delivered && run.taskRuns[consumer.id]?.status !in ENDED) continue
        val key = producer.value to consumer.id.value
        val before = next[key] ?: SynapseUse()
        next[key] = if (delivered) before.copy(crossed = before.crossed + 1) else before.copy(passedOver = before.passedOver + 1)
    }
    return next
}

/** How thick a strand is drawn for its [use]: more with each run that crossed it, up to twice; half when three or more runs all passed it over. */
internal fun synapseStrength(use: SynapseUse?): Float = when {
    use == null -> 1f
    use.crossed > 0 -> 1f + minOf(use.crossed, 8) / 8f
    use.passedOver >= 3 -> .5f
    else -> 1f
}

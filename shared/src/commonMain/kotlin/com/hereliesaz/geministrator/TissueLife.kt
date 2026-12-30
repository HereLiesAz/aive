package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveExecutor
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
    /** Its role has [LOW_BUDGET_PERCENT] or less of its token budget left, and it has not finished. */
    val lowBudget: Set<String> = emptySet(),
    /** A spend cap has stopped the run. */
    val spendStopped: Boolean = false,
)

/** One reviewer for about every four producers is the balance the ecology asks for, so four unreviewed producers are too many. */
internal const val OVERDRIVEN_PRODUCERS = 4

/** The queen warns when a role has spent 80 percent of its budget; the world shows the same moment. */
internal const val LOW_BUDGET_PERCENT = 20

private val ENDED = setOf(TaskRunStatus.Completed, TaskRunStatus.Failed, TaskRunStatus.Cancelled)

/** What fills one of the places a hive's `ConcurrencyPolicy` allows, as the engine counts it. */
private val IN_A_PLACE = setOf(TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying)

/** Reads [TissueLife] from [run]; [budgetLeft] is each task's percentage of its role's token budget left, where it has one. */
internal fun projectLife(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
    budgetLeft: Map<String, Int>,
): TissueLife {
    val tasks = definition.tasks.mapNotNull { task -> run.taskRuns[task.id]?.let { task to it } }
    val byId = tasks.associate { (task, taskRun) -> task.id to (task to taskRun) }
    val rolesById = roles.associateBy { it.id }
    fun ids(which: (TaskDefinition, TaskRun) -> Boolean): Set<String> =
        tasks.filter { (task, taskRun) -> which(task, taskRun) }.mapTo(mutableSetOf()) { (task, _) -> task.id.value }

    val placesTaken = run.taskRuns.values.count { it.status in IN_A_PLACE }
    val noPlace = run.status == WorkflowRunStatus.Running && run.keeperPause == null && run.globalPause == null && run.spendPause == null &&
        placesTaken >= definition.concurrencyPolicy.maxConcurrentTasks
    return TissueLife(
        cutOff = ids { _, taskRun ->
            taskRun.status !in ENDED &&
                (taskRun.failedProviders.isNotEmpty() || (taskRun.status == TaskRunStatus.Retrying && taskRun.retryNotBefore != null))
        },
        refiring = ids { _, taskRun -> taskRun.status !in ENDED && failedAttempts(taskRun) >= 2 },
        overdriven = ids { task, _ ->
            val producers = task.dependsOn.mapNotNull(byId::get).filter { (source, sourceRun) ->
                (sourceRun.executor ?: source.effectiveExecutor()).isAgent && sourceRun.status == TaskRunStatus.Completed && sourceRun.artifacts.isNotEmpty()
            }
            producers.size >= OVERDRIVEN_PRODUCERS && producers.none { (source, sourceRun) ->
                (sourceRun.assignedRoleId ?: source.roleId)?.let(rolesById::get)?.let { isReviewerRoleName(it.name) } == true
            }
        },
        crowded = if (!noPlace) emptySet() else ids { _, taskRun -> taskRun.status == TaskRunStatus.Ready },
        cleared = tasks.mapNotNullTo(mutableSetOf<String>()) { (task, taskRun) ->
            val failed = (task.condition as? TaskCondition.OnFailure)?.ofTask ?: return@mapNotNullTo null
            failed.value.takeIf { taskRun.status == TaskRunStatus.Completed && run.taskRuns[failed]?.status == TaskRunStatus.Failed }
        },
        lowBudget = ids { task, taskRun -> taskRun.status !in ENDED && (budgetLeft[task.id.value] ?: 100) <= LOW_BUDGET_PERCENT },
        spendStopped = run.spendPause != null,
    )
}

/**
 * Who consulted whom in [run], as (asker, asked) task ids, from the notes the mailbox recorded as sent or acknowledged. The asker is
 * recorded exactly. The asked is known by its role, so a note to a role that more than one task here shares is left out: which of
 * them heard it is not recorded.
 */
internal fun projectConsultations(run: WorkflowRun, events: List<CognitiveEvent>): Set<Pair<String, String>> {
    val taskOfRun = run.taskRuns.values.associate { it.id.value to it.taskDefinitionId.value }
    return events.mapNotNullTo(linkedSetOf<Pair<String, String>>()) { event ->
        if (event.run != run.id.value || (event.kind != CognitiveEventKind.NoteSent && event.kind != CognitiveEventKind.NoteAcknowledged)) return@mapNotNullTo null
        val asker = event.fromTaskRun?.let(taskOfRun::get) ?: return@mapNotNullTo null
        val asked = run.taskRuns.values.filter { it.assignedRoleId?.value == event.toRole }.map { it.taskDefinitionId.value }
            .singleOrNull() ?: return@mapNotNullTo null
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

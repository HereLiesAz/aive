package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2TerrariumPosition
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.isTerminal
import com.hereliesaz.geministrator.events.ProviderUsageRecorded

/**
 * The swarm as an ecology (docs/Ecology-and-the-Swarm.md): the workflow field drawn as neural tissue.
 *
 * Everything here is read from the run, never invented (docs/Ecology-and-the-Swarm.md, the binding
 * rule): each provider a task was assigned to is a capillary (a vein), the run itself is an egg that grows as
 * tasks complete, and the tails feeding it come from the tasks being worked on right now.
 */
internal data class TissueScene(
    val capillaries: List<TissueCapillary>,
    /** Task id → the provider id it was assigned to; tasks never assigned have no entry. */
    val providerOf: Map<String, String>,
    /** Null when nothing has run yet (a resting or build-mode workflow has no egg). */
    val egg: TissueEgg?,
    /** Tethers (from, to) carrying a knot other than on-success; drawn dashed. */
    val conditional: Set<Pair<String, String>> = emptySet(),
    /** Upstream to downstream: what that tether waits for. Absent means on success. */
    val knots: Map<Pair<String, String>, TerrariumKnot> = emptyMap(),
    /** Creatures waiting on a person (approval or escalation): they rise to the surface. */
    val atSurface: Set<String> = emptySet(),
    /** Each creature's Echo state, from the needs (docs/Ecology-and-the-Swarm.md); grounded creatures are left out. */
    val echo: Map<String, EchoState> = emptyMap(),
    /** Creatures whose output is held from consumers, ringed in white. */
    val held: Set<String> = emptySet(),
    /** Creatures whose work failed. One that was cancelled did not fail. */
    val failed: Set<String> = emptySet(),
    /** Creatures gathered for a circuit while grouping in Build. */
    val gathered: Set<String> = emptySet(),
    /** Creatures not simply born (CreatureBirth.kt): eggs, withered eggs, hidden. Absent means born; empty shows all. */
    val births: Map<String, CreatureBirth> = emptyMap(),
    /** Who shares a creature (CreatureRoam.kt): a rider is drawn walking between its tasks' sites. Empty shows one creature per task. */
    val roaming: RoamPlan = RoamPlan(),
    /** What else the run records of its creatures' lives (TissueLife.kt). */
    val life: TissueLife = TissueLife(),
    /** Who consulted whom, as (asker, asked) task ids. */
    val consultations: Set<Pair<String, String>> = emptySet(),
    /** What crossed each dependency over the hive's settled runs, by (upstream, downstream). */
    val synapses: Map<Pair<String, String>, SynapseUse> = emptyMap(),
    /** The memory layer is not awake: no swarm is working, so it catches up or rests. */
    val asleep: Boolean = false,
)

/** Whether a Source's vein carries anything now. */
internal enum class VeinFlow {
    /** It feeds work that is running: pulses travel it. */
    Feeding,
    /** It has work still to do, but none running: the vein is still. */
    Waiting,
    /** It has nothing more to do in this run: the vein stays, dim and still. */
    Finished,
}

/** A Source's capillary: its vein in the world (SpatialVeins.kt) and the tasks it feeds. */
internal data class TissueCapillary(
    val providerId: String,
    /** The tasks assigned to it, in id order. */
    val fed: List<String>,
    val flow: VeinFlow,
    /** Those of [fed] being worked on now. */
    val working: List<String> = emptyList(),
)

/** The capillary of [providerId] from where its tasks stand. A finished run feeds nothing. */
internal fun capillaryOf(providerId: String, run: WorkflowRunStatus, fed: Map<String, TaskRunStatus>): TissueCapillary {
    val working = if (run.isFinished()) emptyList() else fed.filterValues { it in FEEDING }.keys.sorted()
    val flow = when {
        working.isNotEmpty() -> VeinFlow.Feeding
        run.isFinished() || fed.values.all { it.isTerminal() } -> VeinFlow.Finished
        else -> VeinFlow.Waiting
    }
    return TissueCapillary(providerId, fed.keys.sorted(), flow, working)
}

/** The name a capillary carries on the field: the provider's catalog name, else its id. */
internal fun capillaryName(providerId: String): String =
    ProviderCatalog.entry(providerId)?.displayName ?: providerId

/** The creatures a capillary feeds, as said aloud: their names once each, in order ("Architect, Engineer"). */
internal fun capillaryFeeds(creatureNames: List<String>): String =
    creatureNames.map(String::trim).filter(String::isNotEmpty).distinct().joinToString(", ")

/**
 * A capillary's name is written along its course, but never upside down: [degrees] (the course's
 * angle, screen y down) turned by a half turn when needed, so the result lies in (-90, 90].
 */
internal fun capillaryLabelAngle(degrees: Float): Float {
    var a = degrees % 360f
    if (a > 180f) a -= 360f
    if (a <= -180f) a += 360f
    return when {
        a > 90f -> a - 180f
        a <= -90f -> a + 180f
        else -> a
    }
}

internal data class TissueEgg(
    val position: H2g2TerrariumPosition,
    /** Completed tasks over all tasks, 0..1. */
    val growth: Float,
    /** Tasks being worked on now, each feeding the egg with its tail; between tasks, the last one that did. */
    val feederIds: List<String>,
    val outcome: TissueEggOutcome,
)

internal enum class TissueEggOutcome { Gestating, Hatched }

private val FEEDING = setOf(
    TaskRunStatus.Planning,
    TaskRunStatus.Running,
    TaskRunStatus.Verifying,
    TaskRunStatus.Retrying,
)

internal fun projectTissue(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    positions: Map<String, H2g2TerrariumPosition>,
    roles: Collection<com.hereliesaz.geministrator.domain.RoleDefinition> = emptyList(),
    modelReports: List<ProviderUsageRecorded> = emptyList(),
    cumulativeEcho: Map<RoleDefinitionId, Int> = emptyMap(),
    usualPace: Map<com.hereliesaz.geministrator.domain.AgentProviderId, Long> = emptyMap(),
): TissueScene {
    val taskIds = definition.tasks.map { it.id.value }
    val providerOf = run.taskRuns.entries
        .mapNotNull { (id, taskRun) -> taskRun.assignedProviderId?.let { id.value to it.value } }
        .toMap()
    val statusById = run.taskRuns.entries.associate { (id, taskRun) -> id.value to taskRun.status }
    val capillaries = providerOf.entries.groupBy({ it.value }, { it.key }).entries.sortedBy { it.key }
        .map { (providerId, fed) -> capillaryOf(providerId, run.status, fed.associateWith { statusById.getValue(it) }) }

    val started = run.status != WorkflowRunStatus.Created ||
        run.taskRuns.values.any { it.status != TaskRunStatus.Created }
    // A failed or cancelled run has no egg: it had one until it failed.
    val ended = run.status == WorkflowRunStatus.Failed || run.status == WorkflowRunStatus.Cancelled
    val egg = if (!started || ended || taskIds.isEmpty()) {
        null
    } else {
        val statusOf = definition.tasks.associate { it.id.value to run.taskRuns[it.id]?.status }
        val completed = taskIds.count { statusOf[it] == TaskRunStatus.Completed }
        // Between tasks nobody is feeding it, so it stays on the tail of the last one that did.
        val feeders = taskIds.filter { statusOf[it] in FEEDING }
            .ifEmpty { listOf(taskIds.lastOrNull { statusOf[it] == TaskRunStatus.Completed } ?: taskIds.first()) }
        val anchors = (feeders.ifEmpty { taskIds }).mapNotNull(positions::get)
        val centre = if (anchors.isEmpty()) {
            H2g2TerrariumPosition(0.5f, 0.5f)
        } else {
            H2g2TerrariumPosition(
                x = anchors.map { it.x }.average().toFloat(),
                y = (anchors.map { it.y }.average().toFloat() + 0.08f).coerceAtMost(0.95f),
            )
        }
        TissueEgg(
            position = centre,
            growth = completed.toFloat() / taskIds.size,
            feederIds = feeders,
            outcome = when (run.status) {
                WorkflowRunStatus.Completed -> TissueEggOutcome.Hatched
                else -> TissueEggOutcome.Gestating
            },
        )
    }
    val conditional = definition.tasks.mapNotNullTo(mutableSetOf()) { task ->
        when (val condition = task.condition) {
            is TaskCondition.OnAnyOutcome -> condition.ofTask.value to task.id.value
            is TaskCondition.OnFailure -> condition.ofTask.value to task.id.value
            TaskCondition.Always -> null
        }
    }
    // What each knotted tether waits for; a tether not listed waits for success.
    val knots = definition.tasks.mapNotNull { task ->
        when (val condition = task.condition) {
            is TaskCondition.OnAnyOutcome -> (condition.ofTask.value to task.id.value) to TerrariumKnot.OnAnyOutcome
            is TaskCondition.OnFailure -> (condition.ofTask.value to task.id.value) to TerrariumKnot.OnFailure
            TaskCondition.Always -> null
        }
    }.toMap()
    val atSurface = run.taskRuns.entries
        .filter { (_, taskRun) -> taskRun.status == TaskRunStatus.AwaitingApproval || taskRun.status == TaskRunStatus.Escalated }
        .mapTo(mutableSetOf()) { (id, _) -> id.value }
    val needs = definition.tasks.mapNotNull { task ->
        creatureNeeds(task.id, definition, run, roles, modelReports, cumulativeEcho)?.let { task.id.value to it }
    }.toMap()
    return TissueScene(
        capillaries = capillaries,
        providerOf = providerOf,
        egg = egg,
        knots = knots,
        conditional = conditional,
        atSurface = atSurface,
        held = definition.tasks.filter { it.holdOutput }.mapTo(mutableSetOf()) { it.id.value },
        failed = run.taskRuns.filterValues { it.status == TaskRunStatus.Failed }.keys.mapTo(mutableSetOf()) { it.value },
        echo = needs.mapValues { (_, need) -> need.echoState }.filterValues { it != EchoState.Grounded },
        life = projectLife(definition, run, roles, needs.mapNotNull { (id, need) -> need.budget?.let { id to it } }.toMap(), modelReports, usualPace),
    )
}

package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.orchestration.OrchestrationPlan
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A sign that the hive is reached: closed, typed and observable in the run, never a model's opinion. The planner nominates
 * the signs it expects ([OrchestrationPlan.hiveSigns], as `done:step`, `artifact:step` or `nothing-failed`); the queen checks
 * them against what the run holds. With none nominated, the signs are that every step nothing depends on is done and nothing failed.
 * The rules are in Rust (`lifecycle/guidance.rs`).
 */
@Serializable
sealed interface HiveSign {
    /** The step finished. */
    @Serializable
    @SerialName("StepDone")
    data class StepDone(val taskId: String) : HiveSign

    /** The step finished and left at least one artifact. */
    @Serializable
    @SerialName("StepLeftArtifact")
    data class StepLeftArtifact(val taskId: String) : HiveSign

    /** No step failed, was escalated or was cancelled. */
    @Serializable
    @SerialName("NothingFailed")
    data object NothingFailed : HiveSign
}

/** One sign and whether the run shows it. */
@Serializable
data class HiveCheck(val sign: HiveSign, val met: Boolean)

@Serializable
private data class HiveWordsAsk(val raw: List<String>, val stepIds: Set<String>)

@Serializable
private data class HiveLookAsk(val swarm: LifecycleSwarm, val signs: List<HiveSign>)

@Serializable
private data class HiveReachAsk(val swarm: LifecycleSwarm, val signs: List<HiveSign>, val blockers: List<Blocker>)

@Serializable
private data class HiveUnmetAsk(val swarm: LifecycleSwarm, val checks: List<HiveCheck>)

object HiveSigns {
    const val MAX = 6

    /** Reads the planner's nominated signs: unknown words and steps that are not in [stepIds] are dropped, none repeated, at most [MAX]. */
    fun parse(raw: List<String>, stepIds: Set<String>): List<HiveSign> = askQueenRules("lifecycle.hiveSigns", HiveWordsAsk(raw, stepIds))

    /** The signs the planner nominated for [plan]; empty when it named none. */
    fun nominated(plan: OrchestrationPlan): List<HiveSign> = parse(plan.hiveSigns, plan.steps.map { it.id }.toSet())

    /** What counts when the planner named nothing: every step nothing depends on is done, and nothing failed. */
    fun defaultFor(definition: WorkflowDefinition): List<HiveSign> = askQueenRules("lifecycle.defaultSigns", lifecycleTasks(definition))
}

/**
 * Whether [run] shows each sign (pure). A sign that names a step the swarm no longer has, or one the run holds no state for,
 * cannot be seen, so it is left out (a repair may have replaced it); with none left, the default signs are checked the same way.
 */
fun checkHive(definition: WorkflowDefinition, run: WorkflowRun, signs: List<HiveSign> = emptyList()): List<HiveCheck> =
    askQueenRules("lifecycle.checkHive", HiveLookAsk(lifecycleSwarm(definition, run), signs))

/**
 * The hive is reached (pure, observable): the run completed, every sign shows and no blocker is open. A run that finishes with a sign unmet is
 * finished but not reached, and she says so (see [queenUpdate]).
 */
fun hiveReached(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    signs: List<HiveSign> = emptyList(),
    /** What the hive still needs created or obtained: while any is open or in progress, the hive is not reached (see [Blockers]). */
    blockers: List<Blocker> = emptyList(),
): Boolean = askQueenRules("lifecycle.hiveReached", HiveReachAsk(lifecycleSwarm(definition, run), signs, blockers))

/** The step to look at first when a sign is unmet: the sign's own step, or for nothing-failed the first step that failed. */
internal fun firstUnmetStep(definition: WorkflowDefinition, run: WorkflowRun, checks: List<HiveCheck>): TaskDefinition? =
    askQueenRules<HiveUnmetAsk, Int?>("lifecycle.firstUnmetStep", HiveUnmetAsk(lifecycleSwarm(definition, run), checks))
        ?.let { definition.tasks[it] }

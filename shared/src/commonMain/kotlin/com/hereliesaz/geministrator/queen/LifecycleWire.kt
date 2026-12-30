package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.CreatureTab
import com.hereliesaz.geministrator.creatureNeedsYou
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import kotlinx.serialization.Serializable

/* What the queen's rules about a hive's life are told of a swarm and a run, and how a note of hers comes back. */

@Serializable
internal data class LifecycleTask(
    val id: String,
    val name: String,
    val dependsOn: List<String>,
    val optional: Boolean,
    val templateId: String?,
    /** The sentence for what this step is held for, when it has a required input with no value. */
    val heldSentence: String?,
)

@Serializable
internal data class LifecycleTaskRun(
    val key: String,
    val taskDefinitionId: String,
    val status: String,
    val blockingCode: String?,
    val blockingMessage: String?,
    val hasArtifacts: Boolean,
    val attempt: Int,
    /** A blocked step that is waiting on the keeper. */
    val needsKeeper: Boolean,
)

@Serializable
internal data class LifecycleSwarm(
    val definitionId: String,
    val tasks: List<LifecycleTask>,
    val runId: String,
    val status: String,
    val taskRuns: List<LifecycleTaskRun>,
    val keeperPausedAt: Long?,
    /** Stopped by a global pause or a spend cap. */
    val otherPause: Boolean,
)

internal fun lifecycleTasks(definition: WorkflowDefinition, heldSentence: (TaskDefinition) -> String? = { null }): List<LifecycleTask> =
    definition.tasks.map { task ->
        LifecycleTask(
            id = task.id.value,
            name = task.name,
            dependsOn = task.dependsOn.map { it.value },
            optional = task.optional,
            templateId = task.contract?.template?.id,
            heldSentence = heldSentence(task),
        )
    }

internal fun lifecycleSwarm(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    heldSentence: (TaskDefinition) -> String? = { null },
): LifecycleSwarm = LifecycleSwarm(
    definitionId = definition.id.value,
    tasks = lifecycleTasks(definition, heldSentence),
    runId = run.id.value,
    status = run.status.name,
    taskRuns = run.taskRuns.map { (key, taskRun) ->
        LifecycleTaskRun(
            key = key.value,
            taskDefinitionId = taskRun.taskDefinitionId.value,
            status = taskRun.status.name,
            blockingCode = taskRun.blockingReason?.code,
            blockingMessage = taskRun.blockingReason?.message,
            hasArtifacts = taskRun.artifacts.isNotEmpty(),
            attempt = taskRun.attempt,
            needsKeeper = taskRun.status == TaskRunStatus.Blocked && creatureNeedsYou(taskRun),
        )
    },
    keeperPausedAt = run.keeperPause?.pausedAtEpochMillis,
    otherPause = run.globalPause != null || run.spendPause != null,
)

/** A creature's tab, or with no step, the Story. */
@Serializable
internal data class LifecycleLink(val taskId: String?, val tab: String?) {
    fun link(): QueenLink = if (taskId == null || tab == null) QueenLink.Story else QueenLink.Creature(taskId, CreatureTab.valueOf(tab))
}

@Serializable
internal data class LifecycleQuote(val label: String, val text: String)

@Serializable
internal data class LifecycleNote(
    val id: String,
    val voice: String,
    val args: List<String>,
    val link: LifecycleLink?,
    val quotes: List<LifecycleQuote>,
) {
    fun note(): QueenNote = QueenNote(
        id = id,
        voice = QueenVoice.valueOf(voice),
        args = args,
        link = link?.link(),
        quotes = quotes.map { QueenQuote(QueenQuoteLabel.valueOf(it.label), it.text) },
    )
}

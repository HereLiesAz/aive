package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.AgentAssigned
import com.hereliesaz.geministrator.events.ArtifactCreated
import com.hereliesaz.geministrator.events.ExecutorAssigned
import com.hereliesaz.geministrator.events.ExternalRunCancelFailed
import com.hereliesaz.geministrator.events.HumanDecisionRequired
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.TaskCancelled
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.events.VerificationFailed
import com.hereliesaz.geministrator.events.WorkflowCancelled
import com.hereliesaz.geministrator.events.WorkflowCompleted
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowFailed

/*
 * Writes the run machine's journal entries as `WorkflowEvent`s, exactly as the Kotlin loop's own `eventSink.append` calls
 * build them (docs/RUST-ENGINE-RUNLOOP.md, default 43). The machine says which event and why (`RunJournalEntry`); what Kotlin
 * holds by task (the definition's executor and role, the session handle, the usage the session reported, the artifacts it
 * handed back) comes from [RunJournalSource]; every wording stays here.
 */

/** What Kotlin holds that the machine's entries do not repeat. */
internal interface RunJournalSource {
    /** The executor `AgentAssigned`/`ExecutorAssigned` name: the task run's own, else the definition's. */
    fun executorOf(taskId: TaskDefinitionId): TaskExecutor

    /** `TaskDefinition.roleId`, the role the step is the responsibility of (`ExecutorAssigned.responsibilityRoleId`). */
    fun responsibilityRoleOf(taskId: TaskDefinitionId): RoleDefinitionId?

    /** The session of the task this cycle: its provider and run id (`ProviderUsageRecorded`). */
    fun handleOf(taskId: TaskDefinitionId): ManagedSessionHandle?

    /** The usage the session reported this cycle (`observed`) or after the stop the machine asked for (`stopped`). */
    fun usageOf(taskId: TaskDefinitionId, cause: String): ManagedSessionUsage?

    /** The artifact the session handed back with this id. */
    fun artifactOf(taskId: TaskDefinitionId, artifactId: String): ArtifactRef?

    /** The wording of the escalation the machine made for an effect whose outcome is unknown (`outcome_uncertain`). */
    fun outcomeUncertainReason(taskId: TaskDefinitionId): String
}

/**
 * The event [entry] stands for, or null when Kotlin holds nothing to write it from (a usage report that is gone, an artifact
 * the session no longer hands back): the loop writes no event then either.
 */
internal fun journalEvent(
    entry: RunJournalEntry,
    runId: WorkflowRunId,
    source: RunJournalSource,
    nowEpochMillis: Long,
): WorkflowEvent? {
    val task = TaskDefinitionId(entry.taskId)
    return when (entry.kind) {
        "WorkflowCompleted" -> WorkflowCompleted(runId, nowEpochMillis)
        "WorkflowCancelled" -> WorkflowCancelled(runId, nowEpochMillis)
        "TaskCompleted" -> TaskCompleted(runId, task, nowEpochMillis)
        "TaskCancelled" -> TaskCancelled(runId, task, nowEpochMillis)
        "TaskStarted" -> TaskStarted(runId, task, entry.attempt, nowEpochMillis)
        "AgentAssigned" -> AgentAssigned(runId, task, RoleDefinitionId(entry.roleId), nowEpochMillis)
        "ExecutorAssigned" ->
            ExecutorAssigned(runId, task, source.executorOf(task), source.responsibilityRoleOf(task), nowEpochMillis)
        "VerificationFailed" -> VerificationFailed(runId, task, entry.reason, nowEpochMillis)
        "ArtifactCreated" -> source.artifactOf(task, entry.artifactId)?.let { ArtifactCreated(runId, task, it, nowEpochMillis) }
        "ExternalRunCancelFailed" ->
            ExternalRunCancelFailed(runId, task, externalRunId = entry.runId, reason = entry.reason, occurredAtEpochMillis = nowEpochMillis)
        "HumanDecisionRequired" ->
            HumanDecisionRequired(runId, task, reasonOf(entry, task, source), nowEpochMillis)
        "TaskEscalated" -> TaskEscalated(runId, task, reasonOf(entry, task, source), occurredAtEpochMillis = nowEpochMillis)
        "TaskFailed" -> TaskFailed(runId, task, reasonOf(entry, task, source), nowEpochMillis)
        "WorkflowFailed" -> WorkflowFailed(runId, reasonOf(entry, task, source), nowEpochMillis)
        "ProviderUsageRecorded" -> usageEvent(entry, runId, task, source, nowEpochMillis)
        else -> error("The run machine journalled an event Kotlin does not know: ${entry.kind}")
    }
}

/** Kotlin's wording of a reason the machine did not carry: the keeper's reason, else what the cause stands for. */
private fun reasonOf(entry: RunJournalEntry, task: TaskDefinitionId, source: RunJournalSource): String = when {
    entry.reason.isNotEmpty() -> entry.reason
    entry.cause == "human_approval" -> (source.executorOf(task) as? TaskExecutor.HumanApproval)?.label.orEmpty()
    entry.cause == "plan_gate" -> "Plan approval"
    entry.cause == "outcome_uncertain" -> source.outcomeUncertainReason(task)
    entry.cause == "escalation_rejected" -> "Escalation rejected"
    else -> ""
}

/**
 * `reconcile` writes every field the report has; the stop `stopSession` makes writes the same without `tokensAvoided`
 * (a stopped session saved nothing).
 */
private fun usageEvent(
    entry: RunJournalEntry,
    runId: WorkflowRunId,
    task: TaskDefinitionId,
    source: RunJournalSource,
    nowEpochMillis: Long,
): WorkflowEvent? {
    val handle = source.handleOf(task) ?: return null
    val usage = source.usageOf(task, entry.cause) ?: return null
    return ProviderUsageRecorded(
        workflowRunId = runId,
        taskDefinitionId = task,
        providerId = handle.providerId,
        providerRunId = handle.providerRunId,
        inputTokens = usage.inputTokens,
        outputTokens = usage.outputTokens,
        costUsd = usage.costUsd,
        cacheHitFraction = usage.cacheHitFraction,
        latencyMillis = usage.latencyMillis,
        costUnknown = usage.costUnknown,
        tokensAvoided = if (entry.cause == "stopped") 0 else usage.tokensAvoided,
        model = usage.model,
        modelConsistent = usage.modelConsistent,
        deliveredArtifactIds = usage.deliveredArtifactIds,
        deliveredMemoryAddresses = usage.deliveredMemoryAddresses,
        requestSha256 = usage.requestSha256,
        requestChars = usage.requestChars,
        occurredAtEpochMillis = nowEpochMillis,
    )
}

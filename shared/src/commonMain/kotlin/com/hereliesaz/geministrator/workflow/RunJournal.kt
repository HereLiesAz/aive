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
 * build them (docs/RUST-ENGINE-RUNLOOP.md, default 43). The machine says which event and why ([RunJournalEntry]); what Kotlin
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

    /** The usage the session reported this cycle, or after the stop the machine asked for. */
    fun usageOf(taskId: TaskDefinitionId, report: RunUsageReport): ManagedSessionUsage?

    /** The artifact the session handed back with this id. */
    fun artifactOf(taskId: TaskDefinitionId, artifactId: String): ArtifactRef?

    /** The wording of the escalation the machine made for an effect whose outcome is unknown. */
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
): WorkflowEvent? = when (entry) {
    RunJournalEntry.WorkflowCompleted -> WorkflowCompleted(runId, nowEpochMillis)
    RunJournalEntry.WorkflowCancelled -> WorkflowCancelled(runId, nowEpochMillis)
    RunJournalEntry.WorkflowFailed -> WorkflowFailed(runId, ESCALATION_REJECTED, nowEpochMillis)
    is RunJournalEntry.TaskCompleted -> TaskCompleted(runId, entry.taskId, nowEpochMillis)
    is RunJournalEntry.TaskCancelled -> TaskCancelled(runId, entry.taskId, nowEpochMillis)
    is RunJournalEntry.TaskFailed -> TaskFailed(runId, entry.taskId, ESCALATION_REJECTED, nowEpochMillis)
    is RunJournalEntry.TaskStarted -> TaskStarted(runId, entry.taskId, entry.attempt, nowEpochMillis)
    is RunJournalEntry.AgentAssigned -> AgentAssigned(runId, entry.taskId, entry.roleId, nowEpochMillis)
    is RunJournalEntry.ExecutorAssigned ->
        ExecutorAssigned(runId, entry.taskId, source.executorOf(entry.taskId), source.responsibilityRoleOf(entry.taskId), nowEpochMillis)
    is RunJournalEntry.VerificationFailed -> VerificationFailed(runId, entry.taskId, entry.reason, nowEpochMillis)
    is RunJournalEntry.ArtifactCreated ->
        source.artifactOf(entry.taskId, entry.artifactId)?.let { ArtifactCreated(runId, entry.taskId, it, nowEpochMillis) }
    is RunJournalEntry.ExternalRunCancelFailed ->
        ExternalRunCancelFailed(runId, entry.taskId, externalRunId = entry.runId, reason = entry.reason, occurredAtEpochMillis = nowEpochMillis)
    is RunJournalEntry.HumanDecisionRequired -> {
        val reason = when (val decision = entry.decision) {
            RunDecision.HumanApproval -> (source.executorOf(entry.taskId) as? TaskExecutor.HumanApproval)?.label.orEmpty()
            RunDecision.PlanGate -> "Plan approval"
            is RunDecision.Escalated -> escalationReason(decision.why, entry.taskId, source)
        }
        HumanDecisionRequired(runId, entry.taskId, reason, nowEpochMillis)
    }
    is RunJournalEntry.TaskEscalated ->
        TaskEscalated(runId, entry.taskId, escalationReason(entry.why, entry.taskId, source), occurredAtEpochMillis = nowEpochMillis)
    is RunJournalEntry.ProviderUsageRecorded -> usageEvent(entry, runId, source, nowEpochMillis)
}

private const val ESCALATION_REJECTED = "Escalation rejected"

private fun escalationReason(why: RunEscalation, task: TaskDefinitionId, source: RunJournalSource): String = when (why) {
    RunEscalation.OutcomeUncertain -> source.outcomeUncertainReason(task)
    is RunEscalation.Given -> why.reason
}

/**
 * `reconcile` writes every field the report has; the stop `stopSession` makes writes the same without `tokensAvoided`
 * (a stopped session saved nothing).
 */
private fun usageEvent(
    entry: RunJournalEntry.ProviderUsageRecorded,
    runId: WorkflowRunId,
    source: RunJournalSource,
    nowEpochMillis: Long,
): WorkflowEvent? {
    val handle = source.handleOf(entry.taskId) ?: return null
    val usage = source.usageOf(entry.taskId, entry.report) ?: return null
    return ProviderUsageRecorded(
        workflowRunId = runId,
        taskDefinitionId = entry.taskId,
        providerId = handle.providerId,
        providerRunId = handle.providerRunId,
        inputTokens = usage.inputTokens,
        outputTokens = usage.outputTokens,
        costUsd = usage.costUsd,
        cacheHitFraction = usage.cacheHitFraction,
        latencyMillis = usage.latencyMillis,
        costUnknown = usage.costUnknown,
        tokensAvoided = when (entry.report) {
            RunUsageReport.Observed -> usage.tokensAvoided
            RunUsageReport.Stopped -> 0
        },
        model = usage.model,
        modelConsistent = usage.modelConsistent,
        deliveredArtifactIds = usage.deliveredArtifactIds,
        deliveredMemoryAddresses = usage.deliveredMemoryAddresses,
        leftOut = usage.leftOut,
        requestSha256 = usage.requestSha256,
        requestChars = usage.requestChars,
        occurredAtEpochMillis = nowEpochMillis,
    )
}

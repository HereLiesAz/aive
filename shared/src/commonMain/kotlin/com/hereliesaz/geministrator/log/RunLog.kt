package com.hereliesaz.geministrator.log

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.events.AgentAssigned
import com.hereliesaz.geministrator.events.ApprovalDecisionReceived
import com.hereliesaz.geministrator.events.ApprovalRequired
import com.hereliesaz.geministrator.events.ArtifactCreated
import com.hereliesaz.geministrator.events.ExecutorAssigned
import com.hereliesaz.geministrator.events.ExternalRunCancelFailed
import com.hereliesaz.geministrator.events.HumanDecisionRequired
import com.hereliesaz.geministrator.events.PolicyDecisionRecorded
import com.hereliesaz.geministrator.events.ProviderResponseRecorded
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.ResponseRecordFault
import com.hereliesaz.geministrator.events.ResponseRecordMismatch
import com.hereliesaz.geministrator.events.RetryScheduled
import com.hereliesaz.geministrator.events.RunForked
import com.hereliesaz.geministrator.events.shortFingerprint
import com.hereliesaz.geministrator.events.TaskBecameReady
import com.hereliesaz.geministrator.events.TaskCancelled
import com.hereliesaz.geministrator.events.MindChanged
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskRerunRequested
import com.hereliesaz.geministrator.events.UiEventRecorded
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.events.VerificationFailed
import com.hereliesaz.geministrator.events.WorkflowCancelled
import com.hereliesaz.geministrator.events.WorkflowCompleted
import com.hereliesaz.geministrator.events.WorkflowCreated
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowFailed
import com.hereliesaz.geministrator.workflow.SessionActivityKey
import com.hereliesaz.geministrator.workflow.SessionActivityKind
import com.hereliesaz.geministrator.workflow.SessionActivityLine

/*
 * The Log tab's four sources as dated lines (docs/Keepers-Room.md). Pure: the screen only lists them.
 * Log text is the record's own words, not translated; each source scrubs keys before it keeps or shows a line.
 */

/**
 * Every event of the run in time order, with the whole of its reason: the Events view cuts
 * reasons to 80 characters, the log does not. Lines are scrubbed of keys on the way out too.
 */
fun runEventLines(
    events: List<WorkflowEvent>,
    taskName: (TaskDefinitionId) -> String,
    scrub: (String) -> String = com.hereliesaz.geministrator.control.ControlRedaction::scrub,
    roleOf: (TaskDefinitionId) -> String? = { null },
): List<LogLine> = events.sortedBy { it.occurredAtEpochMillis }.map { event ->
    val task = event.taskOrNull()
    LogLine(
        atEpochMillis = event.occurredAtEpochMillis,
        scope = task?.let(taskName) ?: "workflow",
        text = scrub(event.logText()),
        role = task?.let(roleOf),
        taskId = task?.value,
    )
}

private fun WorkflowEvent.taskOrNull(): TaskDefinitionId? = when (this) {
    is TaskBecameReady -> taskDefinitionId
    is ExecutorAssigned -> taskDefinitionId
    is AgentAssigned -> taskDefinitionId
    is TaskStarted -> taskDefinitionId
    is ApprovalRequired -> taskDefinitionId
    is ApprovalDecisionReceived -> taskDefinitionId
    is ArtifactCreated -> taskDefinitionId
    is VerificationFailed -> taskDefinitionId
    is RetryScheduled -> taskDefinitionId
    is TaskEscalated -> taskDefinitionId
    is TaskCompleted -> taskDefinitionId
    is MindChanged -> taskDefinitionId
    is TaskFailed -> taskDefinitionId
    is HumanDecisionRequired -> taskDefinitionId
    is TaskCancelled -> taskDefinitionId
    is ExternalRunCancelFailed -> taskDefinitionId
    is TaskRerunRequested -> taskDefinitionId
    is ProviderUsageRecorded -> taskDefinitionId
    is PolicyDecisionRecorded -> taskDefinitionId
    is ProviderResponseRecorded -> taskDefinitionId
    is ResponseRecordMismatch -> taskDefinitionId
    is WorkflowCreated, is WorkflowCompleted, is WorkflowFailed, is WorkflowCancelled, is UiEventRecorded, is RunForked -> null
}

internal fun WorkflowEvent.logText(): String = when (this) {
    is WorkflowCreated -> "Run created" + (objective?.let { ": $it" } ?: "")
    is TaskBecameReady -> "Ready"
    is ExecutorAssigned -> "Executor assigned: ${executor::class.simpleName ?: "executor"}"
    is AgentAssigned -> "Agent assigned: role ${roleId.value}"
    is TaskStarted -> "Started, attempt $attempt"
    is ApprovalRequired -> "Approval required: $reason"
    is ApprovalDecisionReceived -> when {
        !approved -> "Rejected by ${decidedByRoleId?.value ?: "system"}"
        byDelegation -> "Approved by delegation (${decidedByRoleId?.value ?: "system"})"
        else -> "Approved by ${decidedByRoleId?.value ?: "system"}"
    }
    is ArtifactCreated -> "Artifact created: ${artifact.kind.name} ${artifact.id.value}"
    is VerificationFailed -> "Verification failed: $reason"
    is RetryScheduled -> "Retry scheduled, attempt $nextAttempt${if (delayMillis > 0L) " in ${(delayMillis + 500L) / 1000L} s" else ""}: $reason"
    is TaskEscalated -> "Escalated: $reason" + (reassignedRoleId?.let { " (reassigned to ${it.value})" } ?: "")
    is TaskCompleted -> "Completed"
    is MindChanged -> "Says its mind was changed by what ${saidByTaskDefinitionId.value} handed in"
    is TaskFailed -> "Failed: $reason"
    is HumanDecisionRequired -> "Needs a person: $reason"
    is WorkflowCompleted -> "Run completed"
    is WorkflowFailed -> "Run failed: $reason"
    is WorkflowCancelled -> "Run cancelled"
    is TaskCancelled -> "Cancelled"
    is ExternalRunCancelFailed -> "Could not cancel external run $externalRunId: $reason"
    is TaskRerunRequested -> "Rerun requested from ${fromWorkflowRunId.value}" +
        (editedObjective?.let { ", objective edited: $it" } ?: "")
    is ProviderUsageRecorded -> buildString {
        append("Usage: ${providerId.value}")
        model?.let { append(", model $it") }
        requestSha256?.let { sha ->
            append(", request ${shortFingerprint(sha)}")
            requestChars?.let { append(" ($it chars)") }
        }
        inputTokens?.let { append(", in $it") }
        outputTokens?.let { append(", out $it") }
        costUsd?.let { append(", \$$it") }
        latencyMillis?.let { append(", ${it}ms") }
        if (leftOut.isNotEmpty()) append(", left out to fit: ${leftOut.entries.joinToString { (kind, count) -> "${kind.name} $count" }}")
        if (tokensAvoided > 0) append(", reused a habit with no model call, about $tokensAvoided tokens avoided")
    }
    is PolicyDecisionRecorded -> "Policy ${effect.name} ($code): $action on $resourceType" +
        (resourceId?.let { " $it" } ?: "") + " by $subjectType" + (subjectId?.let { " $it" } ?: "") + ": $reason"
    is UiEventRecorded -> "World: $kind"
    is RunForked -> "Forked from ${parentWorkflowRunId.value} at tick $parentTick"
    is ProviderResponseRecorded -> "Answer $sequence from ${providerId.value} recorded, ${shortFingerprint(payloadSha256)}"
    is ResponseRecordMismatch -> when (fault) {
        ResponseRecordFault.JournalAltered ->
            "This run's history was changed after it was written. Do not rely on it as a record of what happened."
        ResponseRecordFault.ChainBroken ->
            "The record of what this step's provider answered was changed, or part of it is missing."
        ResponseRecordFault.ArtifactAltered ->
            "\"${label.orEmpty()}\" is not the text its provider delivered. It was changed after it arrived."
        ResponseRecordFault.AnswerChanged ->
            "The provider now gives a different text for \"${label.orEmpty()}\", which it had already finished."
    }
}

/**
 * Everything the run's agents did that [scopeOf] claims (it returns null for another run's sessions),
 * in time order: each session's thinking and steps, as far back as the feeds keep them
 * ([com.hereliesaz.geministrator.workflow.SessionActivityFeeds]: in memory, this launch only).
 */
fun agentActivityLines(
    feeds: Map<SessionActivityKey, List<SessionActivityLine>>,
    scopeOf: (SessionActivityKey) -> String?,
    roleOf: (SessionActivityKey) -> String? = { null },
    /** The creature (task id) a session belongs to, so its lines can link to it. */
    taskOf: (SessionActivityKey) -> String? = { null },
): List<LogLine> = feeds.flatMap { (key, lines) ->
    val scope = scopeOf(key) ?: return@flatMap emptyList()
    val role = roleOf(key)
    val task = taskOf(key)
    lines.map { line ->
        val mark = when (line.kind) {
            SessionActivityKind.Thinking -> "thinking"
            SessionActivityKind.Progress -> "step"
            SessionActivityKind.Consultation -> "consultation"
        }
        Triple(line, key, LogLine(line.atEpochMillis, scope, "[$mark] ${line.text}", role, task))
    }
}.sortedWith(compareBy({ it.first.atEpochMillis }, { it.second.providerRunId.value }, { it.first.id }))
    .map { it.third }

/** The task run ids of a run, for deciding whose session a feed belongs to. */
fun sessionScope(
    taskRunToName: Map<TaskRunId, String>,
): (SessionActivityKey) -> String? = { key -> taskRunToName[key.taskRunId] }

/**
 * Everything that happened in the run, in one list: its events and what its agents thought and did,
 * interleaved by time (events first when they fall in the same millisecond). Nothing is dropped or
 * reworded; each line keeps the role it was about.
 */
fun allActivityLines(events: List<LogLine>, agents: List<LogLine>): List<LogLine> =
    (events.asSequence().map { 0 to it } + agents.asSequence().map { 1 to it })
        .sortedWith(compareBy({ it.second.atEpochMillis }, { it.first }))
        .map { it.second }
        .toList()

/** The roles that appear in [lines], in the order they first act. */
fun rolesIn(lines: List<LogLine>): List<String> = lines.mapNotNull { it.role }.distinct()

/** The lines about [role]; all of them when it is null. */
fun linesForRole(lines: List<LogLine>, role: String?): List<LogLine> =
    if (role == null) lines else lines.filter { it.role == role }

/** The task (creature) of each task run of a run, by session, for [agentActivityLines]. */
fun sessionTask(
    taskRunToTask: Map<TaskRunId, String>,
): (SessionActivityKey) -> String? = { key -> taskRunToTask[key.taskRunId] }

/** The role of each task run of a run, by session, for [agentActivityLines]. */
fun sessionRole(
    taskRunToRole: Map<TaskRunId, String>,
): (SessionActivityKey) -> String? = { key -> taskRunToRole[key.taskRunId] }


/**
 * Which run events the chat log says, and in whose words. The words are the event journal's own ([logText]); an event that is only
 * bookkeeping (ready, executor assigned, started, usage, an artifact, a step done) is not said.
 */
internal object RunEventWords {
    /** The line for [event], or null when it is not one a person needs said. */
    fun wordsOf(event: WorkflowEvent): String? = when (event) {
        is WorkflowCreated, is TaskBecameReady, is ExecutorAssigned, is AgentAssigned, is TaskStarted,
        is ArtifactCreated, is ProviderUsageRecorded, is TaskCompleted, is UiEventRecorded,
        is ProviderResponseRecorded -> null
        is ApprovalRequired, is ApprovalDecisionReceived, is VerificationFailed, is RetryScheduled, is TaskEscalated,
        is TaskFailed, is HumanDecisionRequired, is TaskCancelled, is ExternalRunCancelFailed, is TaskRerunRequested,
        is WorkflowCompleted, is WorkflowFailed, is WorkflowCancelled, is RunForked,
        is ResponseRecordMismatch, is MindChanged -> event.logText()
        // An allowance is routine; a refusal, or one that asks for approval, is said.
        is PolicyDecisionRecorded -> if (event.effect != com.hereliesaz.geministrator.policy.PolicyEffect.Allow) event.logText() else null
    }

    /** The task an event is about, if any. */
    fun taskOf(event: WorkflowEvent): TaskDefinitionId? = event.taskOrNull()
}

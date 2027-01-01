package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.events.MindChanged
import com.hereliesaz.geministrator.events.AgentAssigned
import com.hereliesaz.geministrator.events.ArtifactCreated
import com.hereliesaz.geministrator.events.HumanDecisionRequired
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.RetryScheduled
import com.hereliesaz.geministrator.events.TaskBecameReady
import com.hereliesaz.geministrator.events.TaskCancelled
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.events.UiEventRecorded
import com.hereliesaz.geministrator.events.VerificationFailed
import com.hereliesaz.geministrator.events.WorkflowCancelled
import com.hereliesaz.geministrator.events.WorkflowCompleted
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowFailed

/*
 * Replay: a run's state at any tick, rebuilt from its journal alone (docs/RUST-ENGINE-RUNLOOP.md, default 56). Rust
 * (`aive_core::workflow::timeline`) folds; this file only reduces `WorkflowEvent`s to the facts the fold reads and gives the
 * answer Kotlin types. A tick is a count of run events: tick t is the state after the first t run events, and the UI records
 * written at or before it. `UiEventRecorded` events are not run events and do not count.
 */

/** The facts of one run event a replay reads; a field that does not apply to the kind is empty or 0. */
internal data class ReplayFacts(
    val kind: String,
    val task: String = "",
    val role: String = "",
    val attempt: Int = 0,
    val artifact: String = "",
    val reason: String = "",
    val tokens: Long = 0,
    val memory: List<String> = emptyList(),
)

/** Where a task stands in a replay (Rust's `timeline::TaskStatus`). */
enum class ReplayTaskState { Pending, Ready, Running, Retrying, AwaitingHuman, Completed, Failed, Cancelled }

/** Where a replayed run stands (Rust's `timeline::RunStatus`). */
enum class ReplayRunState { Running, Completed, Failed, Cancelled }

/** One task of a replayed run. */
data class ReplayTask(
    val task: String,
    val status: ReplayTaskState,
    val attempt: Int,
    val role: String,
    val artifacts: List<String>,
    val reason: String,
    val tokens: Long,
)

/** A run at a tick. [memory] the addresses delivered so far; [ui] the records shown. */
data class RunReplay(
    val tick: Long,
    val run: ReplayRunState,
    val runReason: String,
    val tasks: List<ReplayTask>,
    val tokens: Long,
    val memory: List<String>,
    val ui: List<UiEventRecorded>,
)

/** The facts a replay reads of [this] event; null for a UI record, which is not a run event. */
internal fun WorkflowEvent.replayFacts(): ReplayFacts? = when (this) {
    is UiEventRecorded -> null
    is TaskBecameReady -> ReplayFacts("TaskBecameReady", taskDefinitionId.value)
    is TaskStarted -> ReplayFacts("TaskStarted", taskDefinitionId.value, attempt = attempt)
    is AgentAssigned -> ReplayFacts("AgentAssigned", taskDefinitionId.value, role = roleId.value)
    is ArtifactCreated -> ReplayFacts("ArtifactCreated", taskDefinitionId.value, artifact = artifact.id.value)
    is VerificationFailed -> ReplayFacts("VerificationFailed", taskDefinitionId.value, reason = reason)
    is RetryScheduled -> ReplayFacts("RetryScheduled", taskDefinitionId.value, attempt = nextAttempt, reason = reason)
    is TaskEscalated -> ReplayFacts("TaskEscalated", taskDefinitionId.value, reason = reason)
    is HumanDecisionRequired -> ReplayFacts("HumanDecisionRequired", taskDefinitionId?.value.orEmpty(), reason = reason)
    is TaskCompleted -> ReplayFacts("TaskCompleted", taskDefinitionId.value)
    is MindChanged -> ReplayFacts("MindChanged", taskDefinitionId.value)
    is TaskFailed -> ReplayFacts("TaskFailed", taskDefinitionId.value, reason = reason)
    is TaskCancelled -> ReplayFacts("TaskCancelled", taskDefinitionId.value)
    is ProviderUsageRecorded -> ReplayFacts(
        "ProviderUsageRecorded",
        taskDefinitionId.value,
        tokens = (inputTokens ?: 0L) + (outputTokens ?: 0L),
        memory = deliveredMemoryAddresses.orEmpty().toList(),
    )
    is WorkflowCompleted -> ReplayFacts("WorkflowCompleted")
    is WorkflowCancelled -> ReplayFacts("WorkflowCancelled")
    is WorkflowFailed -> ReplayFacts("WorkflowFailed", reason = reason)
    // Every other kind is a run event the view ignores; it still counts as a tick.
    else -> ReplayFacts(this::class.simpleName.orEmpty())
}

/** The run events of [events] as replay reads them, in order: the journal a tick counts along. */
internal fun runFacts(events: List<WorkflowEvent>): List<ReplayFacts> = events.mapNotNull { it.replayFacts() }

internal data class ReplayCore(
    val tick: Long,
    val run: ReplayRunState,
    val runReason: String,
    val tasks: List<ReplayTask>,
    val tokens: Long,
    val memory: List<String>,
    val uiSeqs: List<Long>,
)

internal expect fun replayCore(facts: List<ReplayFacts>, ui: List<UiEventRecorded>, tick: Long): ReplayCore

internal expect fun activityCore(facts: List<ReplayFacts>, buckets: Int): List<Long>

/** How many ticks [events] can be scrubbed to: the run events written (tick 0 is before the first). */
fun lastTick(events: List<WorkflowEvent>): Long = events.count { it !is UiEventRecorded }.toLong()

/** The tick just before [task] first started in [events]: what a fork from that step keeps. Null for a step that has not started. */
internal fun tickBeforeStart(events: List<WorkflowEvent>, task: com.hereliesaz.geministrator.domain.TaskDefinitionId): Long? =
    events.filter { it !is UiEventRecorded }.indexOfFirst { it is TaskStarted && it.taskDefinitionId == task }.takeIf { it > 0 }?.toLong()

/** [events]' run at [tick] (past the end is the end): statuses, spend, memory delivered, and the UI records shown by then. */
fun replayRunAt(events: List<WorkflowEvent>, tick: Long): RunReplay {
    val ui = events.uiRecords()
    val core = replayCore(runFacts(events), ui, tick)
    val bySeq = ui.associateBy { it.seq }
    return RunReplay(
        tick = core.tick,
        run = core.run,
        runReason = core.runReason,
        tasks = core.tasks,
        tokens = core.tokens,
        memory = core.memory,
        ui = core.uiSeqs.mapNotNull { bySeq[it] },
    )
}

/** The journal's activity in [buckets] equal slices (events plus thousands of tokens): the scrubber's histogram. */
fun runActivity(events: List<WorkflowEvent>, buckets: Int): List<Long> = activityCore(runFacts(events), buckets)

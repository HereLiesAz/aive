package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskClock
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/*
 * The run machine, Kotlin side (docs/RUST-ENGINE-RUNLOOP.md): a machine opened over one run, fed inputs, answering with
 * changes, journal entries and effects. The machine is Rust (`aive_core::workflow::run`, `rust/crates/aive-ffi/src/run_machine.rs`).
 * The app's loop uses it through `WorkflowEngine` and [RunMachineDriver]; `NativeCoreParityTest` checks it against Kotlin's rules.
 */

/** An input to one step. */
internal sealed interface RunInput {
    /** The clock. The machine never reads one. */
    data class Tick(val nowEpochMillis: Long) : RunInput

    /** [taskId] was just marked Failed and its failure policy has not run: for what waits on it, it is still working. */
    data class Undecided(val taskId: TaskDefinitionId) : RunInput

    /** The failure policy has run for [taskId]. */
    data class Decided(val taskId: TaskDefinitionId) : RunInput

    /** A session was observed; [status] is Kotlin's mapping of the gateway's status. A change the transition table forbids is ignored, as `reconcile` does. */
    data class Observed(val taskId: TaskDefinitionId, val status: TaskRunStatus) : RunInput

    /**
     * What one session reported ([WorkflowEngine.reconcile]'s per-handle body): the gateway's [status], Kotlin's [verdict] on the output
     * with its [message], what the session spent since the last report ([usageTokens], input plus output), and the [artifacts] it handed back.
     */
    data class Reconcile(
        val taskId: TaskDefinitionId,
        val status: ManagedSessionStatus,
        val verdict: RunVerdict,
        val message: String,
        val usageTokens: Long?,
        val artifacts: List<RunArtifactFact>,
    ) : RunInput

    /** A role's token budget changed; null clears it. */
    data class RoleBudget(val roleId: String, val budget: Long?) : RunInput

    /** What a session spent between the last poll and the stop the machine asked for with `CancelSession`. */
    data class Stopped(val taskId: TaskDefinitionId, val usageTokens: Long?, val refusal: String? = null) : RunInput

    /**
     * What Kotlin knows about a working creature's clock this cycle: the last sign of life its session showed, the queen's own
     * allowance (`DeadlinePolicy`, used only if it needs a new clock), and whether it waits on the keeper for a reason the
     * machine cannot see (a nested approval, a keeper question).
     */
    data class Clock(val taskId: TaskDefinitionId, val progressAt: Long?, val autoMillis: Long, val autoHardMillis: Long, val awaits: Boolean) : RunInput

    /** The spend caps and what has been spent, in micro-dollars (`SpendCaps`, `knownCostUsd`, `hourlySpend`). */
    data class Spending(
        val runCostCapMicros: Long?,
        val hourlyCapMicros: Long?,
        val runKnownMicros: Long,
        val runUnpriced: Boolean,
        val hourlyKnownMicros: Long,
        val hourlyUnpriced: Boolean,
    ) : RunInput

    /** A system executor's integration became available or unavailable in this runtime. */
    data class Availability(val taskId: TaskDefinitionId, val available: Boolean) : RunInput

    /** An integration's answer to a `DispatchExecutor` or `PollExecutor` effect (`TaskExecutorExecution`): its status and remote run. */
    data class ExecutorObserved(val taskId: TaskDefinitionId, val status: TaskRunStatus, val externalRunId: String?) : RunInput

    /** The keeper paused or resumed the hive, or a spend cap stopped or released the run: nothing new starts while either holds. */
    data class Flags(val paused: Boolean, val spendStopped: Boolean) : RunInput

    /**
     * The answer to a `Prepare` effect: the provider the gateway chose for the task ([ProviderSelectionRequest] built, `resolveProvider`
     * asked), the estimate of its input tokens, and whether it is held at a plan gate (its plan is drafted first).
     */
    data class Prepared(val taskId: TaskDefinitionId, val providerId: String, val estimateTokens: Long, val planGate: Boolean) : RunInput

    /** A `DraftPlan` finished: [plan] says a plan text exists and the task is held for the keeper; otherwise the provider plans inside its run. */
    data class Drafted(val taskId: TaskDefinitionId, val spentTokens: Long?, val plan: Boolean) : RunInput

    /** A `DraftPlan` was refused or cut off. */
    data class DraftFailed(val taskId: TaskDefinitionId, val spentTokens: Long?) : RunInput

    /** A `StartSession` created the session. */
    data class Started(val taskId: TaskDefinitionId, val providerId: String, val providerRunId: String) : RunInput

    /** A `Prepare` cannot be answered with a provider (its role is missing or disabled): the task fails before it starts, with no retry. */
    data class PrepareFailed(val taskId: TaskDefinitionId) : RunInput

    /** A `StartSession` was refused by the provider (`ManagedSessionFailure`): that task's failure, not the batch's. */
    data class Refused(val taskId: TaskDefinitionId) : RunInput

    /** A keeper command or a decided gate (slice 4): the engine function of the same name, as machine logic. */
    data class Keeper(val command: RunCommand) : RunInput

    /** Answer to a `CheckRelease` effect: nothing vetoes, release the task. */
    data class Release(val taskId: TaskDefinitionId) : RunInput

    /** Answer to a `CheckRelease` effect: a veto. [cancel] is a policy denial (the task is Cancelled); otherwise it stays Blocked with [code] and [message]. */
    data class Veto(val taskId: TaskDefinitionId, val code: String, val message: String, val cancel: Boolean) : RunInput
}

/** The keeper commands and gate decisions the machine decides; Kotlin keeps every wording and the gate store. */
internal sealed interface RunCommand {
    /** `approvePlanGate`; [enginePlanGate] is `TaskRun.isHeldAtEnginePlanGate()`. */
    data class ApprovePlanGate(val taskId: TaskDefinitionId, val enginePlanGate: Boolean) : RunCommand

    /** `resolveEscalation`: retry ([approved]) or stop. */
    data class ResolveEscalation(val taskId: TaskDefinitionId, val approved: Boolean) : RunCommand

    /** `escalateTimedOut`. */
    data class EscalateTimedOut(val taskId: TaskDefinitionId, val reason: String) : RunCommand

    /** `escalateOutcomeUncertain`; [reason] is also the blocking message. */
    data class EscalateOutcomeUncertain(val taskId: TaskDefinitionId, val reason: String) : RunCommand

    /** `completeHumanApprovalTask`. */
    data class CompleteHumanApproval(val taskId: TaskDefinitionId) : RunCommand

    /** `cancelWorkflow`. */
    data object Cancel : RunCommand

    /** `ApplicationRuntime.setKeeperPause(true)`: nothing new starts; a finished run is left alone. */
    data object Pause : RunCommand

    /** `ApplicationRuntime.setKeeperPause(false)`. */
    data object Resume : RunCommand

    /** `liftSpendPause`: [restores] are the run's `PausedTaskSnapshot`s. A run no spend cap stopped is left alone. */
    data class LiftSpend(val restores: List<RunRestoreTask>) : RunCommand

    /**
     * `WorkflowRuntimeCoordinator.rewind`: [fresh] are the tasks of `TaskRerunPlanner.rerunSet` that had started, each as
     * `WorkflowRunFactory.create` builds it. Kotlin stops their sessions and gates first and sends what those sessions spent.
     */
    data class Rewind(val fresh: List<RunFreshTask>) : RunCommand
}

/** Where a task parked by a spend stop goes back to (`PausedTaskSnapshot`). */
internal data class RunRestoreTask(
    val taskId: TaskDefinitionId,
    val status: TaskRunStatus,
    val code: String,
    val message: String,
    val resumeAsRetry: Boolean,
)

/** A task as `WorkflowRunFactory.create` builds it for a rewind. */
internal data class RunFreshTask(
    val taskId: TaskDefinitionId,
    val status: TaskRunStatus,
    val code: String,
    val message: String,
    val roleId: String,
    /** What the session stopped for the rewind spent after the last poll. */
    val stoppedTokens: Long,
)

/** Kotlin's verdict on a finished session's output; it reads the artifact bodies, so it decides. */
internal enum class RunVerdict { Pass, GateTurnedBack, ContractViolated, Rejected }

/** An artifact as the machine tracks it: bodies stay in Kotlin, the machine gets an id and a [key] of the content. */
internal data class RunArtifactFact(val id: String, val key: String, val notPassed: Boolean = false)

/** The key of an artifact's content: its text and uri, without sending either. */
internal fun artifactKey(artifact: com.hereliesaz.geministrator.domain.ArtifactRef): String =
    "${artifact.textContent?.length}:${artifact.textContent?.hashCode()}:${artifact.uri}"

/** What changed on one task: only the fields that changed. */
internal data class RunTaskChange(
    val taskId: TaskDefinitionId,
    val status: TaskRunStatus?,
    /** The new blocking code; empty clears it. */
    val code: String?,
    /** The new blocking message; empty clears it. Kotlin owns the wording. */
    val message: String?,
    val attempt: Int? = null,
    val heldAttempts: Int? = null,
    val timedOutAttempts: Int? = null,
    /** The new total of tokens used. */
    val tokens: Long? = null,
    /** The new provider id; empty clears it. */
    val providerId: String? = null,
    /** The new provider run id; empty clears it. */
    val providerRunId: String? = null,
    /** The new external run id. */
    val externalRunId: String? = null,
    /** The creature's clock, when it changed; Kotlin writes it to `TaskRun.clock`. */
    val clock: TaskClock? = null,
    /** The creature's clock was taken away: Kotlin sets `TaskRun.clock` to null. */
    val clockCleared: Boolean = false,
    /** The artifact ids now, in order, when they changed; Kotlin keeps the bodies and merges by id. */
    val artifactIds: List<String>? = null,
)

/** Why the machine escalated a task (`aive_core::workflow::run::Escalation`). */
internal sealed interface RunEscalation {
    /** An effect may or may not have happened; Kotlin words it. */
    data object OutcomeUncertain : RunEscalation

    /** The words Kotlin sent in with the command that escalated it. */
    data class Given(val reason: String) : RunEscalation
}

/** What the keeper has to decide (`aive_core::workflow::run::Decision`). */
internal sealed interface RunDecision {
    /** The step is a person's. */
    data object HumanApproval : RunDecision

    /** A drafted plan waits. */
    data object PlanGate : RunDecision

    /** The task was escalated. */
    data class Escalated(val why: RunEscalation) : RunDecision
}

/** Which usage report an entry stands for: a polled session's, or a stopped one's last. */
internal enum class RunUsageReport { Observed, Stopped }

/**
 * A journal entry to append, in decision order (`aive_core::workflow::run::Event`). Each is named as its `WorkflowEvent` and carries
 * what Kotlin cannot recover from the task alone.
 */
internal sealed interface RunJournalEntry {
    data object WorkflowCompleted : RunJournalEntry
    data object WorkflowCancelled : RunJournalEntry

    /** The keeper rejected an escalation, which ends the run. */
    data object WorkflowFailed : RunJournalEntry
    data class TaskCompleted(val taskId: TaskDefinitionId) : RunJournalEntry
    data class TaskCancelled(val taskId: TaskDefinitionId) : RunJournalEntry

    /** The keeper rejected the task's escalation. */
    data class TaskFailed(val taskId: TaskDefinitionId) : RunJournalEntry
    data class HumanDecisionRequired(val taskId: TaskDefinitionId, val decision: RunDecision) : RunJournalEntry
    data class TaskEscalated(val taskId: TaskDefinitionId, val why: RunEscalation) : RunJournalEntry

    /** [roleId] is the acting role. */
    data class AgentAssigned(val taskId: TaskDefinitionId, val roleId: RoleDefinitionId) : RunJournalEntry
    data class ExecutorAssigned(val taskId: TaskDefinitionId) : RunJournalEntry
    data class TaskStarted(val taskId: TaskDefinitionId, val attempt: Int) : RunJournalEntry
    data class ProviderUsageRecorded(val taskId: TaskDefinitionId, val report: RunUsageReport) : RunJournalEntry

    /** [reason] is the verdict's message. */
    data class VerificationFailed(val taskId: TaskDefinitionId, val reason: String) : RunJournalEntry

    /** [artifactId] is the artifact that is new on the task. */
    data class ArtifactCreated(val taskId: TaskDefinitionId, val artifactId: String) : RunJournalEntry

    /** The provider refused to stop its run [runId], for [reason]. */
    data class ExternalRunCancelFailed(val taskId: TaskDefinitionId, val runId: String, val reason: String) : RunJournalEntry
}

/** Why the machine stops a session: its hard stop passed, its role's token budget is spent, or its step's allowance is. */
internal enum class RunStopCause { Deadline, RoleBudget, Allowance }

/** The spend cap that was reached; [RunCostUnknown] is the run's cap with usage that has no price. */
internal enum class RunSpendCap { RunCost, RunCostUnknown, Hourly }

/** Something for Kotlin to do (`aive_core::workflow::run::Effect`, which says which input answers each). */
internal sealed interface RunEffect {
    /** Choose a provider for the task and build its request. */
    data class Prepare(val taskId: TaskDefinitionId, val attempt: Int) : RunEffect
    data class DraftPlan(val taskId: TaskDefinitionId, val attempt: Int, val providerId: String) : RunEffect

    /** [planning]: the session starts as a planning session. */
    data class StartSession(val taskId: TaskDefinitionId, val attempt: Int, val providerId: String, val planning: Boolean) : RunEffect
    data class CancelSession(val taskId: TaskDefinitionId, val attempt: Int, val why: RunStopCause) : RunEffect

    /** Say whether the task may be released. [granted]: a person's approval upstream of it was granted. */
    data class CheckRelease(val taskId: TaskDefinitionId, val attempt: Int, val granted: Boolean) : RunEffect
    data class DispatchExecutor(val taskId: TaskDefinitionId, val attempt: Int) : RunEffect
    data class PollExecutor(val taskId: TaskDefinitionId, val attempt: Int) : RunEffect
    data class NoteSoftDeadline(val taskId: TaskDefinitionId, val attempt: Int) : RunEffect

    /** Open the gate where the keeper decides about an effect whose outcome is unknown. */
    data class EnsureGate(val taskId: TaskDefinitionId, val attempt: Int) : RunEffect
    data class SpendStop(val cap: RunSpendCap) : RunEffect
}

/** What one step answers. */
internal data class RunStepResult(
    val changes: List<RunTaskChange>,
    val runStatus: WorkflowRunStatus?,
    val entries: List<RunJournalEntry>,
    val effects: List<RunEffect>,
    /** Whether the run changed, so it is written. */
    val persist: Boolean,
)

/** The passes of a step (`aive_core::workflow::run::passes`); a step runs the ones in the mask, in this order. */
internal object RunPasses {
    const val BUDGET_HOLDS = 1
    const val STOPS = 2
    const val DEADLINES = 4
    const val SPEND = 8
    const val SETTLE = 16
    const val SYSTEM = 32
    const val DISPATCH = 64
    const val AVAILABILITY = 128
    const val ALL = 255
}

/** A run as a machine is opened over it: the run, its definition, and the facts a pass reads that the run does not hold. */
internal data class RunOpening(
    val definition: WorkflowDefinition,
    val run: WorkflowRun,
    /** Failures whose policy has not run: for what waits on them they still count as working. */
    val undecidedFailures: Set<TaskDefinitionId> = emptySet(),
    val roleBudgets: Map<String, Long> = emptyMap(),
    val paused: Boolean = false,
    val spendStopped: Boolean = false,
    /** System tasks whose executor integration is not available in this runtime. */
    val unavailableExecutors: Set<TaskDefinitionId> = emptySet(),
    /** What each task under way that has reported no usage is expected to spend (the estimate of its input), for the role budgets' reservations. */
    val estimates: Map<TaskDefinitionId, Long> = emptyMap(),
)

/** [opening] is the run now, and [changed] the tasks whose facts differ from what the machine was last given; only those cross. */
internal data class RunReopening(val opening: RunOpening, val changed: Set<TaskDefinitionId>)

/** A machine opened over one run. Close it when the run is dropped. */
internal interface RunMachineHandle : AutoCloseable {
    /**
     * One crossing: the inputs of a cycle in, what to do out. Throws `IllegalArgumentException("Illegal task transition: ...")` as `TaskRunTransitions.requireAllowed` does.
     * With [reopen] the machine is first made the one a fresh open over the run as it is now would give; [RunMachines] sends it.
     */
    fun step(inputs: List<RunInput>, passes: Int = RunPasses.ALL, reopen: RunReopening? = null): RunStepResult

    /** The canonical snapshot ([runSnapshotInKotlin] is the oracle for it). */
    fun snapshot(): String
}

/**
 * Opens a machine over [run]. On Android and the desktop this is a native object; if the library cannot be loaded it throws
 * `NativeCoreUnavailable` and does not fall back.
 */
internal expect fun openRunMachine(opening: RunOpening): RunMachineHandle

/** [openRunMachine] over [run] with the facts named one by one. */
internal fun openRunMachine(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    undecidedFailures: Set<TaskDefinitionId> = emptySet(),
    roleBudgets: Map<String, Long> = emptyMap(),
    paused: Boolean = false,
    spendStopped: Boolean = false,
    unavailableExecutors: Set<TaskDefinitionId> = emptySet(),
    estimates: Map<TaskDefinitionId, Long> = emptyMap(),
): RunMachineHandle = openRunMachine(
    RunOpening(definition, run, undecidedFailures, roleBudgets, paused, spendStopped, unavailableExecutors, estimates),
)

/** Whether Kotlin may veto this task's release (`WorkflowRunFactory.refreshReadiness`'s policy, input and check-work checks). */
internal fun releaseCheckNeeded(task: TaskDefinition): Boolean {
    val repository = task.executor.withoutPlacement() as? TaskExecutor.RepositoryOperation
    return (repository != null && repository.isMutation()) || task.isEffectfulStep() || task.contract != null
}

/** The token allowance a template-made step declares, as the machine takes it (`stepTokenAllowance`). */
internal fun allowanceOf(task: TaskDefinition?): Long? = stepTokenAllowance(task)

/** The status names the snapshot uses, as Kotlin spells them. */
private fun dash(text: String?): String = if (text.isNullOrEmpty()) "-" else text

/**
 * The snapshot of [run] as Kotlin renders it, the oracle for the machine's: `run=<status>` then one
 * `id:status:attempt:code:message:undecided:tokens:held:timedOut:provider:providerRun:retryNotBefore:estimate:externalRun:clock:artifactIds` per task, sorted by id, spaces of a message written `_`.
 */
internal fun runSnapshotInKotlin(run: WorkflowRun, undecidedFailures: Set<TaskDefinitionId> = emptySet()): String =
    buildString {
        append("run=").append(run.status.name)
        run.taskRuns.entries.sortedBy { it.key.value }.forEach { (id, taskRun) ->
            append(' ').append(id.value).append(':').append(taskRun.status.name).append(':').append(taskRun.attempt)
                .append(':').append(dash(taskRun.blockingReason?.code))
                .append(':').append(dash(taskRun.blockingReason?.message?.replace(' ', '_')))
                .append(':').append(if (id in undecidedFailures) 1 else 0)
                .append(':').append(taskRun.usage?.totalTokens ?: 0L)
                .append(':').append(taskRun.heldAttempts)
                .append(':').append(taskRun.timedOutAttempts)
                .append(':').append(dash(taskRun.assignedProviderId?.value))
                .append(':').append(dash(taskRun.providerRunId?.value))
                .append(':').append(taskRun.retryNotBefore?.toString() ?: "-")
                .append(':').append(taskRun.estimateForMachine())
                .append(':').append(dash(taskRun.externalRunId))
                .append(':').append(clockSnapshot(taskRun.clock))
                .append(':').append(dash(taskRun.artifacts.joinToString("+") { it.id.value }))
        }
    }

/** The estimate the machine keeps for a task: Kotlin sends none at open, so a run opened from the store has none to reserve. */
private fun com.hereliesaz.geministrator.domain.TaskRun.estimateForMachine(): Long = 0L

/** A clock as the snapshot writes it: its numbers joined by `/`, `-` for none. */
internal fun clockSnapshot(clock: TaskClock?): String = clock?.let {
    listOf(
        it.attempt.toString(), it.startedAtEpochMillis.toString(), it.autoMillis.toString(), it.autoHardMillis.toString(),
        it.waitedMillis.toString(), it.waitingSinceEpochMillis?.toString() ?: "-", it.lastSeenEpochMillis.toString(),
        it.progressAtEpochMillis.toString(), it.softAtEpochMillis?.toString() ?: "-", it.activeMillisAtEnd?.toString() ?: "-",
    ).joinToString("/")
} ?: "-"

package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/*
 * The run machine, Kotlin side (docs/RUST-ENGINE-RUNLOOP.md, slices 0 and 2): one machine per live run, fed inputs, answering with
 * changes, journal entries and effects. The machine is Rust (`aive_core::workflow::run`, `rust/crates/aive-ffi/src/run_machine.rs`);
 * the Kotlin engine and coordinator stay as the oracle it is tested against. Nothing in the app's loop calls it yet: it
 * switches in at slice 8, and until then `NativeCoreParityTest` is its only caller.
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

    /** Answer to a `CheckRelease` effect: nothing vetoes, release the task. */
    data class Release(val taskId: TaskDefinitionId) : RunInput

    /** Answer to a `CheckRelease` effect: a veto. [cancel] is a policy denial (the task is Cancelled); otherwise it stays Blocked with [code] and [message]. */
    data class Veto(val taskId: TaskDefinitionId, val code: String, val message: String, val cancel: Boolean) : RunInput
}

/** What changed on one task: only the fields that changed. */
internal data class RunTaskChange(
    val taskId: TaskDefinitionId,
    val status: TaskRunStatus?,
    /** The new blocking code; empty clears it. */
    val code: String?,
    /** The new blocking message; empty clears it. Kotlin owns the wording. */
    val message: String?,
)

/** A journal entry to append, in decision order; [kind] is a `WorkflowEvent` class name. */
internal data class RunJournalEntry(val kind: String, val taskId: String)

/** Something for Kotlin to do. */
internal data class RunEffect(val kind: String, val taskId: String, val attempt: Int)

/** What one step answers. */
internal data class RunStepResult(
    val changes: List<RunTaskChange>,
    val runStatus: WorkflowRunStatus?,
    val entries: List<RunJournalEntry>,
    val effects: List<RunEffect>,
    /** Whether the run changed, so it is written. */
    val persist: Boolean,
)

/** A machine opened over one run. Close it when the run is dropped. */
internal interface RunMachineHandle : AutoCloseable {
    /** One crossing: the inputs of a cycle in, what to do out. Throws `IllegalArgumentException("Illegal task transition: ...")` as `TaskRunTransitions.requireAllowed` does. */
    fun step(inputs: List<RunInput>): RunStepResult

    /** The canonical snapshot ([runSnapshotInKotlin] is the oracle for it). */
    fun snapshot(): String
}

/**
 * Opens a machine over [run]. On Android and the desktop this is a native object; if the library cannot be loaded it throws
 * `NativeCoreUnavailable` and does not fall back.
 */
internal expect fun openRunMachine(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    undecidedFailures: Set<TaskDefinitionId> = emptySet(),
): RunMachineHandle

/** Whether Kotlin may veto this task's release (`WorkflowRunFactory.refreshReadiness`'s policy, input and check-work checks). */
internal fun releaseCheckNeeded(task: TaskDefinition): Boolean {
    val repository = task.executor.withoutPlacement() as? TaskExecutor.RepositoryOperation
    return (repository != null && repository.isMutation()) || task.isEffectfulStep() || task.contract != null
}

/** The status names the snapshot uses, as Kotlin spells them. */
private fun dash(text: String?): String = if (text.isNullOrEmpty()) "-" else text

/**
 * The snapshot of [run] as Kotlin renders it, the oracle for the machine's: `run=<status>` then one
 * `id:status:attempt:code:message:undecided` per task, sorted by id, spaces of a message written `_`.
 */
internal fun runSnapshotInKotlin(run: WorkflowRun, undecidedFailures: Set<TaskDefinitionId> = emptySet()): String =
    buildString {
        append("run=").append(run.status.name)
        run.taskRuns.entries.sortedBy { it.key.value }.forEach { (id, taskRun) ->
            append(' ').append(id.value).append(':').append(taskRun.status.name).append(':').append(taskRun.attempt)
                .append(':').append(dash(taskRun.blockingReason?.code))
                .append(':').append(dash(taskRun.blockingReason?.message?.replace(' ', '_')))
                .append(':').append(if (id in undecidedFailures) 1 else 0)
        }
    }

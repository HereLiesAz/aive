package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRunId
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The run machines of the live runs, one kept per run between passes (docs/RUST-ENGINE-RUNLOOP.md, default 60).
 *
 * A pass asks for the machine with [open] and closes it when it is done, as if it opened its own. What it gets is the machine the run
 * already has, brought up to the run as it is now by its first step: the tasks whose facts changed since the machine was last given
 * them, and nothing about the others. The run is Kotlin's and changes between passes (a keeper's command, a gate, an edit, the
 * content Kotlin adds to what a step decided), so the machine is always given Kotlin's facts and never trusted to have kept its own:
 * it answers what a machine opened fresh over the same run would.
 *
 * Safe from any coroutine: a machine is out of the store while a pass has it, and a second pass over the same run meanwhile opens
 * its own.
 */
internal class RunMachines(private val opener: (RunOpening) -> RunMachineHandle = ::openRunMachine) {
    /** What the machine was last told of one task; a task for which this is the same now is not sent again. */
    private data class Given(val taskRun: TaskRun, val undecided: Boolean, val unavailable: Boolean, val estimate: Long)

    private class Held(val handle: RunMachineHandle, val definition: WorkflowDefinition, var given: Map<TaskDefinitionId, Given>)

    private val idle = MutableStateFlow<Map<WorkflowRunId, Held>>(emptyMap())

    /** The machine of [opening]'s run. Close it to give it back. */
    fun open(opening: RunOpening): RunMachineHandle {
        val now = opening.run.taskRuns.mapValues { (id, taskRun) ->
            Given(taskRun, id in opening.undecidedFailures, id in opening.unavailableExecutors, opening.estimates[id] ?: 0L)
        }
        val held = take(opening.run.id)
        // A machine's tasks, their order and their definitions are fixed when it is opened.
        if (held != null && held.definition == opening.definition && held.given.keys.toList() == now.keys.toList()) {
            val changed = now.filterTo(LinkedHashMap()) { (id, given) -> held.given[id] != given }.keys
            return Lease(opening.run.id, held, now, RunReopening(opening, changed))
        }
        held?.handle?.close()
        return Lease(opening.run.id, Held(opener(opening), opening.definition, now), now, reopen = null)
    }

    /** Closes the machine of a run that has ended. */
    fun forget(runId: WorkflowRunId) {
        take(runId)?.handle?.close()
    }

    private inner class Lease(
        private val runId: WorkflowRunId,
        private val held: Held,
        private val now: Map<TaskDefinitionId, Given>,
        private var reopen: RunReopening?,
    ) : RunMachineHandle {
        private var failed = false
        private var closed = false

        override fun step(inputs: List<RunInput>, passes: Int, reopen: RunReopening?): RunStepResult {
            val result = try {
                held.handle.step(inputs, passes, reopen ?: this.reopen)
            } catch (failure: Throwable) {
                // How much of it the machine took is not known, so it is not kept.
                failed = true
                throw failure
            }
            this.reopen = null
            held.given = now
            return result
        }

        override fun snapshot(): String {
            // A machine that has not been brought up to the run yet has nothing to say about it.
            if (reopen != null) step(emptyList(), passes = 0)
            return held.handle.snapshot()
        }

        override fun close() {
            if (closed) return
            closed = true
            if (failed) held.handle.close() else giveBack(runId, held)
        }
    }

    private fun take(runId: WorkflowRunId): Held? {
        while (true) {
            val all = idle.value
            val held = all[runId] ?: return null
            if (idle.compareAndSet(all, all - runId)) return held
        }
    }

    private fun giveBack(runId: WorkflowRunId, held: Held) {
        while (true) {
            val before = idle.value
            // The run used last stands last; the ones used longest ago go first.
            val kept = before - runId + (runId to held)
            val after = kept - kept.keys.take((kept.size - MAX_IDLE).coerceAtLeast(0)).toSet()
            if (!idle.compareAndSet(before, after)) continue
            before.values.filterNot { it in after.values }.forEach { it.handle.close() }
            return
        }
    }

    private companion object {
        /** A run and the runs nested in it; a run past this opens again when it is next cycled. */
        const val MAX_IDLE = 8
    }
}

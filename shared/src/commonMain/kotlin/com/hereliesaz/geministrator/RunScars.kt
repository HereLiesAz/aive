package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/** Finished runs of this workflow, newest first. */
internal fun runScars(currentRun: WorkflowRun, runs: List<WorkflowRun>): List<WorkflowRun> = runs
    .filter { it.workflowDefinitionId == currentRun.workflowDefinitionId && it.id != currentRun.id }
    .filter { it.status in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled) }
    .sortedByDescending { it.updatedAtEpochMillis }

/** The status groups the "All runs" list can be narrowed to. */
internal enum class RunStatusFilter { All, Running, Paused, Done, Failed, Stopped }

/** The group a run falls in: unfinished runs are Running, or Paused while the keeper's pause is on; the rest by how they ended. */
internal fun runStatusGroup(run: WorkflowRun): RunStatusFilter = when (run.status) {
    WorkflowRunStatus.Completed -> RunStatusFilter.Done
    WorkflowRunStatus.Failed -> RunStatusFilter.Failed
    WorkflowRunStatus.Cancelled -> RunStatusFilter.Stopped
    else -> if (run.keeperPause != null) RunStatusFilter.Paused else RunStatusFilter.Running
}

/** Every run of every project, newest first, narrowed by [filter]: running and paused ones included (unlike [runScars]). */
internal fun allRunsFor(runs: List<WorkflowRun>, filter: RunStatusFilter): List<WorkflowRun> = runs
    .filter { filter == RunStatusFilter.All || runStatusGroup(it) == filter }
    .sortedByDescending { it.updatedAtEpochMillis }

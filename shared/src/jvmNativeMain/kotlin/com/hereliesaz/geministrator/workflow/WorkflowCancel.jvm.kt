package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import uniffi.aive_ffi.cancelledTaskFlags

internal actual fun cancelledRunView(run: WorkflowRun, nowEpochMillis: Long): WorkflowRun {
    NativeCore.require()
    val ids = run.taskRuns.keys.toList()
    val flags = cancelledTaskFlags(nativeRunStatus(run.status), run.taskRuns.values.map { nativeStatus(it.status) }) ?: return run
    val cancelled = ids.filterIndexed { at, _ -> flags[at] }.toSet()
    return run.copy(
        status = WorkflowRunStatus.Cancelled,
        taskRuns = run.taskRuns.mapValues { (id, taskRun) -> if (id in cancelled) taskRun.copy(status = TaskRunStatus.Cancelled) else taskRun },
        updatedAtEpochMillis = nowEpochMillis,
    )
}

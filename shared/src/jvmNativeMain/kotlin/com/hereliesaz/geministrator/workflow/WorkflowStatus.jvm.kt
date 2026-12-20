package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import uniffi.aive_ffi.TaskStatusFact
import uniffi.aive_ffi.WorkflowRunStatusKind
import uniffi.aive_ffi.deriveWorkflowStatus as deriveWorkflowStatusNative

internal actual fun deriveWorkflowStatus(run: WorkflowRun): WorkflowRunStatus {
    NativeCore.require()
    val tasks = run.taskRuns.values.map {
        TaskStatusFact(status = nativeStatus(it.status), optionalSkipped = it.blockingReason?.code == OPTIONAL_STEP_SKIPPED)
    }
    return when (deriveWorkflowStatusNative(nativeRunStatus(run.status), tasks)) {
        WorkflowRunStatusKind.CREATED -> WorkflowRunStatus.Created
        WorkflowRunStatusKind.RUNNING -> WorkflowRunStatus.Running
        WorkflowRunStatusKind.AWAITING_HUMAN -> WorkflowRunStatus.AwaitingHuman
        WorkflowRunStatusKind.COMPLETED -> WorkflowRunStatus.Completed
        WorkflowRunStatusKind.FAILED -> WorkflowRunStatus.Failed
        WorkflowRunStatusKind.CANCELLED -> WorkflowRunStatus.Cancelled
    }
}

internal fun nativeRunStatus(status: WorkflowRunStatus): WorkflowRunStatusKind = when (status) {
    WorkflowRunStatus.Created -> WorkflowRunStatusKind.CREATED
    WorkflowRunStatus.Running -> WorkflowRunStatusKind.RUNNING
    WorkflowRunStatus.AwaitingHuman -> WorkflowRunStatusKind.AWAITING_HUMAN
    WorkflowRunStatus.Completed -> WorkflowRunStatusKind.COMPLETED
    WorkflowRunStatus.Failed -> WorkflowRunStatusKind.FAILED
    WorkflowRunStatus.Cancelled -> WorkflowRunStatusKind.CANCELLED
}

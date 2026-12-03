package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/** True when a run has finished: a finished swarm is continued by the next feed, and its steps can be run again. */
fun WorkflowRunStatus.isFinished(): Boolean =
    this == WorkflowRunStatus.Completed || this == WorkflowRunStatus.Failed || this == WorkflowRunStatus.Cancelled

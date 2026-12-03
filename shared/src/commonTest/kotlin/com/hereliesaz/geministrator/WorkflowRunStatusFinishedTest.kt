package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkflowRunStatusFinishedTest {
    @Test
    fun onlyTerminalRunsAreFinished() {
        assertTrue(WorkflowRunStatus.Completed.isFinished())
        assertTrue(WorkflowRunStatus.Failed.isFinished())
        assertTrue(WorkflowRunStatus.Cancelled.isFinished())
        assertFalse(WorkflowRunStatus.Running.isFinished())
        assertFalse(WorkflowRunStatus.AwaitingHuman.isFinished())
    }
}

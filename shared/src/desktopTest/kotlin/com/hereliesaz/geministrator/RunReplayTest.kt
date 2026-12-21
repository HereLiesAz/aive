package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.TaskBecameReady
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.UiEventRecorded
import com.hereliesaz.geministrator.events.WorkflowCompleted
import com.hereliesaz.geministrator.workflow.ReplayRunState
import com.hereliesaz.geministrator.workflow.ReplayTaskState
import com.hereliesaz.geministrator.workflow.lastTick
import com.hereliesaz.geministrator.workflow.replayRunAt
import com.hereliesaz.geministrator.workflow.runActivity
import kotlin.test.Test
import kotlin.test.assertEquals

/** The replay crossing: the run at a tick from its journal, UI records not counting as ticks (needs the native core). */
class RunReplayTest {
    private val run = WorkflowRunId("r")
    private val a = TaskDefinitionId("a")
    private val journal = listOf(
        TaskBecameReady(run, a, 1),
        UiEventRecorded(run, seq = 0, tick = 1, kind = "card.shown", payloadJson = "{}", x = 1.0, y = 2.0, occurredAtEpochMillis = 2),
        TaskCompleted(run, a, 3),
        WorkflowCompleted(run, 4),
    )

    @Test
    fun theRunIsRebuiltAtAnyTick() {
        assertEquals(3, lastTick(journal))
        val mid = replayRunAt(journal, 1)
        assertEquals(ReplayTaskState.Ready, mid.tasks.single().status)
        assertEquals(1, mid.ui.size)
        assertEquals(ReplayRunState.Running, mid.run)
        val end = replayRunAt(journal, 99)
        assertEquals(ReplayTaskState.Completed, end.tasks.single().status)
        assertEquals(ReplayRunState.Completed, end.run)
        assertEquals(0, replayRunAt(journal, 0).ui.size)
    }

    @Test
    fun theHistogramCoversTheRunEvents() {
        assertEquals(3L, runActivity(journal, 3).sum())
    }
}

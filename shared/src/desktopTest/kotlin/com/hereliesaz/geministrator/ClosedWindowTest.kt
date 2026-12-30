package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowKeeperPause
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClosedWindowTest {
    private fun run(
        vararg steps: Pair<String, TaskRunStatus>,
        id: String = "r1",
        status: WorkflowRunStatus = WorkflowRunStatus.Running,
        paused: Boolean = false,
    ) = WorkflowRun(
        id = WorkflowRunId(id),
        projectId = ProjectId("p"),
        workflowDefinitionId = WorkflowDefinitionId("w"),
        objective = "Write the letter",
        status = status,
        taskRuns = steps.associate { (step, stepStatus) ->
            TaskDefinitionId(step) to TaskRun(id = TaskRunId("$id-$step"), taskDefinitionId = TaskDefinitionId(step), status = stepStatus, assignedRoleId = null)
        },
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 2L,
        keeperPause = if (paused) WorkflowKeeperPause(3L) else null,
    )

    private fun keeps(runs: List<WorkflowRun>? = emptyList(), tray: Boolean = true, remote: Boolean = false, agents: Boolean = false) =
        closingKeepsApp(traySupported = tray, remoteAccessOn = remote, agentServerOn = agents, unfinishedRuns = runs)

    @Test
    fun closingQuitsWhenNothingIsOnAndNothingWorks() {
        assertFalse(keeps())
        assertTrue(keeps(remote = true))
        assertTrue(keeps(agents = true))
        assertTrue(keeps(listOf(run("a" to TaskRunStatus.Running))))
    }

    @Test
    fun closingQuitsWithoutATrayOrBeforeTheRuntimeIsUp() {
        val working = listOf(run("a" to TaskRunStatus.Running))
        assertFalse(keeps(working, tray = false, remote = true, agents = true))
        assertFalse(keeps(runs = null, remote = true, agents = true))
    }

    @Test
    fun aSwarmThatOnlyWaitsForThePersonIsNotAtWork() {
        assertFalse(isAtWork(run("a" to TaskRunStatus.AwaitingApproval, status = WorkflowRunStatus.AwaitingHuman)))
        assertFalse(isAtWork(run("a" to TaskRunStatus.Ready, paused = true)))
        assertTrue(isAtWork(run("a" to TaskRunStatus.AwaitingApproval, "b" to TaskRunStatus.Running, status = WorkflowRunStatus.AwaitingHuman)))
        // Between two steps nothing is running for a moment, and the swarm still goes on.
        assertTrue(isAtWork(run("a" to TaskRunStatus.Completed, "b" to TaskRunStatus.Ready)))
    }

    @Test
    fun onlyWhatBeganToWaitAfterTheWindowClosedIsSaidAndOnce() {
        val before = run("a" to TaskRunStatus.AwaitingApproval, id = "before")
        val later = run("b" to TaskRunStatus.AwaitingApproval, id = "later")
        val news = ClosedWindowNews(closedWindowWaits(emptyList(), null, listOf(before)))
        assertNull(news.next(closedWindowWaits(emptyList(), null, listOf(before))))
        val now = closedWindowWaits(emptyList(), null, listOf(before, later))
        assertEquals(now.last(), news.next(now))
        assertNull(news.next(now))
    }

    @Test
    fun severalNewWaitsAreSaidOneAfterTheOtherWithAToolFirst() {
        val question = Any()
        val now = closedWindowWaits(listOf(question), null, listOf(run("a" to TaskRunStatus.AwaitingApproval)))
        val news = ClosedWindowNews(emptyList())
        assertEquals(
            listOf(ClosedWindowWait.Kind.Tool, ClosedWindowWait.Kind.Swarm, null),
            List(3) { news.next(now)?.kind },
        )
    }

    @Test
    fun aSecondGateOfTheSameSwarmIsNews() {
        val news = ClosedWindowNews(emptyList())
        val first = closedWindowWaits(emptyList(), null, listOf(run("a" to TaskRunStatus.AwaitingApproval, "b" to TaskRunStatus.Blocked)))
        val second = closedWindowWaits(emptyList(), null, listOf(run("a" to TaskRunStatus.Completed, "b" to TaskRunStatus.AwaitingApproval)))
        assertEquals(first.single(), news.next(first))
        assertEquals(second.single(), news.next(second))
    }
}

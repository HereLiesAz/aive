package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.SpendCapKind
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowKeeperPause
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.WorkflowSpendPause
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a swarm can do while nobody is there, and what of it Messages asks when it is not on show. */
class UnattendedRunsTest {
    private fun run(vararg statuses: TaskRunStatus, status: WorkflowRunStatus = WorkflowRunStatus.Running, id: String = "run") = WorkflowRun(
        id = WorkflowRunId(id),
        projectId = ProjectId("p"),
        workflowDefinitionId = WorkflowDefinitionId("hive"),
        objective = "Goal of $id",
        status = status,
        taskRuns = statuses.withIndex().associate { (index, taskStatus) ->
            val task = TaskDefinitionId("t$index")
            task to TaskRun(TaskRunId("$id-t$index"), task, taskStatus, assignedRoleId = null)
        },
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    private fun WorkflowRun.asking() = copy(taskRuns = taskRuns.mapValues { it.value.copy(keeperQuestion = "Which one?") })

    private fun WorkflowRun.shownAs() = LiveWorkflowPresentation(
        project = Project(ProjectId("p"), "p", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L),
        definition = WorkflowDefinition(
            id = workflowDefinitionId,
            name = "Hive",
            tasks = taskRuns.keys.map { TaskDefinition(id = it, name = "Step ${it.value}", objective = "Do it", roleId = null) },
        ),
        run = this,
        roles = emptyList(),
    )

    private val spendStop = WorkflowSpendPause(SpendCapKind.RunCost, "Cap", capUsd = 1.0, spentUsd = 1.0, taskSnapshots = emptyList(), pausedAtEpochMillis = 5L)

    @Test
    fun aSwarmGoesOnWhileAnyStepOfItCan() {
        assertTrue(run(TaskRunStatus.Running).goesOnUnattended())
        assertTrue(run(TaskRunStatus.AwaitingApproval, TaskRunStatus.Ready, status = WorkflowRunStatus.AwaitingHuman).goesOnUnattended())
        assertTrue(run(TaskRunStatus.Created).goesOnUnattended(), "the first pass has yet to look at it")
    }

    @Test
    fun aSwarmThatOnlyWaitsForAPersonDoesNotGoOn() {
        assertFalse(run(TaskRunStatus.AwaitingApproval, TaskRunStatus.Created, status = WorkflowRunStatus.AwaitingHuman).goesOnUnattended())
        assertFalse(run(TaskRunStatus.Running).asking().goesOnUnattended(), "its agent waits for an answer")
        assertFalse(run(TaskRunStatus.Running).copy(spendPause = spendStop).goesOnUnattended())
        assertFalse(run(TaskRunStatus.Completed, status = WorkflowRunStatus.Completed).goesOnUnattended())
    }

    @Test
    fun aPausedSwarmOnlyFinishesWhatIsUnderWay() {
        val pause = WorkflowKeeperPause(1L)
        assertTrue(run(TaskRunStatus.Running, TaskRunStatus.Ready).copy(keeperPause = pause).goesOnUnattended())
        assertFalse(run(TaskRunStatus.Completed, TaskRunStatus.Ready).copy(keeperPause = pause).goesOnUnattended())
    }

    @Test
    fun whatWaitsKeepsItsKeyUntilItIsAnotherQuestion() {
        val asking = run(TaskRunStatus.Running).asking()
        assertEquals(asking.waitsForPersonKeys(), asking.copy(updatedAtEpochMillis = 9L).waitsForPersonKeys())
        val another = asking.copy(taskRuns = asking.taskRuns.mapValues { it.value.copy(keeperQuestion = "And now?") })
        assertTrue(asking.waitsForPersonKeys().intersect(another.waitsForPersonKeys()).isEmpty())
        assertTrue(run(TaskRunStatus.Running).waitsForPersonKeys().isEmpty())
    }

    @Test
    fun aSessionStopsOnlyWhenNothingIsUnderWayAndNothingMoves() {
        val stall = UnattendedStall(limitMillis = 100L)
        val still = listOf(run(TaskRunStatus.Ready))
        assertFalse(stall.stalled(still, 0L))
        assertFalse(stall.stalled(still, 99L))
        assertTrue(stall.stalled(still, 100L))
        assertFalse(stall.stalled(listOf(run(TaskRunStatus.Running)), 1_000L), "a long step is not a stall")
        assertFalse(stall.stalled(listOf(run(TaskRunStatus.Running)), 9_000L))
        assertFalse(stall.stalled(still, 9_050L), "it moved")
        assertTrue(stall.stalled(still, 9_150L))
    }

    @Test
    fun aQuestionInTheBackgroundIsAskedByNameAndForItsOwnRun() {
        val front = run(TaskRunStatus.Running, id = "front").asking().shownAs()
        val back = run(TaskRunStatus.Running, id = "back").asking().shownAs()
        val asked = agentQuestionsOf(front, listOf(back))
        assertEquals(listOf("front" to null, "back" to "Goal of back"), asked.map { it.runId to it.swarm })
        assertFalse(waitsBesidesQuestions(back), "the question is a card of its own")
    }

    @Test
    fun anythingElseThatWaitsInTheBackgroundIsAnnounced() {
        assertTrue(waitsBesidesQuestions(run(TaskRunStatus.AwaitingApproval, status = WorkflowRunStatus.AwaitingHuman).shownAs()))
        assertTrue(waitsBesidesQuestions(run(TaskRunStatus.Escalated, status = WorkflowRunStatus.AwaitingHuman).shownAs()))
        assertTrue(waitsBesidesQuestions(run(TaskRunStatus.Blocked).copy(spendPause = spendStop).shownAs()))
        assertFalse(waitsBesidesQuestions(run(TaskRunStatus.Running).shownAs()))
        assertFalse(waitsBesidesQuestions(run(TaskRunStatus.Escalated, status = WorkflowRunStatus.Failed).shownAs()), "it has ended")
    }
}

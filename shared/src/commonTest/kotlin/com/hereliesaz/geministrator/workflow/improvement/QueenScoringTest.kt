package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.RetryScheduled
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskRerunRequested
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowFailed
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QueenScoringTest {
    private val runId = WorkflowRunId("run-1")
    private val write = TaskDefinitionId("write")
    private val test = TaskDefinitionId("test")
    private val definition = WorkflowDefinition(
        id = WorkflowDefinitionId("workflow-1"),
        name = "scored",
        tasks = listOf(
            TaskDefinition(write, "Write", "Write it", RoleDefinitionId("writer")),
            TaskDefinition(
                test, "Test", "Test it", RoleDefinitionId("tester"),
                dependsOn = setOf(write), executor = TaskExecutor.TestRunner(),
            ),
        ),
    )

    private fun run(status: WorkflowRunStatus, id: WorkflowRunId = runId) = WorkflowRun(
        id = id, projectId = ProjectId("project-1"), workflowDefinitionId = definition.id, objective = "o",
        status = status, taskRuns = emptyMap(), createdAtEpochMillis = 1, updatedAtEpochMillis = 1,
    )

    private val plan = planScoreEntry(PlanDecisionScore.StartedAsWritten, 2, runId.value, 1)

    private suspend fun QueenScoreStore.score(status: WorkflowRunStatus, events: List<WorkflowEvent>, id: WorkflowRunId = runId) =
        append { runScores(definition, run(status, id), events, it, 100) }

    private suspend fun planned() = InMemoryQueenScoreStore().also { store -> store.append { QueenScoreBatch(listOf(plan)) } }

    @Test
    fun aFinishedStepIsWorthNothingUntilATestConfirmsIt() = runBlocking<Unit> {
        val ledger = planned()
        val first = ledger.score(WorkflowRunStatus.Running, listOf(TaskCompleted(runId, write, 2)))
        assertEquals(listOf("step finished, not checked (step write given to writer)"), first.map { it.reason })
        assertEquals(0, first.single().points)

        val events = listOf(TaskCompleted(runId, write, 2), TaskCompleted(runId, test, 3))
        val second = ledger.score(WorkflowRunStatus.Completed, events)
        assertEquals(
            listOf("pass:run-1:test:1", "confirmed:run-1:write:1", "run:run-1"),
            second.map { it.key },
        )
        // Scoring the same run again adds nothing.
        assertEquals(emptyList(), ledger.score(WorkflowRunStatus.Completed, events))
        assertEquals(12, ledger.overallBreakdown().totalPoints)
        // The app's side: a success counts only where a test said so, and a step confirmed later counts once.
        assertEquals(listOf("role:tester", "role:writer"), ledger.state().standingOutcomes().records.map { it.choiceKey })
    }

    @Test
    fun aHabitAndAProcedureAreScoredByTheirOwnStepsAndTakenBackWhenAStepIsRunAgain() = runBlocking<Unit> {
        val one = TaskDefinitionId("h1")
        val gate = TaskDefinitionId("h2-approval")
        val two = TaskDefinitionId("h2")
        val sequence = definition.copy(tasks = listOf(
            TaskDefinition(one, "Habit step 1 of 2: github-action:ci.yml", "Check", null, executor = TaskExecutor.GitHubAction("ci.yml")),
            TaskDefinition(gate, "Approve: Habit step 2 of 2: deployment:staging", "Ask", null, dependsOn = setOf(one), executor = TaskExecutor.HumanApproval()),
            TaskDefinition(two, "Habit step 2 of 2: deployment:staging", "Deploy", null, dependsOn = setOf(gate), executor = TaskExecutor.GitHubAction("deploy.yml")),
        ))
        val store = InMemoryQueenScoreStore()
        val procedure = "procedure:github-action:ci.yml>deployment:staging"
        val done = listOf(TaskCompleted(runId, one, 2), TaskCompleted(runId, gate, 3), TaskCompleted(runId, two, 4))
        repeat(2) { store.append { runScores(sequence, run(WorkflowRunStatus.Completed), done, it, 100) } }
        fun whole(state: QueenScoreState) = state.standingOutcomes(ChoicePart.Whole)
        for (key in listOf("habit:github-action:ci.yml", "habit:deployment:staging", procedure)) {
            assertEquals(1, whole(store.state()).count(key), key)
        }
        // A Source is not judged by them, and they name none.
        assertEquals(0, store.state().standingOutcomes().count(procedure))

        val again = WorkflowRunId("run-2")
        store.append {
            runScores(sequence, run(WorkflowRunStatus.Running, again),
                listOf(TaskRerunRequested(again, one, runId, listOf(one, gate, two), occurredAtEpochMillis = 5)), it, 100)
        }
        assertEquals(0, whole(store.state()).count("habit:github-action:ci.yml"))
        assertEquals(0, whole(store.state()).count(procedure))
        assertEquals(1, whole(store.state()).count("habit:deployment:staging"), "the other step's own result stands")
    }

    @Test
    fun aRetryCountsAndAProvidersFaultDoesNot() = runBlocking<Unit> {
        val ledger = planned()
        val added = ledger.score(
            WorkflowRunStatus.Failed,
            listOf(
                RetryScheduled(runId, write, 2, "offline", 2, providerFault = true),
                RetryScheduled(runId, write, 3, "bad output", 3),
                TaskFailed(runId, write, "bad output", 4),
            ),
        )
        assertEquals(listOf(0, -1, -2, -6), added.map { it.points })
    }

    @Test
    fun aRunAProvidersFailureEndedIsNotScoredAgainstHer() = runBlocking<Unit> {
        val ledger = planned()
        val added = ledger.score(
            WorkflowRunStatus.Failed,
            listOf(TaskFailed(runId, write, "429", 2, providerFault = true), WorkflowFailed(runId, "429", 2)),
        )
        assertEquals(listOf(0, 0), added.map { it.points })
        assertEquals(null, added.last().finished)
        assertEquals(emptyList(), ledger.state().choices)
    }

    @Test
    fun aRejectedEscalationOverAProvidersFailureIsStillTheProviders() = runBlocking<Unit> {
        val added = planned().score(
            WorkflowRunStatus.Failed,
            listOf(
                TaskEscalated(runId, write, "429", occurredAtEpochMillis = 2, providerFault = true),
                TaskFailed(runId, write, "Escalation rejected", 3),
                WorkflowFailed(runId, "Escalation rejected", 3),
            ),
        )
        assertEquals(listOf(0, 0), added.map { it.points })
    }

    @Test
    fun aReassignedStepIsRescuedWorkNotCleanWork() = runBlocking<Unit> {
        val ledger = planned()
        val added = ledger.score(
            WorkflowRunStatus.Running,
            listOf(
                TaskEscalated(runId, test, "bad", RoleDefinitionId("other"), 2),
                TaskCompleted(runId, test, 3),
            ),
        )
        assertEquals(listOf(-1, ScoreValues().stepPass(1)), added.map { it.points })
    }

    @Test
    fun aCorrectionNamesALineAddedInTheSameReading() = runBlocking<Unit> {
        val added = planned().score(
            WorkflowRunStatus.Running,
            listOf(TaskCompleted(runId, test, 2), RetryScheduled(runId, test, 2, "again", 3)),
        )
        val pass = added.single { it.key == "pass:run-1:test:1" }
        assertEquals(pass.id, added.single { it.key == "wrong:run-1:test:1" }.correctsId)
    }

    @Test
    fun aRerunOfAPassedStepAppendsACorrectionAndRewritesNothing() = runBlocking<Unit> {
        val ledger = planned()
        val events = listOf(TaskCompleted(runId, write, 2), TaskCompleted(runId, test, 3))
        ledger.score(WorkflowRunStatus.Completed, events)
        val before = ledger.state().scores

        val again = WorkflowRunId("run-2")
        ledger.score(
            WorkflowRunStatus.Running,
            listOf(TaskRerunRequested(again, write, runId, listOf(write, test), occurredAtEpochMillis = 5)),
            again,
        )
        val after = ledger.state().scores
        assertEquals(before, after.take(before.size))
        val correction = after.drop(before.size).single()
        assertEquals(-2, correction.points)
        assertEquals(runId.value, correction.runId)
        assertEquals(before.single { it.key == "pass:run-1:write:1" }.id, correction.correctsId)
        // The app's side forgets nothing and stops counting the success it had for that step.
        assertEquals(4, ledger.state().choices.size)
        assertEquals(listOf("role:tester"), ledger.state().standingOutcomes().records.map { it.choiceKey })
    }

    @Test
    fun aPoorVerdictTurnsTheRunsSuccessesIntoFailuresForTheApp() = runBlocking<Unit> {
        val ledger = planned()
        ledger.score(WorkflowRunStatus.Completed, listOf(TaskCompleted(runId, write, 2), TaskCompleted(runId, test, 3)))
        assertEquals(2, ledger.state().standingOutcomes().records.size)
        ledger.append { verdictScoreBatch(it, runId.value, approved = false, atEpochMillis = 200) }
        assertEquals(listOf(false, false), ledger.state().standingOutcomes().records.map { it.succeeded })
        ledger.append { verdictScoreBatch(it, runId.value, approved = true, atEpochMillis = 201) }
        assertEquals(listOf(true, true), ledger.state().standingOutcomes().records.map { it.succeeded })
        assertEquals(3, ledger.state().choices.size)
    }

    @Test
    fun theQueenIsToldThatAGoodResultWasReversed() = runBlocking<Unit> {
        val ledger = planned()
        ledger.score(WorkflowRunStatus.Completed, listOf(TaskCompleted(runId, test, 2)))
        ledger.append { verdictScoreBatch(it, runId.value, approved = false, atEpochMillis = 200) }
        assertEquals(setOf(runId.value), ledger.state().runsJudgedPoor())
        assertTrue("since judged it poor" in planningBreakdown(ledger.state().scores).single())
        ledger.append { verdictScoreBatch(it, runId.value, approved = true, atEpochMillis = 201) }
        assertEquals(emptySet(), ledger.state().runsJudgedPoor())
        assertTrue("since judged it poor" !in planningBreakdown(ledger.state().scores).single())
    }

    @Test
    fun aRunHerPlanDidNotMakeIsRecordedForTheAppOnly() = runBlocking<Unit> {
        val ledger = InMemoryQueenScoreStore()
        val added = ledger.score(WorkflowRunStatus.Completed, listOf(TaskCompleted(runId, test, 2)))
        assertEquals(emptyList(), added)
        assertEquals(listOf("role:tester"), ledger.state().choices.map { it.choiceKey })
    }

    @Test
    fun theBreakdownGivesEachRunItsTotalAndItsChoices() {
        val declined = planScoreEntry(PlanDecisionScore.Declined, 3, declinedPlanRunId("x", 0), 0)
        val taken = suggestionScoreEntry("p1", runId.value, "Rest", "run", taken = true, atEpochMillis = 2)
        val breakdown = planningBreakdown(listOf(declined, plan, taken))
        assertEquals(2, breakdown.size)
        assertTrue(breakdown[0].startsWith("a plan that never ran, total -2:"), breakdown[0])
        assertTrue(breakdown[1].startsWith("run run-1, total +4:"), breakdown[1])
        assertTrue("Rest on run" in breakdown[1], breakdown[1])
    }

    @Test
    fun cleanWorkOutscoresRescuedWork() = runBlocking<Unit> {
        suspend fun step(vararg events: WorkflowEvent): Int =
            planned().score(WorkflowRunStatus.Running, events.toList()).sumOf { it.points }

        assertEquals(2, step(TaskCompleted(runId, test, 2)))
        assertEquals(
            0,
            step(RetryScheduled(runId, test, 2, "no", 2), RetryScheduled(runId, test, 3, "no", 3), TaskCompleted(runId, test, 4)),
        )
        assertEquals(-3, step(RetryScheduled(runId, test, 2, "no", 2), TaskFailed(runId, test, "no", 3)))
        assertEquals(5, ScoreValues().runEnd(completed = true, retries = 0))
        assertEquals(3, ScoreValues().runEnd(completed = true, retries = 2))
        assertEquals(2, ScoreValues()[ScoreValue.PleaHeld])
        assertEquals(-2, ScoreValues()[ScoreValue.PleaFailed])
    }

    @Test
    fun theKeepersVerdictCanBeChangedAndALaterReadingKeepsIt() = runBlocking<Unit> {
        val ledger = planned()
        val events = listOf(TaskCompleted(runId, test, 2))
        ledger.score(WorkflowRunStatus.Completed, events)
        suspend fun judge(approved: Boolean, at: Long) = ledger.append { verdictScoreBatch(it, runId.value, approved, at) }

        val first = judge(approved = true, at = 200).single()
        assertEquals(4, first.points)
        assertEquals(ScoreSignalSource.KeeperVerdict, first.signal)
        assertEquals(emptyList(), judge(approved = true, at = 201))
        val changed = judge(approved = false, at = 202).single()
        assertEquals(-8, changed.points)
        assertEquals(first.id, changed.correctsId)
        assertEquals(8, judge(approved = true, at = 203).single().points)
        assertEquals(true, ledger.state().verdictOn(runId.value))
        // The run's own line neither counts the verdict nor takes it back.
        assertEquals(emptyList(), ledger.score(WorkflowRunStatus.Completed, events))
        assertEquals(14, ledger.overallBreakdown().totalPoints)
    }

    @Test
    fun aRunSheDidNotPlanTakesAVerdictWorthNothingToHer() = runBlocking<Unit> {
        val ledger = InMemoryQueenScoreStore()
        val given = ledger.append { verdictScoreBatch(it, runId.value, approved = false, atEpochMillis = 1) }
        assertEquals(0, given.single().points)
        assertEquals(false, ledger.state().verdictOn(runId.value))
        assertEquals(emptyList(), planningBreakdown(ledger.state().scores))
    }

    @Test
    fun aFinishNothingCheckedCountsOnlyAsTheVerdictSays() = runBlocking<Unit> {
        val ledger = InMemoryQueenScoreStore()
        val events = listOf(TaskCompleted(runId, write, 2))
        repeat(2) { ledger.score(WorkflowRunStatus.Completed, events) }
        suspend fun counted() = ledger.state().standingOutcomes().records.map { it.succeeded }
        assertEquals(emptyList(), counted())
        ledger.append { verdictScoreBatch(it, runId.value, approved = true, atEpochMillis = 200) }
        assertEquals(listOf(true), counted())
        ledger.append { verdictScoreBatch(it, runId.value, approved = false, atEpochMillis = 201) }
        assertEquals(listOf(false), counted())

        // Run again, the step's first finish no longer stands, whatever the verdict.
        val again = WorkflowRunId("run-2")
        ledger.score(
            WorkflowRunStatus.Running,
            listOf(TaskRerunRequested(again, write, runId, listOf(write), occurredAtEpochMillis = 5)),
            again,
        )
        assertEquals(emptyList(), counted())
    }

    @Test
    fun eachTakeoverSheAllowedIsItsOwnScoreAndCorrectsNoOther() = runBlocking<Unit> {
        fun takeover(role: String, seat: Int) = com.hereliesaz.geministrator.domain.RoleTakeover(
            RoleDefinitionId(role), com.hereliesaz.geministrator.domain.TakeoverApprover.Queen, "p", 1, seat = seat,
        )
        val store = planned()
        val ended = run(WorkflowRunStatus.Completed).copy(takeovers = listOf(takeover("writer", 0), takeover("tester", 1)))
        suspend fun read() = store.append { runScores(definition, ended, emptyList(), it, 100) }
        read()
        read()
        val pleas = store.state().scores.filter { it.area == ScoreArea.AntagonistPlea }
        assertEquals(listOf("writer", "tester"), pleas.map { it.choiceRef })
        assertTrue(pleas.none { it.signal == ScoreSignalSource.Correction })
    }
}

package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.WorkflowCreated
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.HabitStepReplay
import com.hereliesaz.geministrator.memory.procedural.HabitStrength
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** An event with no run to join starts a run of its own: one habit's step, behind the gates every added habit has. */
class HabitLaunchingTest {
    private val run = WorkflowRunId("run-1")
    private val address = "sha256:" + "a".repeat(64)
    private val operation = ActionHabits.operationOf(address)
    private val ref = "proc:$operation@1"

    private fun habit(op: String, kind: String) = FormedHabit(
        executorKind = kind, operation = op, uses = 3, completedUses = 3, failedUses = 0,
        verifiedUses = 3, rejectedUses = 0, slots = emptyList(), firstUsedAtEpochMillis = 1L,
        lastUsedAtEpochMillis = 2L, strength = HabitStrength.Low,
    )

    private fun launching(
        habits: List<FormedHabit>,
        needsApproval: Boolean?,
    ): HabitLaunching {
        val ledger = HabitReplayLedger({ null }, {})
        return HabitLaunching(
            composition = WorkflowCompositionService(InMemoryWorkflowPersistence()),
            propose = { _, r, prefix -> HabitStepReplay.planFor(habits, r, ledger.state.value, prefix) },
            needsApproval = { needsApproval },
        )
    }

    private val id = WorkflowDefinitionId("workflow-habit")

    @Test
    fun aMacroThatOnlyReadsStartsAsOneStepWithNoApprovalTask(): Unit = runBlocking {
        val plan = launching(listOf(habit(operation, "McpAction")), needsApproval = false)
            .plan(HabitLaunch(run, "event:WorkflowCreated", ref, 1L), id)
        val ready = assertIs<HabitLaunching.Plan.Ready>(plan)
        val step = ready.definition.tasks.single()
        assertEquals(TaskExecutor.ExternalService(ActionHabits.SERVICE, address), step.executor)
        assertTrue(step.id.value.startsWith(EventHabitCues.HABIT_TASK_PREFIX))
        assertEquals(operation, ready.operation)
        assertTrue(step.dependsOn.isEmpty())
    }

    @Test
    fun aMacroWhoseUsesWereGatedWaitsForAPersonFirst(): Unit = runBlocking {
        for (needs in listOf(true, null)) {
            val plan = launching(listOf(habit(operation, "McpAction")), needsApproval = needs)
                .plan(HabitLaunch(run, "event:WorkflowCreated", ref, 1L), id)
            val ready = assertIs<HabitLaunching.Plan.Ready>(plan)
            assertEquals(2, ready.definition.tasks.size)
            val gate = ready.definition.tasks.single { it.executor is TaskExecutor.HumanApproval }
            assertEquals(setOf(gate.id), ready.definition.tasks.single { it.executor !is TaskExecutor.HumanApproval }.dependsOn)
        }
    }

    @Test
    fun anExecutorHabitThatIsNotAnActionAlwaysAsksFirst(): Unit = runBlocking {
        val op = "github-action:ci.yml"
        val plan = launching(listOf(habit(op, "GitHubAction")), needsApproval = false)
            .plan(HabitLaunch(run, "event:WorkflowCreated", "proc:$op@1", 1L), id)
        assertEquals(2, assertIs<HabitLaunching.Plan.Ready>(plan).definition.tasks.size)
    }

    @Test
    fun aHabitThatCannotBeProposedIsRefusedWithItsReason(): Unit = runBlocking {
        val plan = launching(emptyList(), needsApproval = false).plan(HabitLaunch(run, "event:WorkflowCreated", ref, 1L), id)
        assertTrue(assertIs<HabitLaunching.Plan.Refused>(plan).reason.isNotBlank())
    }

    @Test
    fun anEventThatNamesNoTaskIsALaunchAndOnlyOnceAndATaskItAddedCuesNothing(): Unit = runBlocking {
        val seen = mutableListOf<WorkflowEvent>()
        val cues = EventHabitCues(read = { { event -> seen += event; listOf(ref) } })
        val created = WorkflowCreated(run, objective = "CI report: flaky test", occurredAtEpochMillis = 7L)
        cues.onEvent(created)
        cues.onEvent(created)
        assertTrue(cues.take().isEmpty())
        val launch = cues.takeLaunches().single()
        assertEquals(HabitLaunch(run, "event:WorkflowCreated", ref, 7L), launch)
        assertTrue(cues.takeLaunches().isEmpty())
        // It can wait for the run on screen to finish, and is kept until then.
        cues.requeueLaunch(launch)
        assertEquals(listOf(launch), cues.takeLaunches())
        // A task a habit added is not a source of cues, so a macro's own events never call up another macro.
        val before = seen.size
        cues.onEvent(TaskCompleted(run, TaskDefinitionId("habit-launch-x-1"), 9L))
        assertEquals(before, seen.size)
        assertTrue(cues.take().isEmpty() && cues.takeLaunches().isEmpty())
    }

    @Test
    fun aChoiceWhoseRunFinishedBecomesALaunch(): Unit = runBlocking {
        val cues = EventHabitCues(read = { { _ -> listOf(ref) } })
        cues.onEvent(TaskCompleted(run, TaskDefinitionId("build"), 3L))
        val choice = cues.take().single()
        cues.launchInstead(choice, 11L)
        assertEquals(HabitLaunch(run, "event:TaskCompleted", ref, 11L), cues.takeLaunches().single())
    }
}

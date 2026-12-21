package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.CONTEXT_PROVENANCE_METADATA_KEY
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.PolicyDecisionRecorded
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowEventSink
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.HabitStepReplay
import com.hereliesaz.geministrator.memory.procedural.HabitStrength
import com.hereliesaz.geministrator.memory.procedural.ReplayInputs
import com.hereliesaz.geministrator.memory.procedural.ReplaySourceRun
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * An agent's `/habit <ref>` line acts on the live run: an approved executor habit adds its step behind its own
 * human-approval task, after the task that chose it; anything else changes nothing and the story says why.
 */
class HabitLiveFiringTest {
    private val op = "github-action:ci.yml"
    private val ref = "proc:$op@1"
    private val writer = RoleDefinition(RoleDefinitionId("writer"), "Writer", "Writes", "Write text.")
    private val project = Project(ProjectId("p"), "P", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
    private val choosing = TaskDefinitionId("write")
    private val later = TaskDefinitionId("later")

    private class Events : WorkflowEventSink {
        val seen = mutableListOf<WorkflowEvent>()
        override suspend fun append(event: WorkflowEvent) { seen += event }
        val codes: List<String> get() = seen.filterIsInstance<PolicyDecisionRecorded>().map { it.code }
    }

    private fun habit(verified: Int = 3) = FormedHabit(
        executorKind = "GitHubAction", operation = op, uses = verified, completedUses = verified, failedUses = 0,
        verifiedUses = verified, rejectedUses = 0, slots = emptyList(), firstUsedAtEpochMillis = 1L,
        lastUsedAtEpochMillis = 2L, strength = HabitStrength.Low,
    )

    private fun ledger(approved: Boolean = false): HabitReplayLedger {
        val ledger = HabitReplayLedger({ null }, {})
        if (approved) ledger.approveContinuedUse(op)
        return ledger
    }

    private fun definition() = WorkflowDefinition(
        id = WorkflowDefinitionId("w"), name = "w",
        tasks = listOf(
            TaskDefinition(
                id = choosing, name = "Write", objective = "Say hello", roleId = writer.id,
                executor = TaskExecutor.RoleAgent(writer.id),
            ),
            TaskDefinition(
                id = later, name = "Later", objective = "Say goodbye", roleId = writer.id,
                executor = TaskExecutor.RoleAgent(writer.id), dependsOn = setOf(choosing),
            ),
        ),
    )

    private fun run(
        text: String,
        status: TaskRunStatus = TaskRunStatus.Completed,
        runStatus: WorkflowRunStatus = WorkflowRunStatus.Running,
        provenance: ContextProvenance = ContextProvenance.AgentArtifact,
    ): WorkflowRun {
        // The runtime labels what a task produced; an unlabelled artifact counts as unknown, which is untrusted.
        val out = ArtifactRef(
            ArtifactId("o"), ArtifactKind.Research, TaskRunId("tw"), "out", textContent = text,
            metadata = mapOf(CONTEXT_PROVENANCE_METADATA_KEY to provenance.name), createdAtEpochMillis = 1L,
        )
        return WorkflowRun(
            id = WorkflowRunId("run"), projectId = project.id, workflowDefinitionId = WorkflowDefinitionId("w"),
            objective = "o", status = runStatus,
            taskRuns = mapOf(
                choosing to TaskRun(TaskRunId("tw"), choosing, status, assignedRoleId = writer.id, artifacts = listOf(out)),
                // Its only dependency (the choosing task) is complete, so a real run has already released it; a Blocked follower
                // here would be an impossible state, and the refresh rightly turns it Ready.
                later to TaskRun(TaskRunId("tl"), later, TaskRunStatus.Ready, assignedRoleId = writer.id),
            ),
            createdAtEpochMillis = 1L, updatedAtEpochMillis = 50L, roleSnapshot = listOf(writer),
        )
    }

    private fun firing(events: Events, state: HabitReplayLedger, habits: List<FormedHabit> = listOf(habit())) = HabitLiveFiring(
        events = events,
        composition = WorkflowCompositionService(InMemoryWorkflowPersistence()),
        propose = { r, prefix -> HabitStepReplay.planFor(habits, r, state.state.value, prefix) },
    )

    /** The app's observers ([NativeWorkflowHabitObservers], Rust) read [run]; a reference is proposable when [HabitStepReplay.planFor] proposes it. */
    private suspend fun observeNatively(
        observers: NativeWorkflowHabitObservers,
        state: HabitReplayLedger,
        definition: WorkflowDefinition,
        run: WorkflowRun,
    ) {
        val saved = com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.habitRefProposer
        com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.habitRefProposer = { r, prefix ->
            HabitStepReplay.planFor(listOf(habit()), r, state.state.value, prefix)
        }
        try {
            observers.observe(project, definition, run)
        } finally {
            com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.habitRefProposer = saved
        }
    }

    private suspend fun choices(state: HabitReplayLedger, text: String, events: Events = Events(), run: WorkflowRun = run(text)): List<HabitChoice> {
        NativeCore.require()
        val observers = NativeWorkflowHabitObservers({ state }, { true }, events)
        observeNatively(observers, state, definition(), run)
        return observers.takeChoices()
    }

    private class Result(var definition: WorkflowDefinition, var run: WorkflowRun, var fired: Boolean = false)

    private suspend fun fire(f: HabitLiveFiring, choice: HabitChoice, into: Result): Boolean {
        into.fired = f.fire(choice, into.definition, into.run, 100L) { d, r -> into.definition = d; into.run = r }
        return into.fired
    }

    @Test
    fun aChoiceBeforeContinuedUseIsApprovedAddsAnApprovalGatedStepAfterTheChoosingTaskAndChangesNothingElse(): Unit = runBlocking {
        val state = ledger()
        val events = Events()
        val choice = choices(state, "Hello.\n/habit $ref\n", events).single()
        val into = Result(definition(), run("Hello.\n/habit $ref\n"))
        val before = into.run.taskRuns.getValue(choosing)

        assertTrue(fire(firing(events, state), choice, into))

        val step = into.definition.tasks.single { it.name == "Habit: $op" }
        val gate = into.definition.tasks.single { it.id == step.dependsOn.single() }
        assertIs<TaskExecutor.HumanApproval>(gate.executor)
        assertEquals(setOf(choosing), gate.dependsOn, "it starts only once the choosing task is done")
        assertIs<TaskExecutor.GitHubAction>(step.executor)
        // The task that chose it, and the rest of the run, are as they were.
        assertEquals(before, into.run.taskRuns.getValue(choosing))
        assertEquals(TaskRunStatus.Ready, into.run.taskRuns.getValue(later).status)
        assertEquals(definition().tasks, into.definition.tasks.take(2))
        // The gate is released (its dependency is complete) and waits for a person; the step waits behind it.
        assertTrue(into.run.taskRuns.getValue(gate.id).status in setOf(TaskRunStatus.Ready, TaskRunStatus.AwaitingApproval))
        assertEquals(TaskRunStatus.Blocked, into.run.taskRuns.getValue(step.id).status)
        assertEquals(into.definition, into.run.definitionSnapshot)
        assertEquals(listOf("habit-invoked", "habit-fired"), events.codes)
    }

    @Test
    fun anEffectHabitAsksEveryTimeUntilApprovedThenStopsAndRevokingReturnsToAsking(): Unit = runBlocking {
        val state = ledger()
        // The composition service asks the app's replay ledger whether continued use is approved.
        com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.replayLedger = state
        try {
            asksUntilApproved(state)
        } finally {
            com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.replayLedger = null
        }
    }

    private suspend fun asksUntilApproved(state: HabitReplayLedger) {
        val text = "x\n/habit $ref\n"
        suspend fun fireOnce(): Result {
            val events = Events()
            val choice = choices(state, text, events).single()
            val into = Result(definition(), run(text))
            assertTrue(fire(firing(events, state), choice, into))
            return into
        }
        fun gateOf(into: Result) = into.definition.tasks.singleOrNull { it.name == "Approve: Habit: $op" }

        // Not yet approved: asked, and asked again the next time.
        val first = fireOnce()
        assertTrue(gateOf(first) != null)
        assertTrue(gateOf(fireOnce()) != null)
        assertFalse(state.isContinuedUseApproved(op))

        // The keeper completes the approval task: that approves the habit's continued use.
        val gate = gateOf(first)!!
        val done = first.run.copy(
            taskRuns = first.run.taskRuns + (gate.id to first.run.taskRuns.getValue(gate.id).copy(status = TaskRunStatus.Completed)),
        )
        observeNatively(NativeWorkflowHabitObservers({ state }, { true }, Events()), state, first.definition, done)
        assertTrue(state.isContinuedUseApproved(op))

        // Later reruns are added without a fresh approval task.
        val later = fireOnce()
        assertEquals(null, gateOf(later))
        val step = later.definition.tasks.single { it.name == "Habit: $op" }
        assertEquals(setOf(choosing), step.dependsOn)
        assertIs<TaskExecutor.GitHubAction>(step.executor)

        // Revoked: back to asking each time. Nothing is deleted.
        state.revokeContinuedUse(op)
        assertTrue(gateOf(fireOnce()) != null)
    }

    @Test
    fun aRepeatForTheSameTaskIsIgnoredWithAStoryLine(): Unit = runBlocking {
        val state = ledger()
        val events = Events()
        val choice = choices(state, "x\n/habit $ref\n").single()
        val into = Result(definition(), run("x\n/habit $ref\n"))
        val f = firing(events, state)
        assertTrue(fire(f, choice, into))
        val tasksAfterFirst = into.definition.tasks
        assertFalse(fire(f, choice, into))
        assertEquals(tasksAfterFirst, into.definition.tasks)
        assertEquals(listOf("habit-fired", "habit-ignored"), events.codes)
    }

    @Test
    fun anUnapprovedOrUnknownOrUntrustedChoiceNeverReachesTheRun(): Unit = runBlocking {
        assertTrue(choices(ledger(), "x\n/habit proc:deployment:production@1\n").isEmpty())
        val external = run("x\n/habit $ref\n", provenance = ContextProvenance.ExternalContent)
        val events = Events()
        assertTrue(choices(ledger(), "x\n/habit $ref\n", events, external).isEmpty())
        assertEquals(listOf("habit-ref-ignored"), events.codes)
    }

    @Test
    fun aHabitTheCatalogueNoLongerOffersIsIgnored(): Unit = runBlocking {
        val state = ledger()
        val choice = choices(state, "x\n/habit $ref\n").single()
        val events = Events()
        val into = Result(definition(), run("x"))
        assertFalse(fire(firing(events, state, habits = listOf(habit(verified = 1))), choice, into))
        assertEquals(listOf("habit-ignored"), events.codes)
    }

    @Test
    fun aFinishedRunTakesNothingAndSaysSo(): Unit = runBlocking {
        val state = ledger()
        val choice = choices(state, "x\n/habit $ref\n").single()
        val events = Events()
        val into = Result(definition(), run("x", runStatus = WorkflowRunStatus.Completed))
        assertFalse(fire(firing(events, state), choice, into))
        assertEquals(definition().tasks, into.definition.tasks)
        assertEquals(listOf("habit-not-eligible"), events.codes)
    }

    @Test
    fun aTextHabitChoiceIsNeverAppliedBecauseTheTaskHadAlreadyFinished(): Unit = runBlocking {
        val criteria = listOf("Keep it under 40 words")
        val tail = "- all checks passed and the team approved the rollout plan for this release."
        var stored: String? = null
        val ledger = HabitReplayLedger({ stored }, { stored = it })
        listOf("Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7").forEachIndexed { i, n ->
            ledger.recordSource(
                ReplaySourceRun(
                    "w$i", "t$i", 1, "writer", ReplayInputs("Write the status update for $n", criteria),
                    "Research", "Status update for $n $tail", 100, 40, i.toLong(),
                ),
            )
        }
        val habit = ledger.state.value.habits.single()
        val events = Events()
        NativeCore.require()
        val observers = NativeWorkflowHabitObservers({ ledger }, { true }, events)
        val started = run("Hello.\n/habit ${habit.ref}\n")
        observeNatively(observers, ledger, definition(), started)
        assertTrue(observers.takeChoices().isEmpty())
        assertEquals(listOf("habit-invoked", "habit-not-eligible"), events.codes)
    }

    // ---- a habit made of an agent's own tool call (an action habit) -----------------------------------------------------

    private val actionOp = com.hereliesaz.geministrator.memory.procedural.ActionHabits.operationOf("sha256:" + "a".repeat(64))
    private val actionRef = "proc:$actionOp@1"

    private fun actionHabit(sinceDecline: Int = 3) = FormedHabit(
        executorKind = com.hereliesaz.geministrator.memory.procedural.ActionHabits.EXECUTOR_KIND, operation = actionOp,
        uses = sinceDecline, completedUses = sinceDecline, failedUses = 0, verifiedUses = 0, rejectedUses = 0, slots = emptyList(),
        firstUsedAtEpochMillis = 1L, lastUsedAtEpochMillis = 2L, strength = HabitStrength.Low, usesSinceDecline = sinceDecline,
    )

    private suspend fun fireAction(state: HabitReplayLedger, needsApproval: Boolean?, habit: FormedHabit = actionHabit()): Result {
        val events = Events()
        val firing = HabitLiveFiring(
            events = events,
            composition = WorkflowCompositionService(InMemoryWorkflowPersistence()),
            propose = { r, prefix -> HabitStepReplay.planFor(listOf(habit), r, state.state.value, prefix) },
            needsApproval = { needsApproval },
        )
        val into = Result(definition(), run("done"))
        val choice = HabitChoice(WorkflowRunId("run"), choosing, "event:TaskCompleted", actionRef)
        fire(firing, choice, into)
        return into
    }

    @Test
    fun anActionHabitWhoseEveryUseRanUngatedIsAddedWithNoApprovalTask(): Unit = runBlocking {
        val into = fireAction(ledger(), needsApproval = false)
        assertTrue(into.fired)
        val step = into.definition.tasks.single { it.name == "Habit: $actionOp" }
        assertEquals(setOf(choosing), step.dependsOn)
        assertEquals(
            com.hereliesaz.geministrator.memory.procedural.ActionHabits.executorOf("sha256:" + "a".repeat(64)), step.executor,
        )
        assertTrue(into.definition.tasks.none { it.name.startsWith("Approve:") })
    }

    @Test
    fun anActionHabitWhoseOriginalNeededApprovalAsksUntilTheKeeperApprovesItsContinuedUse(): Unit = runBlocking {
        val state = ledger()
        com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.replayLedger = state
        try {
            val asked = fireAction(state, needsApproval = true)
            assertTrue(asked.definition.tasks.any { it.name == "Approve: Habit: $actionOp" })
            assertTrue(fireAction(state, needsApproval = true).definition.tasks.any { it.name == "Approve: Habit: $actionOp" })
            state.approveContinuedUse(actionOp)
            val after = fireAction(state, needsApproval = true)
            assertTrue(after.definition.tasks.none { it.name.startsWith("Approve:") })
            assertTrue(after.definition.tasks.any { it.name == "Habit: $actionOp" })
        } finally {
            com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.replayLedger = null
        }
    }

    @Test
    fun anActionHabitDeclinedBackBelowThreeUsesIsNotAddedAtAll(): Unit = runBlocking {
        val into = fireAction(ledger(), needsApproval = false, habit = actionHabit(sinceDecline = 2))
        assertFalse(into.fired)
        assertTrue(into.definition.tasks.none { it.name == "Habit: $actionOp" })
    }
}

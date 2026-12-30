package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.chat.ChatPostStep
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.WorkflowCreated
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.procedural.ActionHabitUse
import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.HabitSequences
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
        // With no decline every completed use counts; an agent's own calls are eligible on these, not on verified ones.
        usesSinceDecline = 3,
    )

    private fun launching(
        habits: List<FormedHabit>,
        use: ActionHabitUse?,
    ): HabitLaunching {
        val ledger = HabitReplayLedger()
        return HabitLaunching(
            composition = WorkflowCompositionService(InMemoryWorkflowPersistence()),
            propose = { _, r, prefix -> HabitStepReplay.planFor(habits, r, ledger.state.value, prefix) },
            approval = HabitApproval { use },
        )
    }

    private val id = WorkflowDefinitionId("workflow-habit")
    private val reads = ActionHabitUse(needsApproval = false, onlyReads = true)

    @Test
    fun aMacroThatOnlyReadsStartsAsOneStepWithNoApprovalTask(): Unit = runBlocking {
        val plan = launching(listOf(habit(operation, "McpAction")), use = reads)
            .plan(HabitLaunch(run, "event:WorkflowCreated", ref, 1L), id)
        val ready = assertIs<HabitLaunching.Plan.Ready>(plan)
        assertEquals(2, ready.definition.tasks.size)
        val step = ready.definition.tasks.first()
        assertEquals(TaskExecutor.ExternalService(ActionHabits.SERVICE, address), step.executor)
        assertTrue(step.id.value.startsWith(EventHabitCues.HABIT_TASK_PREFIX))
        assertEquals(operation, ready.operation)
        assertTrue(step.dependsOn.isEmpty())
        // Its text goes to the keeper's chat with no model call and no approval task: the owner's ruling for a text-only macro.
        val post = ready.definition.tasks.last()
        assertTrue(ChatPostStep.isPost(post))
        assertEquals(setOf(step.id), post.dependsOn)
        assertTrue(ready.definition.tasks.none { it.executor is TaskExecutor.HumanApproval })
        assertEquals(emptyList(), WorkflowGraphValidator.validate(ready.definition))
    }

    @Test
    fun theExemptionIsNarrowAndEveryOtherPostStillNeedsItsApproval() {
        val read = launchStep(address)
        val replayPost = ChatPostStep.replayPostTask(TaskDefinitionId("p"), read.id)
        fun def(vararg t: com.hereliesaz.geministrator.domain.TaskDefinition) = com.hereliesaz.geministrator.domain.WorkflowDefinition(
            id = id, name = "n", tasks = t.toList(), testDesignPolicy = com.hereliesaz.geministrator.domain.TestDesignPolicy.None,
        )
        fun refused(d: com.hereliesaz.geministrator.domain.WorkflowDefinition) =
            WorkflowGraphValidator.validate(d).any { it is WorkflowValidationError.MissingStepApproval }
        assertEquals(false, refused(def(read, replayPost)))
        // The ordinary post operation, after the same step, is refused without its approval.
        val ordinary = replayPost.copy(executor = TaskExecutor.ExternalService(com.hereliesaz.geministrator.chat.CHAT_POST_SERVICE, "post"))
        assertTrue(refused(def(read, ordinary)))
        // A replay post after a step that is not a habit's step (an agent's words, a tool) is refused.
        val other = com.hereliesaz.geministrator.domain.TaskDefinition(TaskDefinitionId("w"), "W", "w", roleId = null, executor = TaskExecutor.TestRunner())
        assertTrue(refused(def(other, replayPost.copy(dependsOn = setOf(other.id)))))
        // A habit step whose id the launch did not make is not one.
        assertTrue(refused(def(read.copy(id = TaskDefinitionId("x")), replayPost.copy(dependsOn = setOf(TaskDefinitionId("x"))))))
        // A habit step behind a non-habit step upstream is refused too.
        assertTrue(refused(def(other, read.copy(dependsOn = setOf(other.id)), replayPost)))
        // The executor sends nothing for a post the exemption does not cover.
        val sent = mutableListOf<String>()
        val integration = com.hereliesaz.geministrator.chat.ChatPostExecutorIntegration { sent += it; 1 }
        assertEquals(false, ChatPostStep.isReadReplayPost(def(other, replayPost.copy(dependsOn = setOf(other.id))), replayPost.copy(dependsOn = setOf(other.id))))
        assertTrue(integration.supports(replayPost.executor!!))
        val post = replayPost.copy(dependsOn = setOf(other.id))
        val now = 1L
        val projectId = com.hereliesaz.geministrator.domain.ProjectId("p")
        val context = TaskExecutorContext(
            project = com.hereliesaz.geministrator.domain.Project(projectId, "P", createdAtEpochMillis = now, updatedAtEpochMillis = now),
            definition = def(other, post),
            run = com.hereliesaz.geministrator.domain.WorkflowRun(
                id = run, projectId = projectId, workflowDefinitionId = id, objective = "o",
                status = com.hereliesaz.geministrator.domain.WorkflowRunStatus.Running, taskRuns = emptyMap(),
                createdAtEpochMillis = now, updatedAtEpochMillis = now,
            ),
            task = post,
            taskRun = com.hereliesaz.geministrator.domain.TaskRun(
                id = com.hereliesaz.geministrator.domain.TaskRunId("tr"), taskDefinitionId = post.id,
                status = com.hereliesaz.geministrator.domain.TaskRunStatus.Running, assignedRoleId = null,
            ),
            executor = post.executor!!,
            nowEpochMillis = now,
        )
        val refusedPost = runBlocking { integration.dispatch(context) }
        assertEquals(com.hereliesaz.geministrator.domain.TaskRunStatus.Failed, refusedPost.status)
        assertTrue("you have not allowed posting" in refusedPost.progressMessage.orEmpty())
        assertEquals(0, sent.size)
    }

    private fun launchStep(address: String) = com.hereliesaz.geministrator.domain.TaskDefinition(
        TaskDefinitionId("${EventHabitCues.HABIT_TASK_PREFIX}launch-x-1"), "Habit: ${ActionHabits.operationOf(address)}", "read", roleId = null,
        executor = ActionHabits.executorOf(address),
    )

    @Test
    fun aMacroThatHandledSomethingSensitiveOrMayHaveWaitsForAPersonFirst(): Unit = runBlocking {
        for (use in listOf(ActionHabitUse(needsApproval = true, onlyReads = true), null)) {
            val plan = launching(listOf(habit(operation, "McpAction")), use = use)
                .plan(HabitLaunch(run, "event:WorkflowCreated", ref, 1L), id)
            val ready = assertIs<HabitLaunching.Plan.Ready>(plan)
            assertEquals(2, ready.definition.tasks.size)
            val gate = ready.definition.tasks.single { it.executor is TaskExecutor.HumanApproval }
            assertEquals(setOf(gate.id), ready.definition.tasks.single { it.executor !is TaskExecutor.HumanApproval }.dependsOn)
        }
    }

    @Test
    fun anExecutorHabitThatIsNotAnActionStartsWithoutAskingAndPostsNothing(): Unit = runBlocking {
        val op = "github-action:ci.yml"
        val plan = launching(listOf(habit(op, "GitHubAction")), use = null)
            .plan(HabitLaunch(run, "event:WorkflowCreated", "proc:$op@1", 1L), id)
        assertIs<TaskExecutor.GitHubAction>(assertIs<HabitLaunching.Plan.Ready>(plan).definition.tasks.single().executor)
    }

    @Test
    fun aMacroThatNeededConsentButHandledNothingSensitiveStartsWithoutAskingAndPostsNothing(): Unit = runBlocking {
        val plan = launching(listOf(habit(operation, "McpAction")), use = ActionHabitUse(needsApproval = false, onlyReads = false))
            .plan(HabitLaunch(run, "event:WorkflowCreated", ref, 1L), id)
        val step = assertIs<HabitLaunching.Plan.Ready>(plan).definition.tasks.single()
        assertEquals(ActionHabits.executorOf(address), step.executor)
    }

    @Test
    fun aHabitThatCannotBeProposedIsRefusedWithItsReason(): Unit = runBlocking {
        val plan = launching(emptyList(), use = reads).plan(HabitLaunch(run, "event:WorkflowCreated", ref, 1L), id)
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

    private val second = ActionHabits.operationOf("sha256:" + "b".repeat(64))

    private fun sequenceLaunching(use: ActionHabitUse?): HabitLaunching {
        val habits = listOf(habit(operation, "McpAction"), habit(second, "McpAction"))
        val sequence = FormedSequence(listOf(operation, second), runs = 3, cleanRuns = 3, lastSeenAtEpochMillis = 2L, offered = true)
        return HabitLaunching(
            composition = WorkflowCompositionService(InMemoryWorkflowPersistence()),
            proposeSequence = { _, _, prefix -> HabitInvocation.proposeSequence(sequence, habits, prefix) },
            approval = HabitApproval { use },
        )
    }

    @Test
    fun aMultiStepMacroThatOnlyReadsStartsAsItsChainWithNoApprovalTask(): Unit = runBlocking {
        val seq = HabitSequences.refOf(listOf(operation, second))
        val ready = assertIs<HabitLaunching.Plan.Ready>(sequenceLaunching(reads).plan(HabitLaunch(run, "keeper", seq, 1L), id))
        assertEquals(3, ready.definition.tasks.size)
        val (first, then, post) = ready.definition.tasks
        assertEquals(setOf(then.id), post.dependsOn, "the last step's text is what is posted")
        assertTrue(first.dependsOn.isEmpty())
        assertEquals(setOf(first.id), then.dependsOn, "in the observed order")
        assertEquals("$operation then $second", ready.operation)
        assertTrue(first.id.value.startsWith(EventHabitCues.HABIT_TASK_PREFIX))
    }

    @Test
    fun aMultiStepMacroThatHandledSomethingSensitiveAsksBeforeEachStep(): Unit = runBlocking {
        val seq = HabitSequences.refOf(listOf(operation, second))
        val ready = assertIs<HabitLaunching.Plan.Ready>(sequenceLaunching(ActionHabitUse(needsApproval = true, onlyReads = false)).plan(HabitLaunch(run, "keeper", seq, 1L), id))
        assertEquals(4, ready.definition.tasks.size)
        assertEquals(2, ready.definition.tasks.count { it.executor is TaskExecutor.HumanApproval })
    }

    @Test
    fun aSequenceReferenceIsReadBackAndAnythingElseIsNot() {
        val ops = listOf(operation, second)
        assertEquals(ops, HabitSequences.operationsOf(HabitSequences.refOf(ops)))
        assertEquals(null, HabitSequences.operationsOf(ref))
        assertEquals(null, HabitSequences.operationsOf("seq:$operation"))
        assertEquals(null, HabitSequences.operationsOf("seq:$operation>"))
        assertTrue(EventHabitCues.refTag(HabitSequences.refOf(ops)).startsWith("seq-"))
        assertEquals("service-mcp-action-sha256-${"a".repeat(64)}-1", EventHabitCues.refTag(ref))
    }
}

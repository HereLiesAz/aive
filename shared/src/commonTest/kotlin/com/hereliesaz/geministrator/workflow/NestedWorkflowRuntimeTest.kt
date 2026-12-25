package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.WorkflowGlobalPauseKind
import com.hereliesaz.geministrator.domain.WorkflowGlobalPause
import com.hereliesaz.geministrator.domain.PausedTaskSnapshot
import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RetryPolicy
import com.hereliesaz.geministrator.domain.SpendCapKind
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowKeeperPause
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.ExternalRunCancelFailed
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NestedWorkflowRuntimeTest {
    private val project = Project(ProjectId("project"), "Project", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
    private val parentTask = TaskDefinitionId("nest")
    private val childTask = TaskDefinitionId("deploy")

    @Test
    fun childRunStartsAndParentCompletesWhenChildCompletes() = runBlocking {
        val fixture = Fixture()
        val parent = fixture.parentDefinition(childDefinition())
        fixture.persistence.definitions.put(childDefinition())
        var state = fixture.launch(parent)

        state = fixture.cycle(parent, state)
        val parentTaskRun = state.run.taskRuns.getValue(parentTask)
        assertEquals(TaskRunStatus.Running, parentTaskRun.status)
        val childRunId = assertNotNull(parentTaskRun.externalRunId)
        val childRun = assertNotNull(fixture.persistence.runs.get(WorkflowRunId(childRunId)))
        assertEquals(WorkflowDefinitionId("child"), childRun.workflowDefinitionId)
        assertEquals(project.id, childRun.projectId)
        // A nested workflow continues the run that dispatched it (memory lineage).
        assertEquals(listOf(WorkflowRunId("run-parent")), childRun.parentWorkflowRunIds)

        state = fixture.cycle(parent, state)
        assertEquals(TaskRunStatus.Running, state.run.taskRuns.getValue(parentTask).status)
        assertEquals(1, fixture.deployments.dispatches)

        fixture.deployments.outcome = TaskRunStatus.Completed
        state = fixture.cycle(parent, state)
        assertEquals(WorkflowRunStatus.Completed, fixture.persistence.runs.get(WorkflowRunId(childRunId))?.status)
        assertEquals(TaskRunStatus.Completed, state.run.taskRuns.getValue(parentTask).status)
        assertEquals(WorkflowRunStatus.Completed, state.run.status)
    }

    @Test
    fun childFailureFailsParent() = runBlocking {
        val fixture = Fixture()
        val parent = fixture.parentDefinition(childDefinition())
        fixture.persistence.definitions.put(childDefinition())
        var state = fixture.launch(parent)

        state = fixture.cycle(parent, state)
        state = fixture.cycle(parent, state)
        fixture.deployments.outcome = TaskRunStatus.Failed
        repeat(3) { state = fixture.cycle(parent, state) }

        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))
        assertEquals(WorkflowRunStatus.Failed, fixture.persistence.runs.get(childRunId)?.status)
        assertEquals(TaskRunStatus.Failed, state.run.taskRuns.getValue(parentTask).status)
        assertEquals(WorkflowRunStatus.Failed, state.run.status)
    }

    @Test
    fun restartReconnectsToTheSameChildRun() = runBlocking {
        val fixture = Fixture()
        val parent = fixture.parentDefinition(childDefinition())
        fixture.persistence.definitions.put(childDefinition())
        var state = fixture.launch(parent)
        state = fixture.cycle(parent, state)
        state = fixture.cycle(parent, state)
        val childRunId = state.run.taskRuns.getValue(parentTask).externalRunId

        // A new runtime over the same persistence, as after an application restart.
        val restarted = Fixture(fixture.persistence, fixture.deployments, startClock = 1_000L)
        var resumed = restarted.coordinator.resume(state.run.id)
        resumed = restarted.cycle(parent, resumed)
        assertEquals(childRunId, resumed.run.taskRuns.getValue(parentTask).externalRunId)

        // A dispatch repeated for the same task attempt reattaches instead of starting a duplicate.
        val repeated = restarted.client.start(
            TaskExecutorContext(
                project = project,
                definition = parent,
                run = resumed.run,
                task = parent.tasks.single(),
                taskRun = resumed.run.taskRuns.getValue(parentTask),
                executor = parent.tasks.single().executor!!,
                nowEpochMillis = 0L,
            ),
            WorkflowDefinitionId("child"),
            null,
        )
        assertEquals(childRunId, repeated.id)
        assertEquals(2, fixture.persistence.runs.byProject(project.id).size)
        assertEquals(1, fixture.deployments.dispatches)

        restarted.deployments.outcome = TaskRunStatus.Completed
        repeat(2) { resumed = restarted.cycle(parent, resumed) }
        assertEquals(WorkflowRunStatus.Completed, resumed.run.status)
    }

    @Test
    fun humanApprovalInsideChildStaysPendingUntilApproved() = runBlocking {
        val fixture = Fixture()
        val child = WorkflowDefinition(
            id = WorkflowDefinitionId("child"),
            name = "Gated child",
            tasks = listOf(
                TaskDefinition(
                    id = TaskDefinitionId("approve"),
                    name = "Approve",
                    objective = "Approve the release",
                    roleId = null,
                    executor = TaskExecutor.HumanApproval("Approve release"),
                ),
            ),
            testDesignPolicy = TestDesignPolicy.None,
        )
        fixture.persistence.definitions.put(child)
        val parent = fixture.parentDefinition(child)
        var state = fixture.launch(parent)
        repeat(4) { state = fixture.cycle(parent, state) }

        val waiting = state.run.taskRuns.getValue(parentTask)
        assertEquals(TaskRunStatus.Running, waiting.status)
        assertTrue(waiting.awaitsNestedHumanApproval(), waiting.progressMessage)
        val childRunId = WorkflowRunId(assertNotNull(waiting.externalRunId))
        assertEquals(WorkflowRunStatus.AwaitingHuman, fixture.persistence.runs.get(childRunId)?.status)

        assertTrue(fixture.client.approvePendingHumanApproval(childRunId.value))
        repeat(2) { state = fixture.cycle(parent, state) }
        assertEquals(WorkflowRunStatus.Completed, fixture.persistence.runs.get(childRunId)?.status)
        assertEquals(WorkflowRunStatus.Completed, state.run.status)
        assertFalse(fixture.client.approvePendingHumanApproval(childRunId.value))
    }

    @Test
    fun cancellingTheParentCancelsTheNestedChildAndItsExternalRun() = runBlocking {
        val fixture = Fixture()
        val parent = fixture.parentDefinition(childDefinition())
        fixture.persistence.definitions.put(childDefinition())
        var state = fixture.launch(parent)
        repeat(2) { state = fixture.cycle(parent, state) }
        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))
        assertEquals(TaskRunStatus.Running, fixture.persistence.runs.get(childRunId)?.taskRuns?.getValue(childTask)?.status)

        val cancelled = fixture.coordinator.cancel(project, parent, state, 500L)

        assertEquals(WorkflowRunStatus.Cancelled, cancelled.run.status)
        val child = assertNotNull(fixture.persistence.runs.get(childRunId))
        assertEquals(WorkflowRunStatus.Cancelled, child.status)
        assertEquals(TaskRunStatus.Cancelled, child.taskRuns.getValue(childTask).status)
        // The child's own external run (a deployment) was cancelled through its integration.
        assertEquals(listOf("deploy-1"), fixture.deployments.cancelled)
        assertTrue(fixture.persistence.events.forRun(cancelled.run.id).none { it is ExternalRunCancelFailed })

        // Cancelling again is a no-op: nothing more is sent to the remote side.
        fixture.coordinator.cancel(project, parent, cancelled, 600L)
        fixture.client.cancel(project, childRunId.value)
        assertEquals(listOf("deploy-1"), fixture.deployments.cancelled)
    }

    @Test
    fun aThrowingRemoteCancelIsRecordedAndDoesNotStopTheOthers() = runBlocking {
        val fixture = Fixture()
        fixture.deployments.failCancelFor = setOf("deploy-1")
        fixture.persistence.definitions.put(childDefinition())
        val parent = WorkflowDefinition(
            id = WorkflowDefinitionId("parent"),
            name = "Parent",
            tasks = listOf(
                TaskDefinition(
                    id = TaskDefinitionId("release"),
                    name = "Release",
                    objective = "Release",
                    roleId = null,
                    executor = TaskExecutor.Deployment("production"),
                    retryPolicy = RetryPolicy(maxAttempts = 1),
                ),
                TaskDefinition(
                    id = parentTask,
                    name = "Nest",
                    objective = "Run the child workflow",
                    roleId = null,
                    executor = TaskExecutor.NestedWorkflow(WorkflowDefinitionId("child")),
                    retryPolicy = RetryPolicy(maxAttempts = 1),
                ),
            ),
            testDesignPolicy = TestDesignPolicy.None,
        )
        var state = fixture.launch(parent)
        repeat(2) { state = fixture.cycle(parent, state) }
        assertEquals("deploy-1", state.run.taskRuns.getValue(TaskDefinitionId("release")).externalRunId)
        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))
        assertEquals(2, fixture.deployments.dispatches)

        val cancelled = fixture.coordinator.cancel(project, parent, state, 500L)

        // The local cancellation stands even though one remote cancel threw.
        assertEquals(WorkflowRunStatus.Cancelled, cancelled.run.status)
        assertEquals(WorkflowRunStatus.Cancelled, fixture.persistence.runs.get(cancelled.run.id)?.status)
        // The nested child, and through it its own deployment, was still cancelled.
        assertEquals(WorkflowRunStatus.Cancelled, fixture.persistence.runs.get(childRunId)?.status)
        assertEquals(listOf("deploy-1", "deploy-2"), fixture.deployments.cancelled.sorted())
        val failure = fixture.persistence.events.forRun(cancelled.run.id)
            .filterIsInstance<ExternalRunCancelFailed>()
            .single()
        assertEquals(TaskDefinitionId("release"), failure.taskDefinitionId)
        assertEquals("deploy-1", failure.externalRunId)
        assertEquals("Deployment API unreachable", failure.reason)
    }

    @Test
    fun rewindingACreatureCancelsItsRemoteRunSoItIsNotDispatchedTwice() = runBlocking {
        val fixture = Fixture()
        fixture.persistence.definitions.put(childDefinition())
        val release = TaskDefinitionId("release")
        val parent = WorkflowDefinition(
            id = WorkflowDefinitionId("parent"),
            name = "Parent",
            tasks = listOf(
                TaskDefinition(
                    id = release,
                    name = "Release",
                    objective = "Release",
                    roleId = null,
                    executor = TaskExecutor.Deployment("production"),
                    retryPolicy = RetryPolicy(maxAttempts = 1),
                ),
                TaskDefinition(
                    id = parentTask,
                    name = "Nest",
                    objective = "Run the child workflow",
                    roleId = null,
                    executor = TaskExecutor.NestedWorkflow(WorkflowDefinitionId("child")),
                    retryPolicy = RetryPolicy(maxAttempts = 1),
                ),
            ),
            testDesignPolicy = TestDesignPolicy.None,
        )
        var state = fixture.launch(parent)
        repeat(2) { state = fixture.cycle(parent, state) }
        assertEquals("deploy-1", state.run.taskRuns.getValue(release).externalRunId)
        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))

        // A rewound deployment: the old remote run is cancelled, and the new attempt starts clean.
        val afterRelease = fixture.coordinator.rewind(project, parent, state, release, 500L)
        assertEquals(listOf("deploy-1"), fixture.deployments.cancelled, "the rewound creature's remote run is cancelled")
        assertEquals(null, afterRelease.run.taskRuns.getValue(release).externalRunId)
        assertEquals(
            WorkflowRunStatus.Running,
            fixture.persistence.runs.get(childRunId)?.status,
            "a creature outside the rewound set keeps its remote run",
        )

        // A rewound nested workflow: its child run is cancelled, and through it the child's own deployment.
        fixture.coordinator.rewind(project, parent, afterRelease, parentTask, 600L)
        assertEquals(WorkflowRunStatus.Cancelled, fixture.persistence.runs.get(childRunId)?.status)
        assertEquals(listOf("deploy-1", "deploy-2"), fixture.deployments.cancelled.sorted())
    }

    @Test
    fun depthLimitRefusesDeeperChild() = runBlocking {
        val fixture = Fixture(maxDepth = 1)
        fixture.persistence.definitions.put(childDefinition())
        val parent = fixture.parentDefinition(childDefinition())
        val context = fixture.context(parent, WorkflowRunId("nested-d1-outer-task-a1"))

        val refused = NestedWorkflowExecutorIntegration(fixture.client).dispatch(context)

        assertEquals(TaskRunStatus.Failed, refused.status)
        assertTrue(refused.progressMessage.orEmpty().contains("depth 2 exceeds the limit of 1"), refused.progressMessage)
        assertEquals(1, WorkflowRunNestedWorkflowClient.nestingDepth(context.run.id))
        assertEquals(0, fixture.persistence.runs.byProject(project.id).size)
    }

    @Test
    fun cycleAcrossDefinitionsIsRefused() = runBlocking {
        val fixture = Fixture()
        val a = WorkflowDefinitionId("a")
        val b = WorkflowDefinitionId("b")
        val definitionA = nestingDefinition(a, b)
        val definitionB = nestingDefinition(b, a)
        fixture.persistence.definitions.put(definitionA)
        fixture.persistence.definitions.put(definitionB)

        val refused = NestedWorkflowExecutorIntegration(fixture.client)
            .dispatch(fixture.context(definitionA, WorkflowRunId("run")))
        assertEquals(TaskRunStatus.Failed, refused.status)
        assertEquals("Nested workflow cycle refused: a -> b -> a", refused.progressMessage)

        val selfNesting = nestingDefinition(a, a)
        fixture.persistence.definitions.put(selfNesting)
        val selfRefused = NestedWorkflowExecutorIntegration(fixture.client)
            .dispatch(fixture.context(selfNesting, WorkflowRunId("run")))
        assertEquals(TaskRunStatus.Failed, selfRefused.status)
        assertEquals(0, fixture.persistence.runs.byProject(project.id).size)
    }

    @Test
    fun theChildRunKeepsTheParentObjectiveProvenance() = runBlocking {
        val fixture = Fixture()
        fixture.persistence.definitions.put(childDefinition())
        val parent = fixture.parentDefinition(childDefinition())
        var state = fixture.launch(parent)
        state = state.copy(run = state.run.copy(objectiveProvenance = ContextProvenance.ExternalContent))
        fixture.persistence.runs.put(state.run)

        state = fixture.cycle(parent, state)

        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))
        assertEquals(ContextProvenance.ExternalContent, fixture.persistence.runs.get(childRunId)?.objectiveProvenance)
    }

    @Test
    fun theParentsKeeperPauseAndResumeReachTheChild() = runBlocking {
        val fixture = Fixture()
        val child = chainedChildDefinition()
        fixture.persistence.definitions.put(child)
        val parent = fixture.parentDefinition(child)
        var state = fixture.launch(parent)
        repeat(2) { state = fixture.cycle(parent, state) }
        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))
        assertEquals(1, fixture.deployments.dispatches)

        val at = state.run.updatedAtEpochMillis + 1
        val paused = state.run.copy(keeperPause = WorkflowKeeperPause(at), updatedAtEpochMillis = at)
        fixture.persistence.runs.put(paused)
        state = state.copy(run = paused)
        fixture.deployments.outcome = TaskRunStatus.Completed
        repeat(3) { state = fixture.cycle(parent, state) }

        assertNotNull(fixture.persistence.runs.get(childRunId)?.keeperPause)
        assertEquals(1, fixture.deployments.dispatches, "nothing new starts in the child while the parent is paused")

        val resumedAt = state.run.updatedAtEpochMillis + 1
        val resumed = state.run.copy(keeperPause = null, updatedAtEpochMillis = resumedAt)
        fixture.persistence.runs.put(resumed)
        state = state.copy(run = resumed)
        repeat(3) { state = fixture.cycle(parent, state) }

        assertEquals(2, fixture.deployments.dispatches)
    }

    @Test
    fun aSpendStopAndItsLiftReachTheChild() = runBlocking {
        val fixture = Fixture()
        fixture.persistence.definitions.put(childDefinition())
        val parent = fixture.parentDefinition(childDefinition())
        var state = fixture.launch(parent)
        repeat(2) { state = fixture.cycle(parent, state) }
        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))

        state = fixture.coordinator.holdForSpendStop(
            project, parent, state, SpendCapTrip(SpendCapKind.RunCost, 1.0, 2.0), 500L,
        )

        assertNotNull(state.run.spendPause)
        assertNotNull(fixture.persistence.runs.get(childRunId)?.spendPause)

        val lifted = liftSpendPause(state.run, state.run.updatedAtEpochMillis + 1)
        fixture.persistence.runs.put(lifted)
        state = fixture.cycle(parent, WorkflowRuntimeState(lifted))

        assertEquals(null, fixture.persistence.runs.get(childRunId)?.spendPause)
    }

    @Test
    fun aHallMonitorFreezeStopsTheChildsSessionsAndTheyRunAgainAfterTheResume() = runBlocking {
        val gateway = RunningSessionGateway()
        val fixture = Fixture(gateway = gateway)
        val child = WorkflowDefinition(
            id = WorkflowDefinitionId("child"),
            name = "Child",
            tasks = listOf(
                TaskDefinition(childTask, "Review", "Review it", roleId = BuiltInRoles.Reviewer.id),
            ),
            testDesignPolicy = TestDesignPolicy.None,
        )
        fixture.persistence.definitions.put(child)
        val parent = fixture.parentDefinition(child)
        var state = fixture.launch(parent)
        repeat(2) { state = fixture.cycle(parent, state) }
        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))
        assertEquals(1, gateway.created)

        // Freeze the parent the way a Hall Monitor pause parks it.
        val at = state.run.updatedAtEpochMillis + 1
        val nest = state.run.taskRuns.getValue(parentTask)
        val frozen = state.run.copy(
            status = WorkflowRunStatus.AwaitingHuman,
            taskRuns = state.run.taskRuns + (parentTask to nest.copy(status = TaskRunStatus.Blocked)),
            globalPause = WorkflowGlobalPause(
                kind = WorkflowGlobalPauseKind.HallMonitorReview,
                reason = "Review",
                reportArtifactId = ArtifactId("report"),
                antagonistReviewArtifactId = ArtifactId("review"),
                orchestratorGateId = ApprovalGateId("orchestrator"),
                humanGateId = ApprovalGateId("human"),
                taskSnapshots = listOf(
                    PausedTaskSnapshot(
                        taskDefinitionId = parentTask,
                        status = TaskRunStatus.Running,
                        blockingReason = null,
                        progress = nest.progress,
                        progressMessage = nest.progressMessage,
                        resumeAsRetry = false,
                    ),
                ),
                pausedAtEpochMillis = at,
            ),
            updatedAtEpochMillis = at,
        )
        fixture.persistence.runs.put(frozen)
        state = state.copy(run = frozen)
        repeat(3) { state = fixture.cycle(parent, state) }

        assertEquals(1, gateway.cancelled, "the child's session is stopped once")
        assertEquals(1, gateway.created, "nothing new starts in the child while the parent is frozen")
        val held = assertNotNull(fixture.persistence.runs.get(childRunId))
        assertNotNull(held.keeperPause)
        assertEquals(TaskRunStatus.Retrying, held.taskRuns.getValue(childTask).status)

        val resumedAt = state.run.updatedAtEpochMillis + 1
        val resumed = state.run.copy(
            status = WorkflowRunStatus.Running,
            taskRuns = state.run.taskRuns + (parentTask to nest),
            globalPause = null,
            updatedAtEpochMillis = resumedAt,
        )
        fixture.persistence.runs.put(resumed)
        state = state.copy(run = resumed)
        repeat(3) { state = fixture.cycle(parent, state) }

        assertEquals(2, gateway.created)
        assertEquals(null, fixture.persistence.runs.get(childRunId)?.keeperPause)
    }

    @Test
    fun aFailedRunCancelsItsNestedChildAndRemoteRuns() = runBlocking {
        val fixture = Fixture()
        fixture.persistence.definitions.put(childDefinition())
        val parent = fixture.parentDefinition(childDefinition())
        var state = fixture.launch(parent)
        repeat(2) { state = fixture.cycle(parent, state) }
        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))

        // Failed outside the cycle, as a rejected failure escalation does.
        val failed = state.run.copy(status = WorkflowRunStatus.Failed, updatedAtEpochMillis = state.run.updatedAtEpochMillis + 1)
        fixture.persistence.runs.put(failed)
        state = fixture.cycle(parent, state.copy(run = failed))

        assertEquals(WorkflowRunStatus.Failed, state.run.status)
        assertEquals(TaskRunStatus.Cancelled, state.run.taskRuns.getValue(parentTask).status)
        assertEquals(WorkflowRunStatus.Cancelled, fixture.persistence.runs.get(childRunId)?.status)
        assertEquals(listOf("deploy-1"), fixture.deployments.cancelled)
    }

    @Test
    fun anEscalationInTheChildSurfacesOnTheParentAndIsDecidedThere() = runBlocking {
        val fixture = Fixture()
        fixture.persistence.definitions.put(childDefinition())
        val parent = fixture.parentDefinition(childDefinition())
        var state = fixture.launch(parent)
        repeat(2) { state = fixture.cycle(parent, state) }
        val childRunId = WorkflowRunId(assertNotNull(state.run.taskRuns.getValue(parentTask).externalRunId))
        val child = assertNotNull(fixture.persistence.runs.get(childRunId))
        fixture.persistence.runs.put(
            child.copy(
                taskRuns = child.taskRuns + (childTask to child.taskRuns.getValue(childTask).copy(status = TaskRunStatus.Escalated)),
                updatedAtEpochMillis = child.updatedAtEpochMillis + 1,
            ),
        )

        state = fixture.cycle(parent, state)
        assertEquals(TaskRunStatus.Escalated, state.run.taskRuns.getValue(parentTask).nestedDecision())

        var decidedIn: TaskDefinitionId? = null
        assertTrue(
            fixture.client.decidePending(childRunId.value) { point ->
                decidedIn = point.taskDefinitionId
                point.state
            },
        )
        assertEquals(childTask, decidedIn)
    }

    private fun chainedChildDefinition() = childDefinition().let { child ->
        val first = child.tasks.single()
        child.copy(tasks = listOf(first, first.copy(id = TaskDefinitionId("then"), dependsOn = setOf(first.id))))
    }

    private fun childDefinition() = WorkflowDefinition(
        id = WorkflowDefinitionId("child"),
        name = "Child",
        tasks = listOf(
            TaskDefinition(
                id = childTask,
                name = "Deploy",
                objective = "Deploy",
                roleId = null,
                executor = TaskExecutor.Deployment("staging"),
                retryPolicy = RetryPolicy(maxAttempts = 1),
            ),
        ),
        testDesignPolicy = TestDesignPolicy.None,
    )

    private fun nestingDefinition(id: WorkflowDefinitionId, nested: WorkflowDefinitionId) = WorkflowDefinition(
        id = id,
        name = id.value,
        tasks = listOf(
            TaskDefinition(parentTask, "Nest", "Run nested", roleId = null, executor = TaskExecutor.NestedWorkflow(nested)),
        ),
        testDesignPolicy = TestDesignPolicy.None,
    )

    private inner class Fixture(
        val persistence: InMemoryWorkflowPersistence = InMemoryWorkflowPersistence(),
        val deployments: ControllableDeploymentIntegration = ControllableDeploymentIntegration(),
        maxDepth: Int = WorkflowRunNestedWorkflowClient.DEFAULT_MAX_DEPTH,
        startClock: Long = 10L,
        private val gateway: ManagedSessionGateway = NestedNoopGateway(),
    ) {
        private var clock = startClock
        private val engine = WorkflowEngine(gateway, BuiltInRoles.all)
        private lateinit var integrations: TaskExecutorIntegrationRegistry
        private fun newCoordinator() = WorkflowRuntimeCoordinator(persistence, engine, gateway, integrations)
        val client = WorkflowRunNestedWorkflowClient(persistence, engine, ::newCoordinator, { ++clock }, maxDepth)
        val coordinator: WorkflowRuntimeCoordinator

        init {
            integrations = TaskExecutorIntegrationRegistry(listOf(deployments, NestedWorkflowExecutorIntegration(client)))
            coordinator = newCoordinator()
        }

        fun parentDefinition(child: WorkflowDefinition) = WorkflowDefinition(
            id = WorkflowDefinitionId("parent"),
            name = "Parent",
            tasks = listOf(
                TaskDefinition(
                    id = parentTask,
                    name = "Nest",
                    objective = "Run the child workflow",
                    roleId = null,
                    executor = TaskExecutor.NestedWorkflow(child.id),
                    retryPolicy = RetryPolicy(maxAttempts = 1),
                ),
            ),
            testDesignPolicy = TestDesignPolicy.None,
        )

        suspend fun launch(definition: WorkflowDefinition): WorkflowRuntimeState {
            val run = WorkflowRunFactory.create(
                definition = definition,
                workflowRunId = WorkflowRunId("run-parent"),
                projectId = project.id,
                objective = "Ship",
                nowEpochMillis = ++clock,
                taskRunIdFactory = { TaskRunId("run-parent-${it.value}") },
            )
            val state = WorkflowRuntimeState(run)
            coordinator.persist(project, definition, state)
            return state
        }

        suspend fun cycle(definition: WorkflowDefinition, state: WorkflowRuntimeState): WorkflowRuntimeState =
            coordinator.cycle(project, definition, state, ++clock, ::artifactId)

        fun context(definition: WorkflowDefinition, runId: WorkflowRunId): TaskExecutorContext {
            val run = WorkflowRunFactory.create(
                definition = definition,
                workflowRunId = runId,
                projectId = project.id,
                objective = "Ship",
                nowEpochMillis = 1L,
                taskRunIdFactory = { TaskRunId("${runId.value}-${it.value}") },
            )
            val task = definition.tasks.single()
            return TaskExecutorContext(project, definition, run, task, run.taskRuns.getValue(task.id), task.executor!!, 2L)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun artifactId(taskRun: TaskRun, artifact: ProviderArtifact, index: Int) =
        ArtifactId("${taskRun.id.value}:$index")
}

private class ControllableDeploymentIntegration : TaskExecutorIntegration {
    var dispatches = 0
    var outcome: TaskRunStatus = TaskRunStatus.Running
    val cancelled = mutableListOf<String>()
    var failCancelFor: Set<String> = emptySet()

    override fun supports(executor: TaskExecutor): Boolean = executor is TaskExecutor.Deployment

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
        dispatches += 1
        return TaskExecutorExecution(TaskRunStatus.Running, externalRunId = "deploy-$dispatches")
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution =
        TaskExecutorExecution(outcome, externalRunId = context.taskRun.externalRunId)

    override suspend fun cancel(context: TaskExecutorContext) {
        val runId = context.taskRun.externalRunId ?: return
        cancelled += runId
        if (runId in failCancelFor) error("Deployment API unreachable")
    }
}

private class NestedNoopGateway : ManagedSessionGateway {
    override suspend fun resolveProvider(selection: ProviderSelectionRequest) = AgentProviderId("provider")

    override suspend fun createSession(request: ManagedSessionRequest) = ManagedSessionHandle(
        request.taskRequest.taskRunId,
        AgentProviderId("provider"),
        ProviderRunId("provider-run"),
    )

    override suspend fun status(handle: ManagedSessionHandle) = ManagedSessionStatus.Unknown

    override suspend fun message(handle: ManagedSessionHandle, message: String) = ProviderActionResult.Accepted

    override suspend fun approvePlan(handle: ManagedSessionHandle) = ProviderActionResult.Accepted

    override suspend fun artifacts(handle: ManagedSessionHandle): List<ProviderArtifact> = emptyList()
}

private class RunningSessionGateway : ManagedSessionGateway {
    var created = 0
    var cancelled = 0

    override suspend fun resolveProvider(selection: ProviderSelectionRequest) = AgentProviderId("provider")

    override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle {
        created += 1
        return ManagedSessionHandle(request.taskRequest.taskRunId, AgentProviderId("provider"), ProviderRunId("session-$created"))
    }

    override suspend fun status(handle: ManagedSessionHandle) = ManagedSessionStatus.Running

    override suspend fun message(handle: ManagedSessionHandle, message: String) = ProviderActionResult.Accepted

    override suspend fun approvePlan(handle: ManagedSessionHandle) = ProviderActionResult.Accepted

    override suspend fun cancel(handle: ManagedSessionHandle): ProviderActionResult {
        cancelled += 1
        return ProviderActionResult.Accepted
    }

    override suspend fun artifacts(handle: ManagedSessionHandle): List<ProviderArtifact> = emptyList()
}

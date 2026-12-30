package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.ForkRequest
import com.hereliesaz.geministrator.workflow.LinkedFolderTurns
import com.hereliesaz.geministrator.events.WorkflowCreated
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Several runs go on at once: each by itself, one of them on show, all of them again after a restart. */
class ParallelRunsTest {
    private val work = TaskDefinitionId("work")
    private val hive = WorkflowDefinition(
        id = WorkflowDefinitionId("hive"),
        name = "Hive",
        tasks = listOf(
            TaskDefinition(
                id = work,
                name = "Work",
                objective = "Do the work",
                roleId = BuiltInRoles.ImplementationEngineer.id,
                executor = TaskExecutor.RoleAgent(BuiltInRoles.ImplementationEngineer.id),
            ),
        ),
        testDesignPolicy = TestDesignPolicy.None,
    )
    private val project = Project(ProjectId("p"), "p", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
    private val a = WorkflowRunId("run-a")
    private val b = WorkflowRunId("run-b")

    private fun run(id: WorkflowRunId, updatedAt: Long) = WorkflowRun(
        id = id,
        projectId = project.id,
        workflowDefinitionId = hive.id,
        objective = "Work",
        status = WorkflowRunStatus.Running,
        taskRuns = mapOf(
            work to TaskRun(
                id = TaskRunId("${id.value}-work"),
                taskDefinitionId = work,
                status = TaskRunStatus.Running,
                assignedRoleId = BuiltInRoles.ImplementationEngineer.id,
                assignedProviderId = OpenSessions.ID,
                providerRunId = ProviderRunId("session-${id.value}"),
                executor = TaskExecutor.RoleAgent(BuiltInRoles.ImplementationEngineer.id),
            ),
        ),
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = updatedAt,
        definitionSnapshot = hive,
    )

    private class Fixture(val persistence: InMemoryWorkflowPersistence, val provider: OpenSessions, val scope: CoroutineScope, val runtime: ApplicationRuntime) {
        fun shown() = assertIs<ApplicationRuntimeState.Live>(runtime.state.value).presentation.run
        suspend fun status(id: WorkflowRunId) = persistence.runs.get(id)?.status

        suspend fun awaitStatus(id: WorkflowRunId, status: WorkflowRunStatus) = withTimeout(15_000L) {
            while (status(id) != status) delay(50L)
        }
    }

    private suspend fun open(persistence: InMemoryWorkflowPersistence, provider: OpenSessions = OpenSessions()): Fixture {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        return Fixture(persistence, provider, scope, ApplicationRuntime.create(providers = listOf(provider), scope = scope, persistence = persistence))
    }

    @Test
    fun anArchivedHiveKeepsItsSwarmsAndComesBack() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        persistence.projects.put(project)
        persistence.definitions.put(hive)
        persistence.runs.put(run(a, updatedAt = 100L).copy(status = WorkflowRunStatus.Completed, taskRuns = emptyMap()))
        val fixture = open(persistence)
        try {
            assertTrue(fixture.runtime.setHiveArchived(project.id, true))
            assertTrue(persistence.projects.get(project.id)?.archivedAtEpochMillis != null)
            assertEquals(listOf(a), persistence.runs.byProject(project.id).map { it.id }, "nothing is deleted")
            assertTrue(fixture.runtime.setHiveArchived(project.id, false))
            assertEquals(null, persistence.projects.get(project.id)?.archivedAtEpochMillis)
        } finally {
            fixture.scope.cancel()
        }
    }

    @Test
    fun aHiveWithASwarmStillGoingIsNotArchived() = withTwoRuns { fixture ->
        assertTrue(!fixture.runtime.setHiveArchived(project.id, true))
        assertEquals(null, fixture.persistence.projects.get(project.id)?.archivedAtEpochMillis)
    }

    /** Runs a (on show) and b, both with an open session. */
    private fun withTwoRuns(block: suspend (Fixture) -> Unit): Unit = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        persistence.projects.put(project)
        persistence.definitions.put(hive)
        persistence.runs.put(run(a, updatedAt = 100L))
        val fixture = open(persistence)
        try {
            persistence.runs.put(run(b, updatedAt = 50L))
            fixture.runtime.startStored(b, show = false)
            assertEquals(setOf(a, b), fixture.runtime.liveRunIds())
            assertEquals(a, fixture.shown().id, "a run started in the background does not take the show")
            block(fixture)
        } finally {
            fixture.scope.cancel()
        }
    }

    @Test
    fun twoRunsProgressTogether() = withTwoRuns { fixture ->
        fixture.provider.finish("session-run-b")
        fixture.awaitStatus(b, WorkflowRunStatus.Completed)
        assertEquals(WorkflowRunStatus.Running, fixture.status(a), "the end of one is not the end of the other")

        fixture.provider.finish("session-run-a")
        fixture.awaitStatus(a, WorkflowRunStatus.Completed)
        assertEquals(emptyList(), fixture.provider.cancelled)
    }

    @Test
    fun stoppingOneLeavesTheOther() = withTwoRuns { fixture ->
        assertTrue(fixture.runtime.cancelActiveRun(b))

        assertEquals(WorkflowRunStatus.Cancelled, fixture.status(b))
        assertEquals(listOf(ProviderRunId("session-run-b")), fixture.provider.cancelled)
        assertEquals(a, fixture.shown().id)
        assertEquals(WorkflowRunStatus.Running, fixture.status(a))
        fixture.provider.finish("session-run-a")
        fixture.awaitStatus(a, WorkflowRunStatus.Completed)
    }

    @Test
    fun aForkLeavesItsParentRunning() = withTwoRuns { fixture ->
        fixture.persistence.events.append(
            WorkflowCreated(
                workflowRunId = a,
                projectId = project.id,
                workflowDefinitionId = hive.id,
                objective = "Work",
                occurredAtEpochMillis = 1L,
            ),
        )

        fixture.runtime.forkFromTick(a, ForkRequest(parentTick = 1L, objective = "Work another way"))

        val fork = fixture.shown()
        assertEquals(listOf(a), fork.parentWorkflowRunIds)
        assertEquals("Work another way", fork.objective)
        assertEquals(setOf(a, b, fork.id), fixture.runtime.liveRunIds())
        assertEquals(WorkflowRunStatus.Running, fixture.status(a))
        assertEquals(emptyList(), fixture.provider.cancelled)
        fixture.provider.finish("session-run-a")
        fixture.awaitStatus(a, WorkflowRunStatus.Completed)
    }

    @Test
    fun aRestartBringsBackEveryRunThatWasLive() = withTwoRuns { fixture ->
        fixture.scope.cancel()

        val reopened = open(fixture.persistence)
        try {
            assertEquals(setOf(a, b), reopened.runtime.liveRunIds())
            assertEquals(a, reopened.shown().id)
            reopened.provider.finish("session-run-b")
            reopened.awaitStatus(b, WorkflowRunStatus.Completed)
            assertEquals(WorkflowRunStatus.Running, reopened.status(a))
        } finally {
            reopened.scope.cancel()
        }
    }

    @Test
    fun switchingTheOneOnShowStopsNeither() = withTwoRuns { fixture ->
        fixture.runtime.switchToRun(b)
        assertEquals(b, fixture.shown().id)
        assertEquals(b, fixture.runtime.withActiveRun { it.id }, "what names no run acts on the one on show")

        fixture.runtime.switchToRun(a)
        assertEquals(a, fixture.shown().id)
        assertEquals(setOf(a, b), fixture.runtime.liveRunIds())
        assertEquals(WorkflowRunStatus.Running, fixture.status(b))
        assertEquals(emptyList(), fixture.provider.cancelled)
    }

    @Test
    fun everyLiveRunIsFollowedTheOneOnShowFirst() = withTwoRuns { fixture ->
        val swarms = fixture.runtime.liveSwarms
        assertEquals(listOf(a, b), swarms.value.map { it.run.id })

        fixture.runtime.switchToRun(b)
        assertEquals(listOf(b, a), swarms.value.map { it.run.id })

        // One in the background that ends is let go.
        fixture.provider.finish("session-run-a")
        withTimeout(15_000L) { swarms.first { live -> live.map { it.run.id } == listOf(b) } }
        assertEquals(WorkflowRunStatus.Completed, fixture.status(a))
        assertEquals(b, fixture.shown().id)
    }

    @Test
    fun anAnswerReachesTheRunItIsFor() = withTwoRuns { fixture ->
        val missing = TaskDefinitionId("missing")
        suspend fun refusal(id: WorkflowRunId) =
            assertFailsWith<IllegalStateException> { fixture.runtime.answerKeeperQuestion(id, missing, "key", "yes") }.message
        // On show or not, the run is found by its id and only then its step is missed; an unknown run is not mistaken for the one on show.
        for (id in listOf(a, b)) assertEquals("Task missing is not part of the live run", refusal(id))
        assertEquals("There is no live workflow to answer", refusal(WorkflowRunId("gone")))
    }

    @Test
    fun theStoreTellsWhichRunsWouldGoOnWithoutARuntime() = withTwoRuns { fixture ->
        fixture.scope.coroutineContext.job.cancelAndJoin()
        assertEquals(setOf(a, b), unfinishedStoredRuns(fixture.persistence).mapTo(mutableSetOf()) { it.id })
        fixture.persistence.runs.put(run(b, updatedAt = 200L).copy(status = WorkflowRunStatus.Completed))
        assertEquals(listOf(a), unfinishedStoredRuns(fixture.persistence).map { it.id })
    }

    @Test
    fun oneRunAtATimeWorksInALinkedFolder() = runBlocking<Unit> {
        val persistence = InMemoryWorkflowPersistence()
        val linked = project.copy(
            repository = RepositoryRef("local", "repo", source = RepositorySource.Local, localPath = "/work/repo"),
        )
        val commit = TaskDefinitionId("commit")
        fun gitHive(operation: String) = WorkflowDefinition(
            id = WorkflowDefinitionId("git-hive"),
            name = "Git",
            tasks = listOf(
                TaskDefinition(id = commit, name = "Commit", objective = "Commit", roleId = null, executor = TaskExecutor.RepositoryOperation(operation)),
            ),
        )
        fun gitRun(id: WorkflowRunId) = run(id, updatedAt = 1L).copy(
            taskRuns = mapOf(commit to TaskRun(TaskRunId("${id.value}-commit"), commit, TaskRunStatus.Ready, assignedRoleId = null)),
        )
        val committing = gitHive("commit:Work")
        val turns = LinkedFolderTurns(persistence.inferenceSettings, persistence.runs)

        assertEquals(emptySet(), turns.waiting(linked, committing, gitRun(a)))
        assertEquals(setOf(commit), turns.waiting(linked, committing, gitRun(b)), "the folder is another run's")
        assertEquals(emptySet(), turns.waiting(linked, gitHive("worktree-branch:own"), gitRun(b)), "a worktree is its own folder")

        val reopened = LinkedFolderTurns(persistence.inferenceSettings, persistence.runs)
        assertEquals(setOf(commit), reopened.waiting(linked, committing, gitRun(b)), "a restart does not hand it over")
        reopened.release(a)
        assertEquals(emptySet(), reopened.waiting(linked, committing, gitRun(b)))
        assertEquals(setOf(commit), reopened.waiting(linked, committing, gitRun(a)))
    }
}

/** A provider whose sessions stay open until the test finishes them. */
private class OpenSessions : AgentProvider {
    override val id = ID
    val cancelled = mutableListOf<ProviderRunId>()
    private val sessions = listOf("session-run-a", "session-run-b").associateWith { CompletableDeferred<Unit>() }
    private val never = CompletableDeferred<Unit>()

    fun finish(session: String) {
        sessions.getValue(session).complete(Unit)
    }

    override suspend fun capabilities() = AgentCapabilities(
        supported = setOf(AgentCapability.RepositoryRead, AgentCapability.RepositoryWrite),
    )

    override suspend fun start(request: AgentTaskRequest): AgentRunHandle = AgentRunHandle(ProviderRunId("started-${request.taskRunId.value}"))

    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = flow {
        (sessions[runId.value] ?: never).await()
        emit(AgentEvent.Completed(runId))
    }

    override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted

    override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted

    override suspend fun cancel(runId: ProviderRunId): ProviderActionResult {
        cancelled += runId
        return ProviderActionResult.Accepted
    }

    companion object {
        val ID = AgentProviderId("open-sessions")
    }
}

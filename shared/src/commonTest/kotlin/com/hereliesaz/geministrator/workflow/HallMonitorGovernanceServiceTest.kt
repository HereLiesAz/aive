package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HallMonitorGovernanceServiceTest {
    @Test
    fun passingAntagonistReviewPausesWholeRunAndResumeRestoresExactTaskState() = runTest {
        val fixture = fixture(verdict = "pass")
        val service = HallMonitorGovernanceService(fixture.persistence)

        val paused = service.pauseAfterAntagonistPass(
            state = WorkflowRuntimeState(fixture.run),
            reportArtifactId = fixture.report.id,
            antagonistReviewArtifactId = fixture.review.id,
            sessionGateway = NoOpSessionGateway,
            nowEpochMillis = 50L,
        )

        assertEquals(WorkflowRunStatus.AwaitingHuman, paused.run.status)
        assertTrue(paused.handles.isEmpty())
        val pause = assertNotNull(paused.run.globalPause)
        assertEquals(fixture.report.id, pause.reportArtifactId)
        assertEquals(TaskRunStatus.Completed, paused.run.taskRuns.getValue(fixture.hallTask).status)
        assertEquals(TaskRunStatus.Completed, paused.run.taskRuns.getValue(fixture.reviewTask).status)
        assertEquals(TaskRunStatus.Blocked, paused.run.taskRuns.getValue(fixture.workerTask).status)
        assertEquals(
            HALL_MONITOR_GLOBAL_PAUSE_CODE,
            paused.run.taskRuns.getValue(fixture.workerTask).blockingReason?.code,
        )

        val unresolved = fixture.persistence.approvalGates.unresolved(fixture.run.id)
        assertEquals(2, unresolved.size)
        assertTrue(unresolved.any { it.kind == ApprovalGateKind.HallMonitorOrchestratorReview })
        assertTrue(unresolved.any { it.kind == ApprovalGateKind.HallMonitorHumanReview })

        service.decideOrchestratorReview(paused.run, true, "Proceed", 60L)
        service.decideHumanReview(paused.run, true, "Proceed", 61L)
        val resumed = service.resumeAfterReviews(paused.run, 70L)

        assertNull(resumed.globalPause)
        assertEquals(WorkflowRunStatus.Running, resumed.status)
        val restoredWorker = resumed.taskRuns.getValue(fixture.workerTask)
        assertEquals(TaskRunStatus.Running, restoredWorker.status)
        assertEquals(0.42f, restoredWorker.progress)
        assertEquals("Still working", restoredWorker.progressMessage)
        assertNull(restoredWorker.blockingReason)
        assertEquals(AgentProviderId("provider"), restoredWorker.assignedProviderId)
        assertEquals(ProviderRunId("provider-run"), restoredWorker.providerRunId)
    }

    @Test
    fun orchestratorReviewReconstructsProviderSessionAfterRestart() = runTest {
        val fixture = fixture(verdict = "pass")
        val service = HallMonitorGovernanceService(fixture.persistence)
        val paused = service.pauseAfterAntagonistPass(
            state = WorkflowRuntimeState(fixture.run),
            reportArtifactId = fixture.report.id,
            antagonistReviewArtifactId = fixture.review.id,
            sessionGateway = NoOpSessionGateway,
            nowEpochMillis = 50L,
        )
        val project = Project(
            id = fixture.run.projectId,
            name = "Project",
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        )

        val withReviewSession = service.reconcileOrchestratorReview(
            project = project,
            run = paused.run,
            sessionGateway = NoOpSessionGateway,
            nowEpochMillis = 60L,
        )
        val persistedPause = assertNotNull(withReviewSession.globalPause)
        assertNotNull(persistedPause.orchestratorReviewProviderId)
        assertNotNull(persistedPause.orchestratorReviewProviderRunId)

        val restartedGateway = RecordingReconnectSessionGateway()
        service.reconcileOrchestratorReview(
            project = project,
            run = withReviewSession,
            sessionGateway = restartedGateway,
            nowEpochMillis = 70L,
        )

        val request = assertNotNull(restartedGateway.reconnectedRequest)
        assertEquals(false, request.requirePlanApproval)
        assertEquals(
            setOf(fixture.report.id, fixture.review.id),
            request.contextArtifacts.map { it.id }.toSet(),
        )
        assertEquals(ManagedSessionStatus.Running, restartedGateway.reconnectedStatus)
    }

    @Test
    fun nonPassingAntagonistReviewCannotPauseWorkflow() = runTest {
        val fixture = fixture(verdict = "revise")
        val service = HallMonitorGovernanceService(fixture.persistence)

        val failure = assertFailsWith<IllegalArgumentException> {
            service.pauseAfterAntagonistPass(
                state = WorkflowRuntimeState(fixture.run),
                reportArtifactId = fixture.report.id,
                antagonistReviewArtifactId = fixture.review.id,
                sessionGateway = NoOpSessionGateway,
                nowEpochMillis = 50L,
            )
        }

        assertTrue(failure.message.orEmpty().contains("PASS the Antagonist"))
        assertNull(fixture.persistence.runs.get(fixture.run.id)?.globalPause)
        assertTrue(fixture.persistence.approvalGates.unresolved(fixture.run.id).isEmpty())
    }

    @Test
    fun aPassingReviewNamingTheReportPausesTheRunAutomatically() = runTest {
        val fixture = fixture(verdict = "pass")
        val service = HallMonitorGovernanceService(fixture.persistence)

        val paused = assertNotNull(service.pauseIfApprovedReportReady(WorkflowRuntimeState(fixture.run), NoOpSessionGateway, 50L))

        assertEquals(fixture.report.id, assertNotNull(paused.run.globalPause).reportArtifactId)
    }

    @Test
    fun aPassingReviewThatNamesNoReportDoesNotPauseTheRun() = runTest {
        val fixture = fixture(verdict = "pass")
        val anonymousReview = fixture.review.copy(metadata = mapOf(HALL_MONITOR_REVIEW_VERDICT_METADATA to "pass"))
        val run = fixture.run.copy(
            taskRuns = fixture.run.taskRuns.mapValues { (task, taskRun) ->
                if (task == fixture.reviewTask) taskRun.copy(artifacts = listOf(anonymousReview)) else taskRun
            },
        )
        val service = HallMonitorGovernanceService(fixture.persistence)

        // Which report a review passed is not known, so it cannot approve this one.
        assertNull(service.pauseIfApprovedReportReady(WorkflowRuntimeState(run), NoOpSessionGateway, 50L))
    }

    @Test
    fun resumeRequiresBothReviews() = runTest {
        val fixture = fixture(verdict = "pass")
        val service = HallMonitorGovernanceService(fixture.persistence)
        val paused = service.pauseAfterAntagonistPass(
            state = WorkflowRuntimeState(fixture.run),
            reportArtifactId = fixture.report.id,
            antagonistReviewArtifactId = fixture.review.id,
            sessionGateway = NoOpSessionGateway,
            nowEpochMillis = 50L,
        )

        service.decideOrchestratorReview(paused.run, true, null, 60L)
        val failure = assertFailsWith<IllegalArgumentException> {
            service.resumeAfterReviews(paused.run, 70L)
        }
        assertTrue(failure.message.orEmpty().contains("User review is still pending"))
    }

    @Test
    fun aReportTheKeeperHasRuledOnDoesNotPauseTheResumedRunAgain() = runTest {
        val fixture = fixture(verdict = "pass")
        val service = HallMonitorGovernanceService(fixture.persistence)
        val paused = assertNotNull(service.pauseIfApprovedReportReady(WorkflowRuntimeState(fixture.run), NoOpSessionGateway, 50L))
        service.decideOrchestratorReview(paused.run, false, "No", 60L)
        service.decideHumanReview(paused.run, false, "No", 61L)
        val resumed = service.resumeAfterReviews(paused.run, 70L)

        assertNull(service.pauseIfApprovedReportReady(WorkflowRuntimeState(resumed), NoOpSessionGateway, 80L))
    }

    @Test
    fun pausingCountsAndReleasesTheSessionsItStopsAndKeepsTheOnesThatWouldNot() = runTest {
        for (refuse in listOf(false, true)) {
            val fixture = fixture(verdict = "pass")
            val gateway = StoppingSessionGateway(refuseCancel = refuse)
            val handle = ManagedSessionHandle(TaskRunId("worker-run"), AgentProviderId("provider"), ProviderRunId("provider-run"))

            val paused = HallMonitorGovernanceService(fixture.persistence).pauseAfterAntagonistPass(
                state = WorkflowRuntimeState(fixture.run, mapOf(fixture.workerTask to handle)),
                reportArtifactId = fixture.report.id,
                antagonistReviewArtifactId = fixture.review.id,
                sessionGateway = gateway,
                nowEpochMillis = 50L,
            )

            // Either way the run is paused and stored as paused: a refusal never leaves it half running.
            val stored = assertNotNull(fixture.persistence.runs.get(fixture.run.id))
            assertNotNull(stored.globalPause)
            val worker = stored.taskRuns.getValue(fixture.workerTask)
            assertEquals(TaskRunStatus.Blocked, worker.status)
            if (refuse) {
                assertEquals(setOf(fixture.workerTask), paused.handles.keys)
                assertEquals(ProviderRunId("provider-run"), worker.providerRunId)
                assertTrue(gateway.released.isEmpty())
            } else {
                assertTrue(paused.handles.isEmpty())
                assertNull(worker.providerRunId)
                assertEquals(10L, worker.usage?.inputTokens)
                assertEquals(listOf(handle), gateway.released)
            }
        }
    }

    @Test
    fun theFinishedOrchestratorReviewSessionIsCountedAndReleased() = runTest {
        val fixture = fixture(verdict = "pass")
        val service = HallMonitorGovernanceService(fixture.persistence)
        val project = Project(fixture.run.projectId, "Project", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
        val gateway = StoppingSessionGateway()
        val paused = service.pauseAfterAntagonistPass(
            state = WorkflowRuntimeState(fixture.run),
            reportArtifactId = fixture.report.id,
            antagonistReviewArtifactId = fixture.review.id,
            sessionGateway = gateway,
            nowEpochMillis = 50L,
        )
        val started = service.reconcileOrchestratorReview(project, paused.run, gateway, 60L)

        val decided = service.reconcileOrchestratorReview(project, started, gateway, 70L)

        assertEquals(10L, decided.taskRuns.getValue(fixture.hallTask).usage?.inputTokens)
        assertEquals(decided, fixture.persistence.runs.get(fixture.run.id))
        assertEquals(ProviderRunId("provider-run"), gateway.released.single().providerRunId)
    }

    @Test
    fun aFrozenRunGoesOnByItselfOnceBothReviewsAreDecidedAndNotBefore() = runTest {
        val fixture = fixture(verdict = "pass")
        val service = HallMonitorGovernanceService(fixture.persistence)
        val paused = assertNotNull(service.pauseIfApprovedReportReady(WorkflowRuntimeState(fixture.run), NoOpSessionGateway, 50L)).run
        service.decideOrchestratorReview(paused, false, "No", 60L)

        assertNotNull(service.advance(project(fixture), paused, NoOpSessionGateway, sessionsLeft = false, nowEpochMillis = 61L).globalPause)
        service.decideHumanReview(paused, true, null, 62L)
        assertNotNull(service.advance(project(fixture), paused, NoOpSessionGateway, sessionsLeft = true, nowEpochMillis = 63L).globalPause)
        val resumed = service.advance(project(fixture), paused, NoOpSessionGateway, sessionsLeft = false, nowEpochMillis = 64L)

        assertNull(resumed.globalPause)
        assertEquals(WorkflowRunStatus.Running, resumed.status)
        assertEquals(resumed, fixture.persistence.runs.get(fixture.run.id))
    }

    @Test
    fun aReviewNoSourceCanMakeDoesNotHoldARunTheKeeperHasRuledOn() = runTest {
        val fixture = fixture(verdict = "pass")
        val service = HallMonitorGovernanceService(fixture.persistence)
        val paused = assertNotNull(service.pauseIfApprovedReportReady(WorkflowRuntimeState(fixture.run), NoOpSessionGateway, 50L)).run
        val noSource = object : ManagedSessionGateway by NoOpSessionGateway {
            override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle = error("no Source")
        }

        assertFailsWith<IllegalStateException> { service.advance(project(fixture), paused, noSource, sessionsLeft = false, nowEpochMillis = 60L) }
        assertNotNull(fixture.persistence.runs.get(fixture.run.id)?.globalPause)
        service.decideHumanReview(paused, false, null, 61L)

        assertNull(service.advance(project(fixture), paused, noSource, sessionsLeft = false, nowEpochMillis = 62L).globalPause)
    }

    private fun project(fixture: Fixture) = Project(fixture.run.projectId, "Project", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)

    private class StoppingSessionGateway(private val refuseCancel: Boolean = false) : ManagedSessionGateway {
        val released = mutableListOf<ManagedSessionHandle>()

        override suspend fun resolveProvider(selection: ProviderSelectionRequest): AgentProviderId = AgentProviderId("provider")

        override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle =
            ManagedSessionHandle(request.taskRequest.taskRunId, AgentProviderId("provider"), ProviderRunId("provider-run"))

        override suspend fun status(handle: ManagedSessionHandle): ManagedSessionStatus = ManagedSessionStatus.Completed

        override suspend fun message(handle: ManagedSessionHandle, message: String): ProviderActionResult =
            ProviderActionResult.Accepted

        override suspend fun approvePlan(handle: ManagedSessionHandle): ProviderActionResult = ProviderActionResult.Accepted

        override suspend fun cancel(handle: ManagedSessionHandle): ProviderActionResult =
            if (refuseCancel) ProviderActionResult.Rejected("busy") else ProviderActionResult.Accepted

        override suspend fun artifacts(handle: ManagedSessionHandle): List<ProviderArtifact> = emptyList()

        override suspend fun usageReport(handle: ManagedSessionHandle): ManagedSessionUsage =
            ManagedSessionUsage(inputTokens = 10L, outputTokens = 5L)

        override suspend fun release(handle: ManagedSessionHandle) {
            released += handle
        }
    }

    private suspend fun fixture(verdict: String): Fixture {
        val persistence = InMemoryWorkflowPersistence()
        val hallTask = TaskDefinitionId("hall-monitor")
        val reviewTask = TaskDefinitionId("hall-monitor-antagonist")
        val workerTask = TaskDefinitionId("worker")
        val report = ArtifactRef(
            id = ArtifactId("hall-report"),
            kind = ArtifactKind.HallMonitorReport,
            taskRunId = TaskRunId("hall-run"),
            label = "Nanny report",
            textContent = "{}",
            metadata = mapOf(HALL_MONITOR_REPORT_ID_METADATA to "report-1"),
            createdAtEpochMillis = 10L,
        )
        val review = ArtifactRef(
            id = ArtifactId("hall-review"),
            kind = ArtifactKind.HallMonitorReview,
            taskRunId = TaskRunId("review-run"),
            label = "Antagonist review",
            textContent = "{}",
            metadata = mapOf(
                HALL_MONITOR_REPORT_ID_METADATA to "report-1",
                HALL_MONITOR_REVIEW_VERDICT_METADATA to verdict,
            ),
            createdAtEpochMillis = 20L,
        )
        persistence.artifacts.put(report)
        persistence.artifacts.put(review)

        val run = WorkflowRun(
            id = WorkflowRunId("run"),
            projectId = ProjectId("project"),
            workflowDefinitionId = WorkflowDefinitionId("definition"),
            objective = "Monitor the swarm",
            status = WorkflowRunStatus.Running,
            taskRuns = mapOf(
                hallTask to TaskRun(
                    id = report.taskRunId,
                    taskDefinitionId = hallTask,
                    status = TaskRunStatus.Completed,
                    assignedRoleId = HallMonitorRole.id,
                    artifacts = listOf(report),
                    progress = 1f,
                ),
                reviewTask to TaskRun(
                    id = review.taskRunId,
                    taskDefinitionId = reviewTask,
                    status = TaskRunStatus.Completed,
                    assignedRoleId = BuiltInRoles.Antagonist.id,
                    artifacts = listOf(review),
                    progress = 1f,
                ),
                workerTask to TaskRun(
                    id = TaskRunId("worker-run"),
                    taskDefinitionId = workerTask,
                    status = TaskRunStatus.Running,
                    assignedRoleId = BuiltInRoles.ImplementationEngineer.id,
                    assignedProviderId = AgentProviderId("provider"),
                    providerRunId = ProviderRunId("provider-run"),
                    progress = 0.42f,
                    progressMessage = "Still working",
                ),
            ),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 2L,
        )
        persistence.runs.put(run)
        return Fixture(persistence, run, hallTask, reviewTask, workerTask, report, review)
    }

    private data class Fixture(
        val persistence: InMemoryWorkflowPersistence,
        val run: WorkflowRun,
        val hallTask: TaskDefinitionId,
        val reviewTask: TaskDefinitionId,
        val workerTask: TaskDefinitionId,
        val report: ArtifactRef,
        val review: ArtifactRef,
    )

    private class RecordingReconnectSessionGateway : ManagedSessionGateway {
        var reconnectedRequest: AgentTaskRequest? = null
        var reconnectedStatus: ManagedSessionStatus? = null
        private var status: ManagedSessionStatus = ManagedSessionStatus.Unknown

        override suspend fun resolveProvider(selection: ProviderSelectionRequest): AgentProviderId =
            AgentProviderId("provider")

        override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle =
            error("restart must reconnect the persisted Nanny review session")

        override suspend fun reconnect(
            handle: ManagedSessionHandle,
            initialStatus: ManagedSessionStatus,
            request: AgentTaskRequest,
            providerPlan: String?,
        ) {
            reconnectedRequest = request
            reconnectedStatus = initialStatus
            status = initialStatus
        }

        override suspend fun status(handle: ManagedSessionHandle): ManagedSessionStatus = status

        override suspend fun message(
            handle: ManagedSessionHandle,
            message: String,
        ): ProviderActionResult = ProviderActionResult.Accepted

        override suspend fun approvePlan(handle: ManagedSessionHandle): ProviderActionResult =
            ProviderActionResult.Accepted

        override suspend fun artifacts(handle: ManagedSessionHandle): List<ProviderArtifact> = emptyList()
    }

    private object NoOpSessionGateway : ManagedSessionGateway {
        override suspend fun resolveProvider(selection: ProviderSelectionRequest): AgentProviderId =
            AgentProviderId("provider")

        override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle =
            ManagedSessionHandle(
                taskRunId = request.taskRequest.taskRunId,
                providerId = AgentProviderId("provider"),
                providerRunId = ProviderRunId("provider-run"),
            )

        override suspend fun status(handle: ManagedSessionHandle): ManagedSessionStatus =
            ManagedSessionStatus.Unknown

        override suspend fun message(
            handle: ManagedSessionHandle,
            message: String,
        ): ProviderActionResult = ProviderActionResult.Accepted

        override suspend fun approvePlan(handle: ManagedSessionHandle): ProviderActionResult =
            ProviderActionResult.Accepted

        override suspend fun cancel(handle: ManagedSessionHandle): ProviderActionResult =
            ProviderActionResult.Accepted

        override suspend fun artifacts(handle: ManagedSessionHandle): List<ProviderArtifact> = emptyList()
    }
}

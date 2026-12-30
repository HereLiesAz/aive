package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AcceptanceCriterion
import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.PausedTaskSnapshot
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowGlobalPause
import com.hereliesaz.geministrator.domain.WorkflowGlobalPauseKind
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.isTerminal
import com.hereliesaz.geministrator.events.ExternalRunCancelFailed
import com.hereliesaz.geministrator.memory.memoryRepositoryKey
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.IsolationHint
import com.hereliesaz.geministrator.providers.PromptContext
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.providers.ProviderActionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

const val HALL_MONITOR_REPORT_ID_METADATA: String = "hall-monitor-report-id"
const val HALL_MONITOR_REVIEW_VERDICT_METADATA: String = "hall-monitor-verdict"
const val HALL_MONITOR_REVIEW_PASS: String = "pass"
const val HALL_MONITOR_GLOBAL_PAUSE_CODE: String = "hall-monitor-global-pause"
private const val ORCHESTRATOR_APPROVE = "APPROVE"
private const val ORCHESTRATOR_REJECT = "REJECT"

/**
 * Governs the Hall Monitor's escalation path:
 * Hall Monitor report -> passing Antagonist review -> global resumable pause ->
 * governance-side Orchestrator review + human review -> resume.
 */
class HallMonitorGovernanceService(
    private val persistence: WorkflowPersistence,
    private val gateCoordinator: ApprovalGateCoordinator = ApprovalGateCoordinator(
        persistence.approvalGates,
        RepositoryWorkflowEventSink(persistence.events),
    ),
) {
    data class ReviewGates(
        val orchestrator: ApprovalGate,
        val human: ApprovalGate,
    )

    /** Detect a completed, passing Hall Monitor/Antagonist pair and open the global pause once. */
    suspend fun pauseIfApprovedReportReady(
        state: WorkflowRuntimeState,
        sessionGateway: ManagedSessionGateway,
        nowEpochMillis: Long,
    ): WorkflowRuntimeState? {
        val run = state.run
        if (run.globalPause != null || run.status.isTerminal()) return null
        val hallMonitorRuns = run.taskRuns.values.filter {
            it.assignedRoleId == HallMonitorRole.id && it.status == TaskRunStatus.Completed
        }
        for (hallRun in hallMonitorRuns) {
            // A quarantined report or review passes nothing on, so it cannot open a pause.
            if (hallRun.isQuarantined) continue
            val reports = hallRun.artifacts.filter { it.kind == ArtifactKind.HallMonitorReport }
            for (report in reports) {
                val reportId = report.metadata[HALL_MONITOR_REPORT_ID_METADATA] ?: report.id.value
                val review = run.taskRuns.values
                    .asSequence()
                    .filter { it.assignedRoleId == BuiltInRoles.Antagonist.id && it.status == TaskRunStatus.Completed && !it.isQuarantined }
                    .flatMap { it.artifacts.asSequence() }
                    .firstOrNull { artifact ->
                        artifact.kind in setOf(ArtifactKind.HallMonitorReview, ArtifactKind.Review) &&
                            artifact.metadata[HALL_MONITOR_REVIEW_VERDICT_METADATA]
                                .equals(HALL_MONITOR_REVIEW_PASS, ignoreCase = true) &&
                            // A review that does not name its report passed nothing in particular: it
                            // must not approve whichever report is checked first.
                            artifact.metadata[HALL_MONITOR_REPORT_ID_METADATA] == reportId
                    } ?: continue
                // The keeper has already ruled on this report: a resumed run is not paused for it again.
                val ruled = persistence.approvalGates.get(humanGateId(run, reportId))?.status
                if (ruled == ApprovalGateStatus.Approved || ruled == ApprovalGateStatus.Rejected) continue
                return pauseAfterAntagonistPass(
                    state = state,
                    reportArtifactId = report.id,
                    antagonistReviewArtifactId = review.id,
                    sessionGateway = sessionGateway,
                    nowEpochMillis = nowEpochMillis,
                )
            }
        }
        return null
    }

    suspend fun pauseAfterAntagonistPass(
        state: WorkflowRuntimeState,
        reportArtifactId: ArtifactId,
        antagonistReviewArtifactId: ArtifactId,
        sessionGateway: ManagedSessionGateway,
        nowEpochMillis: Long,
    ): WorkflowRuntimeState {
        val run = state.run
        require(run.globalPause == null) { "Workflow ${run.id.value} is already globally paused" }
        require(!run.status.isTerminal()) { "Terminal workflow ${run.id.value} cannot be paused" }

        val report = requireNotNull(persistence.artifacts.get(reportArtifactId)) {
            "Nanny report artifact ${reportArtifactId.value} does not exist"
        }
        require(report.kind == ArtifactKind.HallMonitorReport) {
            "Artifact ${reportArtifactId.value} is not a Nanny report"
        }
        val reportTaskRun = requireNotNull(run.taskRuns.values.firstOrNull { it.id == report.taskRunId }) {
            "Nanny report does not belong to a task in workflow ${run.id.value}"
        }
        require(reportTaskRun.assignedRoleId == HallMonitorRole.id) {
            "Nanny report must be produced by the Nanny role"
        }
        require(reportTaskRun.status == TaskRunStatus.Completed) {
            "Nanny report task must be completed before review"
        }

        val review = requireNotNull(persistence.artifacts.get(antagonistReviewArtifactId)) {
            "Antagonist review artifact ${antagonistReviewArtifactId.value} does not exist"
        }
        require(review.kind == ArtifactKind.HallMonitorReview || review.kind == ArtifactKind.Review) {
            "Artifact ${antagonistReviewArtifactId.value} is not a Nanny review"
        }
        val reviewTaskRun = requireNotNull(run.taskRuns.values.firstOrNull { it.id == review.taskRunId }) {
            "Antagonist review does not belong to a task in workflow ${run.id.value}"
        }
        require(reviewTaskRun.assignedRoleId == BuiltInRoles.Antagonist.id) {
            "Nanny report must be reviewed by the Antagonist"
        }
        require(reviewTaskRun.status == TaskRunStatus.Completed) {
            "Antagonist review task must be completed before a global pause"
        }

        val reportId = report.metadata[HALL_MONITOR_REPORT_ID_METADATA] ?: reportArtifactId.value
        val reviewedReportId = review.metadata[HALL_MONITOR_REPORT_ID_METADATA]
        require(reviewedReportId == null || reviewedReportId == reportId) {
            "Antagonist review targets report '$reviewedReportId', not '$reportId'"
        }
        require(review.metadata[HALL_MONITOR_REVIEW_VERDICT_METADATA].equals(HALL_MONITOR_REVIEW_PASS, ignoreCase = true)) {
            "Nanny report must PASS the Antagonist before a global pause can open"
        }

        // Sessions this pause stops; their tasks run again as a new attempt when the run resumes.
        val live = state.handles.filterKeys { run.taskRuns[it]?.status?.isTerminal() == false }

        val orchestratorGateId = ApprovalGateId("hall-monitor:orchestrator:${run.id.value}:$reportId")
        val humanGateId = humanGateId(run, reportId)
        val reason = "Nanny report '$reportId' passed Antagonist review and requires Orchestrator and user review."

        val snapshots = run.taskRuns.values
            .filterNot { it.status.isTerminal() }
            .map { taskRun ->
                PausedTaskSnapshot(
                    taskDefinitionId = taskRun.taskDefinitionId,
                    status = taskRun.status,
                    blockingReason = taskRun.blockingReason,
                    progress = taskRun.progress,
                    progressMessage = taskRun.progressMessage,
                    resumeAsRetry = taskRun.taskDefinitionId in live.keys,
                )
            }
        val parkedRuns = run.taskRuns.mapValues { (_, taskRun) ->
            if (taskRun.status.isTerminal()) taskRun else taskRun.copy(
                status = TaskRunStatus.Blocked,
                blockingReason = BlockingReason(HALL_MONITOR_GLOBAL_PAUSE_CODE, reason),
                progressMessage = "Globally paused for Nanny review",
            )
        }
        val pausedRun = run.copy(
            status = WorkflowRunStatus.AwaitingHuman,
            taskRuns = parkedRuns,
            globalPause = WorkflowGlobalPause(
                kind = WorkflowGlobalPauseKind.HallMonitorReview,
                reason = reason,
                reportArtifactId = reportArtifactId,
                antagonistReviewArtifactId = antagonistReviewArtifactId,
                orchestratorGateId = orchestratorGateId,
                humanGateId = humanGateId,
                taskSnapshots = snapshots,
                pausedAtEpochMillis = nowEpochMillis,
            ),
            updatedAtEpochMillis = decisionTime(nowEpochMillis, run),
        )
        // The pause is stored before anything is stopped: a crash or a refusal part-way leaves a paused run
        // whose remaining sessions the coordinator stops (see [WorkflowRuntimeCoordinator.resume]), never a
        // running one with half its sessions gone.
        persistence.runs.put(pausedRun)
        ensureReviewGates(pausedRun, nowEpochMillis)

        val stillRunning = mutableMapOf<TaskDefinitionId, ManagedSessionHandle>()
        var settled = pausedRun
        withContext(NonCancellable) {
            for ((taskId, handle) in state.handles) {
                if (taskId in live) {
                    val refused = sessionGateway.cancelFailure(handle)
                    if (refused != null) {
                        persistence.events.append(
                            ExternalRunCancelFailed(run.id, taskId, handle.providerRunId.value, refused, nowEpochMillis),
                        )
                        stillRunning[taskId] = handle
                        continue
                    }
                }
                settled = settled.afterStoppedSession(persistence, sessionGateway, taskId, handle, nowEpochMillis)
                if (taskId in live) settled = settled.withoutProviderSession(taskId)
            }
        }
        if (settled != pausedRun) persistence.runs.put(settled)
        return WorkflowRuntimeState(run = settled, handles = stillRunning)
    }

    private fun humanGateId(run: WorkflowRun, reportId: String) =
        ApprovalGateId("hall-monitor:human:${run.id.value}:$reportId")

    suspend fun ensureReviewGates(run: WorkflowRun, nowEpochMillis: Long): ReviewGates {
        val pause = requireNotNull(run.globalPause) { "Workflow ${run.id.value} is not globally paused" }
        require(pause.kind == WorkflowGlobalPauseKind.HallMonitorReview) {
            "Workflow ${run.id.value} is paused for ${pause.kind}, not Nanny review"
        }
        val orchestrator = gateCoordinator.open(
            id = pause.orchestratorGateId,
            workflowRunId = run.id,
            taskDefinitionId = null,
            kind = ApprovalGateKind.HallMonitorOrchestratorReview,
            reason = pause.reason,
            requiredRoleId = BuiltInRoles.Orchestrator.id,
            requiresHuman = false,
            nowEpochMillis = nowEpochMillis,
        )
        val human = gateCoordinator.open(
            id = pause.humanGateId,
            workflowRunId = run.id,
            taskDefinitionId = null,
            kind = ApprovalGateKind.HallMonitorHumanReview,
            reason = pause.reason,
            requiresHuman = true,
            nowEpochMillis = nowEpochMillis,
        )
        return ReviewGates(orchestrator, human)
    }

    suspend fun reconcileOrchestratorReview(
        project: Project,
        run: WorkflowRun,
        sessionGateway: ManagedSessionGateway,
        nowEpochMillis: Long,
    ): WorkflowRun {
        val pause = requireNotNull(run.globalPause) { "Workflow ${run.id.value} is not globally paused" }
        val gates = ensureReviewGates(run, nowEpochMillis)
        if (gates.orchestrator.status in setOf(ApprovalGateStatus.Approved, ApprovalGateStatus.Rejected)) return run

        val report = requireNotNull(persistence.artifacts.get(pause.reportArtifactId)) {
            "Paused Nanny report ${pause.reportArtifactId.value} is missing"
        }
        val antagonistReview = requireNotNull(persistence.artifacts.get(pause.antagonistReviewArtifactId)) {
            "Paused Antagonist review ${pause.antagonistReviewArtifactId.value} is missing"
        }
        val taskRunId = orchestratorReviewTaskRunId(run, pause)
        val role = BuiltInRoles.Orchestrator
        val reviewRequest = AgentTaskRequest(
            taskRunId = taskRunId,
            objective = """
                Review the attached Nanny report after its Antagonist pass. Judge whether
                the evidence and counter-evidence justify escalating its recommendations for user
                consideration. Do not implement any recommendation. Your FIRST nonblank line must
                be exactly `VERDICT: APPROVE` or `VERDICT: REJECT`. Then provide concise reasons,
                unresolved counterpoints, and the specific evidence that determined the verdict.
            """.trimIndent(),
            roleInstructions = "$swarmInstructions\n\n${role.instructions}",
            acceptanceCriteria = listOf(
                AcceptanceCriterion("The first nonblank line is VERDICT: APPROVE or VERDICT: REJECT."),
                AcceptanceCriterion("The review addresses both evidence and counter-evidence."),
                AcceptanceCriterion("No model, role, workflow, or memory mutation is performed."),
            ),
            contextArtifacts = listOf(report, antagonistReview),
            repository = project.repository,
            isolationHint = IsolationHint.Repoless,
            requirePlanApproval = false,
            promptContext = PromptContext(
                stablePrefix = listOf(
                    PromptContextBlock("Governance", "Ordinary workflow execution is globally paused."),
                    PromptContextBlock("Role", role.instructions),
                ),
                dynamicContext = listOf(
                    PromptContextBlock("Nanny report", report.textContent.orEmpty()),
                    PromptContextBlock("Antagonist review", antagonistReview.textContent.orEmpty()),
                ),
                cacheNamespace = "${run.id.value}:hall-monitor-orchestrator-review",
            ),
            orchestrationContext = AgentOrchestrationContext(
                projectId = project.id,
                workflowRunId = run.id,
                workflowDefinitionId = run.workflowDefinitionId,
                roleId = role.id,
                parentWorkflowRunIds = run.parentWorkflowRunIds,
                repositoryId = memoryRepositoryKey(project.repository),
            ),
        )

        val providerId = pause.orchestratorReviewProviderId
        val providerRunId = pause.orchestratorReviewProviderRunId
        if (providerId == null || providerRunId == null) {
            val handle = sessionGateway.createSession(
                ManagedSessionRequest(
                    providerSelection = ProviderSelectionRequest(
                        preferredProviderId = role.preferredProviderId,
                        requiredCapabilities = role.capabilitiesRequired,
                        repository = project.repository,
                        failoverAllowed = role.preferredProviderId == null,
                    ),
                    taskRequest = reviewRequest,
                ),
            )
            val next = run.copy(
                globalPause = pause.copy(
                    orchestratorReviewProviderId = handle.providerId,
                    orchestratorReviewProviderRunId = handle.providerRunId,
                ),
                updatedAtEpochMillis = nowEpochMillis,
            )
            persistence.runs.put(next)
            return next
        }

        val handle = ManagedSessionHandle(taskRunId, providerId, providerRunId)
        var status = sessionGateway.status(handle)
        if (status == ManagedSessionStatus.Unknown) {
            sessionGateway.reconnect(
                handle = handle,
                initialStatus = ManagedSessionStatus.Running,
                request = reviewRequest,
                providerPlan = null,
            )
            status = sessionGateway.status(handle)
        }
        val decided = when (status) {
            ManagedSessionStatus.Planning,
            ManagedSessionStatus.AwaitingApproval,
            -> if (sessionGateway.approvePlan(handle) is ProviderActionResult.Rejected) {
                decideOrchestratorReview(
                    run,
                    approved = false,
                    note = "Orchestrator review provider could not proceed with its review plan.",
                    nowEpochMillis = nowEpochMillis,
                )
                true
            } else {
                false
            }

            ManagedSessionStatus.Completed -> {
                val reviewText = sessionGateway.artifacts(handle)
                    .mapNotNull { it.textContent?.trim()?.takeIf(String::isNotEmpty) }
                    .joinToString("\n\n")
                val verdict = parseOrchestratorVerdict(reviewText)
                decideOrchestratorReview(
                    run = run,
                    approved = verdict == ORCHESTRATOR_APPROVE,
                    note = reviewText.ifBlank { "Orchestrator returned no review text." },
                    nowEpochMillis = nowEpochMillis,
                )
                true
            }

            ManagedSessionStatus.Failed -> {
                decideOrchestratorReview(
                    run = run,
                    approved = false,
                    note = "Orchestrator review session failed; recommendations were not approved.",
                    nowEpochMillis = nowEpochMillis,
                )
                true
            }

            ManagedSessionStatus.Running,
            ManagedSessionStatus.Unknown,
            -> false
        }
        if (!decided) return run
        // The review is over: what it spent is counted and the session let go. A session still open
        // (a refused plan) is stopped too.
        val settled = stopOrchestratorReviewSession(
            persistence,
            sessionGateway,
            run,
            stop = status != ManagedSessionStatus.Completed && status != ManagedSessionStatus.Failed,
            nowEpochMillis = nowEpochMillis,
        )
        if (settled !== run) persistence.runs.put(settled)
        return settled
    }

    /**
     * One cycle of a paused run: the Orchestrator's review is followed ([reconcileOrchestratorReview]), and once both reviews
     * are decided the run goes on ([resumeAfterReviews]), whatever they decided. A review that cannot be made (no Source takes
     * it) does not hold a run the user has already ruled on: it is recorded as not approved. While [sessionsLeft] (sessions the
     * pause has not managed to stop) there are, the run stays paused, so no step starts beside its own old session.
     */
    suspend fun advance(
        project: Project,
        run: WorkflowRun,
        sessionGateway: ManagedSessionGateway,
        sessionsLeft: Boolean,
        nowEpochMillis: Long,
    ): WorkflowRun {
        val reviewed = try {
            reconcileOrchestratorReview(project, run, sessionGateway, nowEpochMillis)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            if (!ensureReviewGates(run, nowEpochMillis).human.isDecided) throw failure
            decideOrchestratorReview(run, approved = false, note = "The Orchestrator's review could not be made.", nowEpochMillis = nowEpochMillis)
            stopOrchestratorReviewSession(persistence, sessionGateway, run, stop = true, nowEpochMillis = nowEpochMillis)
        }
        val gates = ensureReviewGates(reviewed, nowEpochMillis)
        if (sessionsLeft || !gates.orchestrator.isDecided || !gates.human.isDecided) return reviewed
        return resumeAfterReviews(reviewed, nowEpochMillis)
    }

    private val ApprovalGate.isDecided: Boolean
        get() = status == ApprovalGateStatus.Approved || status == ApprovalGateStatus.Rejected

    suspend fun decideOrchestratorReview(
        run: WorkflowRun,
        approved: Boolean,
        note: String?,
        nowEpochMillis: Long,
        decidedByRoleId: RoleDefinitionId = BuiltInRoles.Orchestrator.id,
    ): ApprovalGate {
        val pause = requireNotNull(run.globalPause) { "Workflow ${run.id.value} is not globally paused" }
        require(decidedByRoleId == BuiltInRoles.Orchestrator.id) {
            "Nanny Orchestrator review must be decided by the Orchestrator role"
        }
        ensureReviewGates(run, nowEpochMillis)
        return gateCoordinator.decide(
            id = pause.orchestratorGateId,
            approved = approved,
            decidedByRoleId = decidedByRoleId,
            note = note,
            nowEpochMillis = nowEpochMillis,
        )
    }

    suspend fun decideHumanReview(
        run: WorkflowRun,
        approved: Boolean,
        note: String?,
        nowEpochMillis: Long,
    ): ApprovalGate {
        val pause = requireNotNull(run.globalPause) { "Workflow ${run.id.value} is not globally paused" }
        ensureReviewGates(run, nowEpochMillis)
        return gateCoordinator.decide(
            id = pause.humanGateId,
            approved = approved,
            decidedByRoleId = null,
            note = note,
            nowEpochMillis = nowEpochMillis,
        )
    }

    /** Resume after both reviews reach a decision. Recommendations are never applied automatically. */
    suspend fun resumeAfterReviews(run: WorkflowRun, nowEpochMillis: Long): WorkflowRun {
        val pause = requireNotNull(run.globalPause) { "Workflow ${run.id.value} is not globally paused" }
        val gates = ensureReviewGates(run, nowEpochMillis)
        require(gates.orchestrator.status in setOf(ApprovalGateStatus.Approved, ApprovalGateStatus.Rejected)) {
            "Orchestrator review is still pending"
        }
        require(gates.human.status in setOf(ApprovalGateStatus.Approved, ApprovalGateStatus.Rejected)) {
            "User review is still pending"
        }

        val snapshots = pause.taskSnapshots.associateBy { it.taskDefinitionId }
        val restoredRuns = run.taskRuns.mapValues { (taskId, taskRun) ->
            val snapshot = snapshots[taskId] ?: return@mapValues taskRun
            if (snapshot.resumeAsRetry) {
                taskRun.copy(
                    status = TaskRunStatus.Retrying,
                    attempt = taskRun.attempt + 1,
                    assignedProviderId = null,
                    providerRunId = null,
                    externalRunId = null,
                    blockingReason = null,
                    progress = null,
                    progressMessage = "Resuming after Nanny global pause",
                )
            } else {
                taskRun.copy(
                    status = snapshot.status,
                    blockingReason = snapshot.blockingReason,
                    progress = snapshot.progress,
                    progressMessage = snapshot.progressMessage,
                )
            }
        }
        val nextStatus = when {
            restoredRuns.values.all { it.status == TaskRunStatus.Completed } -> WorkflowRunStatus.Completed
            restoredRuns.values.any {
                it.status == TaskRunStatus.AwaitingApproval || it.status == TaskRunStatus.Escalated
            } -> WorkflowRunStatus.AwaitingHuman
            else -> WorkflowRunStatus.Running
        }
        val resumed = run.copy(
            status = nextStatus,
            taskRuns = restoredRuns,
            globalPause = null,
            updatedAtEpochMillis = nowEpochMillis,
        )
        persistence.runs.put(resumed)
        return resumed
    }

    private fun parseOrchestratorVerdict(reviewText: String): String? {
        val first = reviewText.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty) ?: return null
        val value = first.substringAfter("VERDICT:", missingDelimiterValue = "").trim().uppercase()
        return value.takeIf { it == ORCHESTRATOR_APPROVE || it == ORCHESTRATOR_REJECT }
    }
}

private fun orchestratorReviewTaskRunId(run: WorkflowRun, pause: WorkflowGlobalPause) =
    TaskRunId("hall-monitor-orchestrator-review:${run.id.value}:${pause.reportArtifactId.value}")

/**
 * Ends the governance Orchestrator's review session of a paused [run], if one was started: asks the
 * provider to stop it when [stop], counts what it reported on the Nanny report's task (so the spend
 * caps see it), and releases it. Returns [run] unchanged when there was nothing to count; the caller
 * persists a changed one.
 */
internal suspend fun stopOrchestratorReviewSession(
    persistence: WorkflowPersistence,
    sessionGateway: ManagedSessionGateway,
    run: WorkflowRun,
    stop: Boolean,
    nowEpochMillis: Long,
): WorkflowRun {
    val pause = run.globalPause ?: return run
    val providerId = pause.orchestratorReviewProviderId ?: return run
    val providerRunId = pause.orchestratorReviewProviderRunId ?: return run
    val handle = ManagedSessionHandle(orchestratorReviewTaskRunId(run, pause), providerId, providerRunId)
    val reportTaskRunId = persistence.artifacts.get(pause.reportArtifactId)?.taskRunId
    val reportTaskId = run.taskRuns.entries.firstOrNull { it.value.id == reportTaskRunId }?.key ?: return run
    return withContext(NonCancellable) {
        val refused = if (stop) sessionGateway.cancelFailure(handle) else null
        if (refused != null) {
            persistence.events.append(
                ExternalRunCancelFailed(run.id, reportTaskId, providerRunId.value, refused, nowEpochMillis),
            )
            run
        } else {
            run.afterStoppedSession(persistence, sessionGateway, reportTaskId, handle, nowEpochMillis)
        }
    }
}

/** [this] run with what [handle]'s ended session still had to report added to [taskId]; the session is released. */
private suspend fun WorkflowRun.afterStoppedSession(
    persistence: WorkflowPersistence,
    sessionGateway: ManagedSessionGateway,
    taskId: TaskDefinitionId,
    handle: ManagedSessionHandle,
    nowEpochMillis: Long,
): WorkflowRun {
    val usage = recordSessionUsage(persistence, sessionGateway, id, taskId, handle, nowEpochMillis)
    runCatching { sessionGateway.release(handle) }
    val taskRun = taskRuns[taskId] ?: return this
    if (usage == null) return this
    return copy(
        taskRuns = taskRuns + (taskId to taskRun.copy(usage = taskRun.usage.plus(usage))),
        updatedAtEpochMillis = decisionTime(nowEpochMillis, this),
    )
}

/** [this] run with [taskId]'s provider session forgotten: it was stopped, and there is nothing to reconnect. */
internal fun WorkflowRun.withoutProviderSession(taskId: TaskDefinitionId): WorkflowRun {
    val taskRun = taskRuns[taskId] ?: return this
    if (taskRun.providerRunId == null) return this
    return copy(
        taskRuns = taskRuns + (taskId to taskRun.copy(assignedProviderId = null, providerRunId = null)),
        updatedAtEpochMillis = updatedAtEpochMillis + 1,
    )
}

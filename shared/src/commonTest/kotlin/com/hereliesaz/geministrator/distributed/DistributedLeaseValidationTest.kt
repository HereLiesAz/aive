package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RepositoryRef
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
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegration
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.WorkflowGraphValidator
import com.hereliesaz.geministrator.workflow.WorkflowValidationError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DistributedLeaseValidationTest {
    private val repository = RepositoryRef(owner = "az", name = "app")
    private val approvalId = TaskDefinitionId("approve")
    private val pushId = TaskDefinitionId("push")
    private val push = TaskExecutor.RepositoryOperation("push")
    private val fetch = TaskExecutor.RepositoryOperation("fetch")

    private fun definition(
        withApproval: Boolean = true,
        operation: TaskExecutor.RepositoryOperation = push,
    ) = WorkflowDefinition(
        id = WorkflowDefinitionId("wf"),
        name = "Workflow",
        tasks = listOfNotNull(
            TaskDefinition(
                id = approvalId,
                name = "Approve",
                objective = "Approve push",
                roleId = null,
                executor = TaskExecutor.HumanApproval(),
            ).takeIf { withApproval },
            TaskDefinition(
                id = pushId,
                name = "Push",
                objective = "Push the branch",
                roleId = null,
                dependsOn = if (withApproval) setOf(approvalId) else emptySet(),
                executor = TaskExecutor.Distributed(operation, DistributedComputeRequirements()),
            ),
        ),
    )

    private fun taskRun(id: TaskDefinitionId, status: TaskRunStatus) =
        TaskRun(id = TaskRunId(id.value), taskDefinitionId = id, status = status, assignedRoleId = null)

    private fun envelope(
        definition: WorkflowDefinition = definition(),
        approvalStatus: TaskRunStatus = TaskRunStatus.Completed,
        projectRepository: RepositoryRef = repository,
    ): DistributedTaskEnvelope {
        val task = definition.tasks.first { it.id == pushId }
        val runs = buildMap {
            if (definition.tasks.any { it.id == approvalId }) put(approvalId, taskRun(approvalId, approvalStatus))
            put(pushId, taskRun(pushId, TaskRunStatus.Running))
        }
        return DistributedTaskEnvelope(
            leaseId = "lease-1",
            originNodeId = "origin",
            project = Project(ProjectId("p"), "Project", projectRepository, createdAtEpochMillis = 0, updatedAtEpochMillis = 0),
            definition = definition,
            run = WorkflowRun(
                id = WorkflowRunId("run"),
                projectId = ProjectId("p"),
                workflowDefinitionId = definition.id,
                objective = "Ship",
                status = WorkflowRunStatus.Running,
                taskRuns = runs,
                createdAtEpochMillis = 0,
                updatedAtEpochMillis = 0,
            ),
            task = task,
            taskRun = runs.getValue(pushId),
            delegatedExecutor = (task.executor as TaskExecutor.Distributed).delegate,
            requirements = DistributedComputeRequirements(),
            submittedAtEpochMillis = 0,
        )
    }

    private class RecordingIntegration : TaskExecutorIntegration {
        var dispatched = 0
        override fun supports(executor: TaskExecutor) = executor is TaskExecutor.RepositoryOperation
        override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
            dispatched += 1
            return TaskExecutorExecution(status = TaskRunStatus.Completed)
        }
        override suspend fun reconcile(context: TaskExecutorContext) = dispatch(context)
    }

    private val originKey = "origin-key"

    /** The same lease as its origin would send it after a person approved [approved] there. */
    private fun signed(envelope: DistributedTaskEnvelope, approved: DistributedTaskEnvelope = envelope, key: String = originKey): DistributedTaskEnvelope {
        val approvals = LeaseApprovals("origin", FakeApprovalSigner(key), InMemorySignedApprovalLedger())
        approvals.record(approved.definition, approved.run.copy(repositorySnapshot = approved.project.repository), approvalId, nowEpochMillis = 0)
        return envelope.copy(
            requirements = DistributedComputeRequirements(requiredNodeIds = setOf("worker")),
            approvals = approvals.approvals(approved.run.id),
        )
    }

    private fun refusal(envelope: DistributedTaskEnvelope): String? =
        leaseApprovalRefusal(envelope) { message, signature -> FakeSealedLeaseCrypto.verify(originKey, message, signature) }

    private fun runner(integration: RecordingIntegration, trusted: List<RepositoryRef> = listOf(repository)) =
        SystemExecutorDistributedWorkloadRunner(
            approvalRefusal = ::refusal,
            integrations = TaskExecutorIntegrationRegistry(listOf(integration)),
            nowEpochMillis = { 0 },
            pollIntervalMillis = 1,
            trustedRepositories = { trusted },
        )

    @Test
    fun validatorRequiresApprovalForDistributedRepositoryMutation() {
        val errors = WorkflowGraphValidator.validate(definition(withApproval = false))
        assertTrue(errors.any { it is WorkflowValidationError.MissingRepositoryMutationApproval })
        assertTrue(WorkflowGraphValidator.validate(definition()).isEmpty())
    }

    @Test
    fun readOnlyLeaseForLinkedRepositoryRuns() = runBlocking<Unit> {
        val integration = RecordingIntegration()
        val result = runner(integration).run(envelope(definition = definition(withApproval = false, operation = fetch))) {}

        assertEquals(TaskRunStatus.Completed, result.status)
        assertEquals(1, integration.dispatched)
    }

    @Test
    fun mutationIsRefusedEvenWithAnApprovalTheEnvelopeClaimsCompleted() = runBlocking<Unit> {
        // The envelope's own run says the approval gate completed; a pool member can forge that.
        val integration = RecordingIntegration()
        val result = runner(integration).run(envelope(approvalStatus = TaskRunStatus.Completed)) {}

        assertEquals(TaskRunStatus.Failed, result.status)
        assertContains(result.failureMessage.orEmpty(), "remote workers run only read-only operations")
        assertEquals(0, integration.dispatched)
    }

    @Test
    fun aMutationRunsWithAnApprovalItsOriginSigned() = runBlocking<Unit> {
        val integration = RecordingIntegration()
        val result = runner(integration).run(signed(envelope())) {}

        assertEquals(null, result.failureMessage)
        assertEquals(1, integration.dispatched)
        // The signature never widens where the device's credentials may be used.
        val elsewhere = runner(integration, trusted = emptyList()).run(signed(envelope())) {}
        assertContains(elsewhere.failureMessage.orEmpty(), "not linked to a project on this device")
        assertEquals(1, integration.dispatched)
    }

    @Test
    fun anApprovalCoversOnlyExactlyWhatWasApproved() {
        val lease = envelope()
        assertEquals(null, refusal(signed(lease)))
        assertContains(refusal(signed(lease, key = "another-key")).orEmpty(), "not signed by the device that sent it")

        val otherWork = envelope(definition = definition(operation = TaskExecutor.RepositoryOperation("merge")))
        assertContains(refusal(signed(otherWork, approved = lease)).orEmpty(), "changed after it was approved")
        val otherRepository = envelope(projectRepository = RepositoryRef(owner = "az", name = "other"))
        assertContains(refusal(signed(otherRepository, approved = lease)).orEmpty(), "another repository")
        val otherRun = lease.copy(run = lease.run.copy(id = WorkflowRunId("run-2")))
        assertContains(refusal(signed(otherRun, approved = lease)).orEmpty(), "something else")
        assertContains(refusal(signed(lease).copy(originNodeId = "someone")).orEmpty(), "another device")
        assertContains(refusal(signed(lease).copy(requirements = DistributedComputeRequirements())).orEmpty(), "one named device")
        assertContains(refusal(signed(lease).copy(approvals = emptyList())).orEmpty(), "no signed approval")
    }

    @Test
    fun outputSwappedAfterTheApprovalIsRefused() {
        val artifact = ArtifactRef(
            id = ArtifactId("a"), taskRunId = TaskRunId(approvalId.value), kind = ArtifactKind.CodeChange, label = "proposal",
            textContent = "approved text", createdAtEpochMillis = 0,
        )
        fun with(text: String) = envelope().let { lease ->
            val gate = lease.run.taskRuns.getValue(approvalId).copy(artifacts = listOf(artifact.copy(textContent = text)))
            lease.copy(run = lease.run.copy(taskRuns = lease.run.taskRuns + (approvalId to gate)))
        }
        assertEquals(null, refusal(signed(with("approved text"))))
        assertContains(refusal(signed(with("other text"), approved = with("approved text"))).orEmpty(), "changed after it was approved")
    }

    @Test
    fun theStoredApprovalSurvivesARestartAndTheWire() {
        val settings = com.russhwolf.settings.MapSettings()
        val lease = signed(envelope())
        SettingsSignedApprovalLedger(settings).record(lease.approvals.single())
        val kept = SettingsSignedApprovalLedger(settings).approvals(WorkflowRunId("run"))
        val json = RelayDistributedComputeClient.defaultJson
        val received = json.decodeFromString(
            DistributedTaskEnvelope.serializer(),
            json.encodeToString(DistributedTaskEnvelope.serializer(), lease.copy(approvals = kept)),
        )
        assertEquals(null, refusal(received))
    }

    @Test
    fun leaseWithPendingApprovalIsRefused() = runBlocking<Unit> {
        val integration = RecordingIntegration()
        val result = runner(integration).run(envelope(approvalStatus = TaskRunStatus.AwaitingApproval)) {}

        assertEquals(TaskRunStatus.Failed, result.status)
        assertEquals(0, integration.dispatched)
    }

    @Test
    fun leaseWithoutApprovalGateIsRefused() = runBlocking<Unit> {
        val integration = RecordingIntegration()
        val result = runner(integration).run(envelope(definition = definition(withApproval = false))) {}

        assertEquals(TaskRunStatus.Failed, result.status)
        assertEquals(0, integration.dispatched)
    }

    @Test
    fun aLeaseTakenAwayStopsTheWorkItStarted() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val cancelled = mutableListOf<String?>()
        val endless = object : TaskExecutorIntegration {
            override fun supports(executor: TaskExecutor) = executor is TaskExecutor.RepositoryOperation
            override suspend fun dispatch(context: TaskExecutorContext) =
                TaskExecutorExecution(status = TaskRunStatus.Running, externalRunId = "remote-1")
            override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution {
                started.complete(Unit)
                return TaskExecutorExecution(status = TaskRunStatus.Running, externalRunId = "remote-1")
            }
            override suspend fun cancel(context: TaskExecutorContext) {
                cancelled += context.taskRun.externalRunId
            }
        }
        val runner = SystemExecutorDistributedWorkloadRunner(
            integrations = TaskExecutorIntegrationRegistry(listOf(endless)),
            nowEpochMillis = { 0 },
            pollIntervalMillis = 1,
            trustedRepositories = { listOf(repository) },
        )

        val running = launch { runner.run(envelope(definition = definition(withApproval = false, operation = fetch))) {} }
        started.await()
        running.cancelAndJoin()

        assertEquals(listOf<String?>("remote-1"), cancelled)
    }

    @Test
    fun leaseForRepositoryNotLinkedOnThisDeviceIsRefused() = runBlocking<Unit> {
        val integration = RecordingIntegration()
        val result = runner(integration).run(
            envelope(
                definition = definition(withApproval = false, operation = fetch),
                projectRepository = RepositoryRef(owner = "someone-else", name = "app"),
            ),
        ) {}

        assertEquals(TaskRunStatus.Failed, result.status)
        assertContains(result.failureMessage.orEmpty(), "not linked to a project on this device")
        assertEquals(0, integration.dispatched)
    }
}

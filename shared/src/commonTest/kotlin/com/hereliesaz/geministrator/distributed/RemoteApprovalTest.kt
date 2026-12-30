package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import com.hereliesaz.geministrator.workflow.ManagedSessionGateway
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import com.hereliesaz.geministrator.workflow.ProviderSelectionRequest
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.WorkflowEngine
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** From a person's approval on this device to a lease another device can check. */
class RemoteApprovalTest {
    private class CapturingGateway : DistributedComputeGateway {
        val submitted = mutableListOf<DistributedTaskEnvelope>()
        override val localNodeId = "origin"
        override fun isAvailable() = true
        override fun leaseState(leaseId: String): DistributedLeaseState? = null
        override suspend fun submit(envelope: DistributedTaskEnvelope) {
            submitted += envelope
        }
        override suspend fun cancel(leaseId: String, reason: String?) = Unit
    }

    private object NoSessions : ManagedSessionGateway {
        override suspend fun resolveProvider(selection: ProviderSelectionRequest) = AgentProviderId("provider")
        override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle = error("no agent task")
        override suspend fun status(handle: ManagedSessionHandle) = ManagedSessionStatus.Unknown
        override suspend fun message(handle: ManagedSessionHandle, message: String) = ProviderActionResult.Accepted
        override suspend fun approvePlan(handle: ManagedSessionHandle) = ProviderActionResult.Accepted
        override suspend fun artifacts(handle: ManagedSessionHandle) = emptyList<ProviderArtifact>()
    }

    private val approve = TaskDefinitionId("approve")
    private val push = TaskDefinitionId("push")
    private val project = Project(
        ProjectId("project"), "Project", RepositoryRef(owner = "az", name = "app"), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )

    private fun definition(requiredNodeIds: Set<String> = setOf("worker")) = WorkflowDefinition(
        id = WorkflowDefinitionId("remote-push"),
        name = "Remote push",
        tasks = listOf(
            TaskDefinition(id = approve, name = "Approve", objective = "Approve", roleId = null, executor = TaskExecutor.HumanApproval()),
            TaskDefinition(
                id = push, name = "Push", objective = "Push", roleId = null, dependsOn = setOf(approve),
                executor = TaskExecutor.Distributed(
                    TaskExecutor.RepositoryOperation("push"),
                    DistributedComputeRequirements(requiredNodeIds = requiredNodeIds),
                ),
            ),
        ),
    )

    private fun run(definition: WorkflowDefinition): WorkflowRun = WorkflowRunFactory.create(
        definition = definition,
        workflowRunId = WorkflowRunId("run"),
        projectId = project.id,
        objective = "Ship",
        nowEpochMillis = 1L,
        taskRunIdFactory = { TaskRunId("run-${it.value}") },
    ).let { created ->
        // As it stands when the person is asked.
        val waiting = created.taskRuns.getValue(approve).copy(status = TaskRunStatus.AwaitingApproval)
        created.copy(
            status = WorkflowRunStatus.Running,
            repositorySnapshot = project.repository,
            taskRuns = created.taskRuns + (approve to waiting),
        )
    }

    private suspend fun DistributedComputeExecutorIntegration.send(definition: WorkflowDefinition, run: WorkflowRun): TaskExecutorExecution {
        val task = definition.tasks.first { it.id == push }
        return dispatch(TaskExecutorContext(project, definition, run, task, run.taskRuns.getValue(push), checkNotNull(task.executor), 10L))
    }

    @Test
    fun approvingAStepSignsItForTheDeviceThatWillMakeTheChange() = runBlocking<Unit> {
        val gateway = CapturingGateway()
        val approvals = LeaseApprovals("origin", FakeApprovalSigner("key"), InMemorySignedApprovalLedger())
        val integration = DistributedComputeExecutorIntegration(gateway, approvals = approvals)
        val registry = TaskExecutorIntegrationRegistry(listOf(integration))
        val engine = WorkflowEngine(NoSessions, BuiltInRoles.all, onHumanApproval = registry::recordHumanApproval)
        val definition = definition()

        val approved = engine.completeHumanApprovalTask(definition, run(definition), approve, nowEpochMillis = 5L)
        assertEquals(TaskRunStatus.Running, integration.send(definition, approved).status)

        val sent = gateway.submitted.single()
        assertEquals(null, leaseApprovalRefusal(sent) { message, signature -> FakeSealedLeaseCrypto.verify("key", message, signature) })
    }

    @Test
    fun aChangeWithNoSignedApprovalOrNoNamedDeviceIsNotSent() = runBlocking<Unit> {
        val gateway = CapturingGateway()
        val approvals = LeaseApprovals("origin", FakeApprovalSigner("key"), InMemorySignedApprovalLedger())
        val integration = DistributedComputeExecutorIntegration(gateway, approvals = approvals)

        val unsigned = integration.send(definition(), run(definition()))
        assertEquals(TaskRunStatus.Failed, unsigned.status)
        assertContains(unsigned.progressMessage.orEmpty(), "did not sign the approval")

        val anywhere = definition(requiredNodeIds = emptySet())
        approvals.record(anywhere, run(anywhere), approve, nowEpochMillis = 5L)
        val unnamed = integration.send(anywhere, run(anywhere))
        assertEquals(TaskRunStatus.Failed, unnamed.status)
        assertContains(unnamed.progressMessage.orEmpty(), "one named device")
        assertEquals(0, gateway.submitted.size)
    }

    @Test
    fun aSignerThatFailsDoesNotUndoTheApproval() = runBlocking<Unit> {
        val broken = object : ComputeNodeSigner {
            override val publicKey = "key"
            override fun sign(message: ByteArray): ByteArray = error("the key store is locked")
        }
        val integration = DistributedComputeExecutorIntegration(
            CapturingGateway(),
            approvals = LeaseApprovals("origin", broken, InMemorySignedApprovalLedger()),
        )
        val registry = TaskExecutorIntegrationRegistry(listOf(integration))
        val definition = definition()

        val approved = WorkflowEngine(NoSessions, BuiltInRoles.all, onHumanApproval = registry::recordHumanApproval)
            .completeHumanApprovalTask(definition, run(definition), approve, nowEpochMillis = 5L)

        assertEquals(TaskRunStatus.Completed, approved.taskRuns.getValue(approve).status)
    }
}

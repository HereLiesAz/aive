package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import com.hereliesaz.geministrator.workflow.ManagedSessionGateway
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import com.hereliesaz.geministrator.workflow.ProviderSelectionRequest
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.WorkflowEngine
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeCoordinator
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeState
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** A task sent whole whose lease the relay lost fails once and is not sent again: it may already have had its effects. */
class LostLeaseTest {
    private class ForgetfulGateway : DistributedComputeGateway {
        var submitted = 0
        var lost = false
        override val localNodeId = "origin"
        override fun isAvailable() = true
        override fun leaseState(leaseId: String): DistributedLeaseState? = null
        override fun isLeaseGone(leaseId: String) = lost
        override suspend fun submit(envelope: DistributedTaskEnvelope) {
            submitted++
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

    @Test
    fun aDeploymentTheRelayForgotIsNotDeployedAgain() = runBlocking<Unit> {
        val deploy = TaskDefinitionId("deploy")
        val project = Project(ProjectId("project"), "Project", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
        // The default retry policy would try a failed step twice.
        val definition = WorkflowDefinition(
            id = WorkflowDefinitionId("remote-deploy"),
            name = "Remote deploy",
            tasks = listOf(
                TaskDefinition(
                    id = deploy,
                    name = "Deploy",
                    objective = "Deploy the build",
                    roleId = null,
                    executor = TaskExecutor.Distributed(TaskExecutor.Deployment("production"), DistributedComputeRequirements()),
                ),
            ),
        )
        val gateway = ForgetfulGateway()
        val persistence = InMemoryWorkflowPersistence()
        val coordinator = WorkflowRuntimeCoordinator(
            persistence = persistence,
            engine = WorkflowEngine(NoSessions, BuiltInRoles.all, eventSink = RepositoryWorkflowEventSink(persistence.events)),
            sessionGateway = NoSessions,
            executorIntegrations = TaskExecutorIntegrationRegistry(listOf(DistributedComputeExecutorIntegration(gateway))),
        )
        var state = WorkflowRuntimeState(
            WorkflowRunFactory.create(
                definition = definition,
                workflowRunId = WorkflowRunId("run"),
                projectId = project.id,
                objective = "Ship",
                nowEpochMillis = 1L,
                taskRunIdFactory = { TaskRunId("run-${it.value}") },
            ),
        )
        suspend fun cycle(now: Long) {
            state = coordinator.cycle(project, definition, state, now, { _, _, _ -> ArtifactId("artifact") })
        }

        cycle(10L)
        gateway.lost = true
        repeat(3) { cycle(100_000L * (it + 1)) }

        val taskRun = state.run.taskRuns.getValue(deploy)
        assertEquals(TaskRunStatus.Failed, taskRun.status)
        assertEquals(1, taskRun.attempt)
        assertEquals(RELAY_LEASE_LOST, taskRun.blockingReason?.code)
        assertEquals(1, gateway.submitted)
    }
}

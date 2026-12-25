package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ScriptLanguage
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkSlice
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegration
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitComputeTest {
    private val script = TaskExecutor.Script(ScriptLanguage.JavaScript, "return {}", ScriptRunner.LocalSandbox)
    private val inputId = TaskDefinitionId("input")
    private val taskId = TaskDefinitionId("work")

    private class FakeGateway(private val peers: List<String>) : DistributedComputeGateway {
        val submitted = mutableListOf<DistributedTaskEnvelope>()
        val cancelled = mutableListOf<String>()
        val states = mutableMapOf<String, DistributedLeaseState>()
        /** Set once the relay has replayed what it holds: from then on a lease with no state is gone. */
        var replayed = false
        override val localNodeId = "origin"
        override fun isLeaseGone(leaseId: String) = replayed && leaseId !in states
        override fun isAvailable() = true
        override fun leaseState(leaseId: String) = states[leaseId]
        override suspend fun submit(envelope: DistributedTaskEnvelope) {
            submitted += envelope
        }
        override suspend fun cancel(leaseId: String, reason: String?) {
            cancelled += leaseId
        }
        override fun eligiblePeers(requirements: DistributedComputeRequirements, executorKind: String) = peers
    }

    /** Returns one artifact per slice, numbered from zero as each device would. */
    private class SliceScript : TaskExecutorIntegration {
        val slices = mutableListOf<WorkSlice?>()
        override fun supports(executor: TaskExecutor) = executor is TaskExecutor.Script
        override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
            slices += context.slice
            return TaskExecutorExecution(
                status = TaskRunStatus.Completed,
                artifacts = listOf(artifact(context.taskRun.id, "local")),
            )
        }
        override suspend fun reconcile(context: TaskExecutorContext) = dispatch(context)
    }

    private fun context(slices: Int = 3): TaskExecutorContext {
        val executor = TaskExecutor.Distributed(script, slices = slices)
        val input = TaskDefinition(id = inputId, name = "Input", objective = "Make input", roleId = null, executor = script)
        val task = TaskDefinition(
            id = taskId,
            name = "Work",
            objective = "Do the work",
            roleId = null,
            dependsOn = setOf(inputId),
            executor = executor,
        )
        val inputRun = TaskRun(
            id = TaskRunId("input-run"),
            taskDefinitionId = inputId,
            status = TaskRunStatus.Completed,
            assignedRoleId = null,
            artifacts = listOf(artifact(TaskRunId("input-run"), "rows")),
        )
        val taskRun = TaskRun(id = TaskRunId("work-run"), taskDefinitionId = taskId, status = TaskRunStatus.Running, assignedRoleId = null)
        val definition = WorkflowDefinition(id = WorkflowDefinitionId("wf"), name = "Workflow", tasks = listOf(input, task))
        return TaskExecutorContext(
            project = Project(ProjectId("p"), "Project", createdAtEpochMillis = 0, updatedAtEpochMillis = 0),
            definition = definition,
            run = WorkflowRun(
                id = WorkflowRunId("run"),
                projectId = ProjectId("p"),
                workflowDefinitionId = definition.id,
                objective = "Split",
                status = WorkflowRunStatus.Running,
                taskRuns = mapOf(inputId to inputRun, taskId to taskRun),
                createdAtEpochMillis = 0,
                updatedAtEpochMillis = 0,
            ),
            task = task,
            taskRun = taskRun,
            executor = executor,
            nowEpochMillis = 1,
        )
    }

    private fun TaskExecutorContext.withExternalRunId(id: String?) = copy(taskRun = taskRun.copy(externalRunId = id))

    private fun integration(gateway: FakeGateway, local: SliceScript) =
        // Unconfined: a slice that does not suspend has finished by the time it is first looked at.
        DistributedComputeExecutorIntegration(gateway, TaskExecutorIntegrationRegistry(listOf(local)), CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun oneSliceRunsHereAndEachOtherGoesToItsOwnDevice() = runBlocking<Unit> {
        val gateway = FakeGateway(listOf("desk", "phone"))
        val local = SliceScript()
        val execution = integration(gateway, local).dispatch(context())

        assertEquals(TaskRunStatus.Running, execution.status)
        assertEquals(listOf<WorkSlice?>(WorkSlice(0, 3)), local.slices)
        assertEquals(listOf<WorkSlice?>(WorkSlice(1, 3), WorkSlice(2, 3)), gateway.submitted.map { it.slice })
        assertEquals(listOf(setOf("desk"), setOf("phone")), gateway.submitted.map { it.requirements.requiredNodeIds })
        assertEquals(2, gateway.submitted.map { it.leaseId }.distinct().size)
        // A slice needs what it divides.
        assertEquals(1, gateway.submitted.first().run.taskRuns.getValue(inputId).artifacts.size)
    }

    @Test
    fun theTaskCompletesWithEverySlicesArtifactsInOrder() = runBlocking<Unit> {
        val gateway = FakeGateway(listOf("desk", "phone"))
        val integration = integration(gateway, SliceScript())
        val dispatched = integration.dispatch(context())
        gateway.submitted.forEachIndexed { index, envelope ->
            gateway.states[envelope.leaseId] = DistributedLeaseState(
                leaseId = envelope.leaseId,
                phase = DistributedLeasePhase.Completed,
                artifacts = listOf(artifact(TaskRunId("work-run"), "remote$index")),
            )
        }

        val done = integration.reconcile(context().withExternalRunId(dispatched.externalRunId))

        assertEquals(TaskRunStatus.Completed, done.status)
        assertEquals(listOf("local", "remote0", "remote1"), done.artifacts.map { it.label })
        assertEquals(3, done.artifacts.map { it.id }.distinct().size)
        assertEquals(listOf("1/3", "2/3", "3/3"), done.artifacts.map { it.metadata["slice"] })
    }

    @Test
    fun oneFailedSliceFailsTheTaskAndCancelsTheRest() = runBlocking<Unit> {
        val gateway = FakeGateway(listOf("desk", "phone"))
        val integration = integration(gateway, SliceScript())
        val dispatched = integration.dispatch(context())
        val (first, second) = gateway.submitted.map { it.leaseId }
        gateway.states[first] = DistributedLeaseState(leaseId = first, phase = DistributedLeasePhase.Failed, failureMessage = "boom")

        val failed = integration.reconcile(context().withExternalRunId(dispatched.externalRunId))

        assertEquals(TaskRunStatus.Failed, failed.status)
        assertContains(failed.progressMessage.orEmpty(), "Slice 2/3: boom")
        assertEquals(listOf(second), gateway.cancelled)
    }

    @Test
    fun aLocalSliceStillRunningDoesNotHoldUpTheDispatch() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        val slow = object : TaskExecutorIntegration {
            override fun supports(executor: TaskExecutor) = executor is TaskExecutor.Script
            override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
                release.await()
                return TaskExecutorExecution(status = TaskRunStatus.Completed)
            }
            override suspend fun reconcile(context: TaskExecutorContext) = dispatch(context)
        }
        val gateway = FakeGateway(listOf("desk"))
        val integration = DistributedComputeExecutorIntegration(
            gateway, TaskExecutorIntegrationRegistry(listOf(slow)), CoroutineScope(Dispatchers.Unconfined),
        )

        val dispatched = integration.dispatch(context(slices = 2))
        assertEquals(TaskRunStatus.Running, dispatched.status)

        release.complete(Unit)
        val after = integration.reconcile(context(slices = 2).withExternalRunId(dispatched.externalRunId))
        assertEquals("1 of 2 slices done", after.progressMessage)
    }

    @Test
    fun withNoPairedDeviceOnlineTheTaskIsSentWhole() = runBlocking<Unit> {
        val gateway = FakeGateway(emptyList())
        val local = SliceScript()
        integration(gateway, local).dispatch(context())

        assertNull(gateway.submitted.single().slice)
        assertTrue(local.slices.isEmpty())
    }

    @Test
    fun aSliceTheRelayNoLongerHoldsRunsHereAfterARestart() = runBlocking<Unit> {
        // Slice 1 was taken over from a device that left, so its lease was cancelled; then the app restarted.
        val gateway = FakeGateway(emptyList())
        val local = SliceScript()
        val restarted = integration(gateway, local)
        val resumed = context(slices = 2).withExternalRunId("split:2:L:distributed:abc")

        val waiting = restarted.reconcile(resumed)
        assertEquals(TaskRunStatus.Running, waiting.status)
        assertEquals(listOf<WorkSlice?>(WorkSlice(0, 2)), local.slices)

        gateway.replayed = true
        val done = restarted.reconcile(resumed)

        assertEquals(TaskRunStatus.Completed, done.status)
        assertEquals(listOf<WorkSlice?>(WorkSlice(0, 2), WorkSlice(1, 2)), local.slices)
        assertTrue(gateway.cancelled.isEmpty())
    }

    @Test
    fun aGoneSliceFailsTheTaskWhereThisDeviceCannotRunIt() = runBlocking<Unit> {
        val gateway = FakeGateway(emptyList()).apply { replayed = true }
        val integration = DistributedComputeExecutorIntegration(gateway)

        val failed = integration.reconcile(context(slices = 2).withExternalRunId("split:2:R:distributed:abc"))

        assertEquals(TaskRunStatus.Failed, failed.status)
        assertContains(failed.progressMessage.orEmpty(), "no longer holds this slice")
    }

    @Test
    fun onlyALocalSandboxScriptCanBeSplit() {
        assertFailsWith<IllegalArgumentException> { TaskExecutor.Distributed(TaskExecutor.TestRunner(), slices = 2) }
    }

    @Test
    fun aWorkerRefusesMoreSlicesThanTheTaskDeclares() = runBlocking<Unit> {
        val context = context(slices = 2)
        val runner = SystemExecutorDistributedWorkloadRunner(
            integrations = TaskExecutorIntegrationRegistry(listOf(SliceScript())),
            nowEpochMillis = { 0 },
        )
        val result = runner.run(
            DistributedTaskEnvelope(
                leaseId = "lease",
                originNodeId = "origin",
                project = context.project,
                definition = context.definition,
                run = context.run,
                task = context.task,
                taskRun = context.taskRun,
                delegatedExecutor = script,
                requirements = DistributedComputeRequirements(),
                submittedAtEpochMillis = 0,
                slice = WorkSlice(0, 3),
            ),
        ) {}

        assertEquals(TaskRunStatus.Failed, result.status)
        assertContains(result.failureMessage.orEmpty(), "does not declare that many slices")
    }

    private companion object {
        fun artifact(taskRunId: TaskRunId, label: String) = ArtifactRef(
            id = ArtifactId("${taskRunId.value}:0"),
            kind = ArtifactKind.CommandOutput,
            taskRunId = taskRunId,
            label = label,
            textContent = label,
            createdAtEpochMillis = 0,
        )
    }
}

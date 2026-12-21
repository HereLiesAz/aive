package com.hereliesaz.aive

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.launchOrchestratedWorkflow
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep
import com.hereliesaz.geministrator.orchestration.OrchestrationPlan
import com.hereliesaz.geministrator.orchestration.OrchestrationPacket
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.inference.BlueprintCompoundInferenceFabric
import com.hereliesaz.geministrator.inference.InferenceGenealogyGovernanceRuntime
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.AgentProviderRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

class AndroidWorkflowLifecycleSmokeTest {
    @Test
    fun androidObjectiveLaunchPlansMaterializesAndDispatches() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val provider = AndroidLifecycleProvider()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val packets = mutableListOf<OrchestrationPacket>()
        val planner = object : OrchestrationAgentRuntime {
            override suspend fun plan(packet: OrchestrationPacket): OrchestrationPlan {
                packets += packet
                return OrchestrationPlan(
                    listOf(
                        OrchestrationPlanStep(
                            id = "implementation",
                            name = "Implement objective",
                            objective = "Implement the requested Android objective",
                            roleId = BuiltInRoles.ImplementationEngineer.id.value,
                        ),
                    ),
                )
            }

            override suspend fun repair(packet: OrchestrationPacket): OrchestrationPlan = plan(packet)
        }
        val runtime = ApplicationRuntime.create(
            providers = listOf(provider),
            scope = scope,
            persistence = persistence,
            providerRegistry = AgentProviderRegistry(
                providers = listOf(provider),
                inferenceFabric = BlueprintCompoundInferenceFabric(),
                genealogyGovernance = InferenceGenealogyGovernanceRuntime(),
                // Without this the registry's own stores (peer mail, specialist profiles) open the device's Settings, which needs
                // an Android Context that a JVM unit test does not have. The app's own registry is given the same store.
                inferenceSettings = persistence.inferenceSettings,
            ),
        )

        try {
            runtime.launchOrchestratedWorkflow(
                projectName = " Android objective proof ",
                objective = " Implement the requested objective ",
                orchestrationRuntime = planner,
            )

            withTimeoutOrNull(10_000L) {
                while (provider.startedTaskIds.isEmpty()) delay(25L)
            } ?: fail("No provider session started. ${describe(runtime.state.value)}")

            val packet = packets.single()
            assertEquals("Implement the requested objective", packet.objective)
            assertTrue(
                BuiltInRoles.ImplementationEngineer.id.value in packet.availableAgents.map { it.id },
                "Implementation Engineer must be offered to the planner when the provider can staff it",
            )

            val live = assertIs<ApplicationRuntimeState.Live>(runtime.state.value)
            val project = persistence.projects.get(live.presentation.run.projectId)
                ?: error("Objective launch project was not persisted")
            assertEquals("Android objective proof", project.name)
            assertEquals("Implement the requested objective", live.presentation.run.objective)
            assertTrue(
                live.presentation.definition.tasks.any { it.id == TaskDefinitionId("implementation") },
                "The planned implementation step must materialize into the persisted DAG",
            )
            assertEquals(
                live.presentation.definition.id,
                persistence.definitions.all().single().id,
                "The materialized definition must be persisted before execution",
            )
            assertTrue(provider.startedTaskIds.isNotEmpty(), "The materialized Android workflow must dispatch provider work")
        } finally {
            runtime.close()
            scope.cancel()
        }
    }

    @Test
    fun androidRuntimeCompletesGovernedWorkflowLifecycle() = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val provider = AndroidLifecycleProvider()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runtime = ApplicationRuntime.create(
            providers = listOf(provider),
            scope = scope,
            persistence = persistence,
            providerRegistry = AgentProviderRegistry(
                providers = listOf(provider),
                inferenceFabric = BlueprintCompoundInferenceFabric(),
                genealogyGovernance = InferenceGenealogyGovernanceRuntime(),
                // Without this the registry's own stores (peer mail, specialist profiles) open the device's Settings, which needs
                // an Android Context that a JVM unit test does not have. The app's own registry is given the same store.
                inferenceSettings = persistence.inferenceSettings,
            ),
        )

        try {
            runtime.launchStarterWorkflow(
                projectName = "Android lifecycle proof",
                objective = "Verify governed workflow execution on the Android application runtime",
                repository = com.hereliesaz.geministrator.domain.RepositoryRef("test", "project"),
            )

            withTimeoutOrNull(15_000L) {
                val gated = listOf("implementation--pre-code-tests", "implementation", "implementation--post-code-tests").map(::TaskDefinitionId)
                val approved = mutableSetOf<TaskDefinitionId>()
                while (true) {
                    val live = runtime.state.value as? ApplicationRuntimeState.Live
                    if (live == null) {
                        delay(25L)
                        continue
                    }
                    for (id in gated) {
                        if (id !in approved && live.presentation.run.taskRuns[id]?.status == TaskRunStatus.AwaitingApproval) {
                            runtime.approveTask(id)
                            approved += id
                        }
                    }
                    val release = live.presentation.run.taskRuns[TaskDefinitionId("release-approval")]
                    if (release?.status == TaskRunStatus.AwaitingApproval) {
                        assertEquals(gated.toSet(), approved)
                        runtime.approveTask(TaskDefinitionId("release-approval"))
                        break
                    }
                    delay(25L)
                }
            } ?: fail("The release approval was never asked for. ${describe(runtime.state.value)}")

            val completed = runtime.state.value as ApplicationRuntimeState.Live
            assertEquals(WorkflowRunStatus.Completed, completed.presentation.run.status)
            assertEquals(
                TaskRunStatus.Completed,
                completed.presentation.run.taskRuns.getValue(TaskDefinitionId("verification")).status,
            )
            assertEquals(
                TaskRunStatus.Completed,
                completed.presentation.run.taskRuns.getValue(TaskDefinitionId("review")).status,
            )
            for (id in listOf("implementation--pre-code-tests", "implementation", "implementation--post-code-tests", "release-approval")) {
                assertEquals(TaskRunStatus.Completed, completed.presentation.run.taskRuns.getValue(TaskDefinitionId(id)).status)
            }
            assertTrue(provider.startedTaskIds.isNotEmpty())
        } finally {
            runtime.close()
            scope.cancel()
        }
    }
}

/** Where the run stood when a wait ran out: a step that failed quietly says why here, not only that time ran out. */
private fun describe(state: ApplicationRuntimeState): String {
    val run = (state as? ApplicationRuntimeState.Live)?.presentation?.run ?: return "State: $state"
    return "Run ${run.status}: " + run.taskRuns.entries.joinToString("; ") { (id, task) ->
        "${id.value}=${task.status} ${task.blockingReason?.message.orEmpty()} ${task.progressMessage.orEmpty()} ${task.lastFailure.orEmpty()}".trim()
    }
}

private class AndroidLifecycleProvider : AgentProvider {
    override val id = AgentProviderId("android-lifecycle")
    val startedTaskIds = mutableSetOf<String>()
    private val approvalRequired = mutableSetOf<ProviderRunId>()
    private val approved = mutableSetOf<ProviderRunId>()
    private var nextId = 0

    override suspend fun capabilities() = AgentCapabilities(
        supported = setOf(
            AgentCapability.RepositoryRead,
            AgentCapability.RepositoryWrite,
            AgentCapability.TestAuthoring,
            AgentCapability.Testing,
        ),
    )

    override suspend fun start(request: AgentTaskRequest): AgentRunHandle {
        nextId += 1
        val runId = ProviderRunId("android-lifecycle-$nextId")
        startedTaskIds += request.taskRunId.value
        if (request.requirePlanApproval) approvalRequired += runId
        return AgentRunHandle(runId)
    }

    override fun observe(runId: ProviderRunId): Flow<AgentEvent> =
        if (runId in approvalRequired && runId !in approved) {
            flowOf(AgentEvent.PlanGenerated(runId, "1. Inspect scope\n2. Execute approved work"))
        } else {
            flowOf(AgentEvent.Completed(runId))
        }

    override suspend fun approvePlan(runId: ProviderRunId): ProviderActionResult {
        approved += runId
        return ProviderActionResult.Accepted
    }

    override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted
    override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
}

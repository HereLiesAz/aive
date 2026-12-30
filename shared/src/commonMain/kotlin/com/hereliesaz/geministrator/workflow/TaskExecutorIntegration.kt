package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.releasedDependencies
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.promptInstructions
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskUsage
import com.hereliesaz.geministrator.domain.WorkSlice
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import kotlinx.serialization.Serializable
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.inference.InferenceDataDescriptor
import com.hereliesaz.geministrator.inference.InferenceDataKind
import com.hereliesaz.geministrator.inference.InferenceDataRegistry
import com.hereliesaz.geministrator.inference.SettingsCompoundInferenceFabric
import com.hereliesaz.geministrator.inference.SettingsInferenceGenealogyGraph
import com.hereliesaz.geministrator.inference.SettingsInferenceStateStore
import com.hereliesaz.geministrator.orchestration.DeterministicLocalOrchestrationUtilities
import com.hereliesaz.geministrator.orchestration.LocalOrchestrationUtilityFamily
import com.hereliesaz.geministrator.orchestration.ToolCapability
import com.hereliesaz.geministrator.orchestration.ToolRouteDecision
import com.hereliesaz.geministrator.orchestration.ToolRoutingInput
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.runCatchingCancellable
import com.russhwolf.settings.Settings

/**
 * Runtime driver for executor kinds that are not agent sessions or human approval gates.
 *
 * Implementations own the external system lifecycle and return normalized task state so the
 * workflow runtime never has to pretend an undriven executor is running.
 */
interface TaskExecutorIntegration {
    /** Stable human-readable identifier exposed to the local Tool Router. */
    val orchestrationToolId: String
        get() = "task-executor-integration"

    fun supports(executor: TaskExecutor): Boolean

    fun supports(executor: TaskExecutor, project: Project): Boolean = supports(executor)

    /**
     * Whether a dispatch failure can safely be sent through the workflow retry policy.
     * Integrations that perform non-idempotent remote mutations must opt out.
     */
    val retryDispatchFailures: Boolean
        get() = true

    suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution

    suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution

    /**
     * Stop the remote work behind [context]'s task run (its `externalRunId`), because the workflow
     * run that owns it was cancelled. Best effort and idempotent: a run that already finished, or
     * was already cancelled, is not an error. A throw is recorded by the caller and never blocks
     * the local cancellation. The default does nothing, for executors with no remote handle.
     */
    suspend fun cancel(context: TaskExecutorContext) = Unit

    /**
     * Carry a spend stop on [context]'s run into the remote work behind its task run, for work this
     * app drives itself (a nested workflow run). Returns that work's usage so far when it is known.
     * The default does nothing: external runs cannot be parked.
     */
    suspend fun holdForSpendStop(context: TaskExecutorContext, trip: SpendCapTrip): TaskUsage? = null

    /**
     * Carry a Hall Monitor freeze of [context]'s run into the remote work behind its task run, for work this
     * app drives itself. Returns that work's usage so far when it is known. The default does nothing.
     */
    suspend fun holdForFreeze(context: TaskExecutorContext): TaskUsage? = null

    /**
     * A person approved the [TaskExecutor.HumanApproval] step [approvalTaskId] of [run] on this device. [run] is as they saw it.
     * For an integration that must prove the approval elsewhere. The default does nothing.
     */
    suspend fun onHumanApproval(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        approvalTaskId: TaskDefinitionId,
        nowEpochMillis: Long,
    ) = Unit
}

data class TaskExecutorContext(
    val project: Project,
    val definition: WorkflowDefinition,
    val run: WorkflowRun,
    val task: TaskDefinition,
    val taskRun: TaskRun,
    val executor: TaskExecutor,
    val nowEpochMillis: Long,
    val role: RoleDefinition? = null,
    /** Set when this execution is one piece of a split task. */
    val slice: WorkSlice? = null,
)

@Serializable
data class AiveExecutorArtifactEnvelope(
    val id: String,
    val kind: String,
    val label: String,
    val uri: String? = null,
    val textContent: String? = null,
    val mediaType: String? = null,
    val metadata: Map<String, String> = emptyMap(),
)

@Serializable
data class AiveExecutorRoleEnvelope(
    val id: String,
    val name: String,
    val description: String,
    val instructions: String,
    val requiredCapabilities: List<String> = emptyList(),
    val authorities: List<String> = emptyList(),
)

@Serializable
data class AiveExecutorRepositoryEnvelope(
    val source: String,
    val owner: String,
    val name: String,
    val defaultBranch: String? = null,
    val remoteUrl: String? = null,
)

@Serializable
data class AiveScriptArtifactResult(
    val label: String,
    val kind: String = "CommandOutput",
    val uri: String? = null,
    val textContent: String? = null,
    val mediaType: String? = null,
    val metadata: Map<String, String> = emptyMap(),
)

@Serializable
data class AiveScriptResult(
    val status: String = "completed",
    val message: String? = null,
    val output: String? = null,
    val artifacts: List<AiveScriptArtifactResult> = emptyList(),
    val surfaceMutations: List<AiveSurfaceMutation> = emptyList(),
)

@Serializable
data class AiveTaskEnvelope(
    val version: Int = 1,
    val projectId: String,
    val projectName: String,
    val repository: AiveExecutorRepositoryEnvelope? = null,
    val workflowDefinitionId: String,
    val workflowRunId: String,
    val workflowObjective: String,
    val taskId: String,
    val taskRunId: String,
    val taskName: String,
    val taskObjective: String,
    val role: AiveExecutorRoleEnvelope? = null,
    val acceptanceCriteria: List<String> = emptyList(),
    val attempt: Int,
    val dependencyArtifacts: List<AiveExecutorArtifactEnvelope> = emptyList(),
    val surfaces: List<AiveRoleSurfaceEnvelope> = emptyList(),
    /** `{index, count}` when the script is one piece of a split task and must do only that piece; null for the whole task. */
    val slice: WorkSlice? = null,
)

fun TaskExecutorContext.toAiveTaskEnvelope(
    resolvedSurfaces: List<AiveRoleSurfaceEnvelope> = emptyList(),
): AiveTaskEnvelope {
    val redaction = definition.payloadRedactionPolicy
    val artifacts = definition.releasedDependencies(task, run)
        .flatMap { dependencyId -> run.taskRuns[dependencyId]?.artifacts.orEmpty() }
        .filterNot { it.kind in redaction.excludedArtifactKinds }
        .map { artifact ->
            AiveExecutorArtifactEnvelope(
                id = artifact.id.value,
                kind = artifact.kind.name,
                label = artifact.label,
                uri = artifact.uri,
                textContent = artifact.textContent,
                mediaType = artifact.mediaType,
                metadata = artifact.metadata,
            )
        }
    return AiveTaskEnvelope(
        slice = slice,
        projectId = project.id.value,
        projectName = project.name,
        repository = project.repository?.let { repository ->
            AiveExecutorRepositoryEnvelope(
                source = repository.source.name,
                owner = repository.owner,
                name = repository.name,
                defaultBranch = repository.defaultBranch,
                remoteUrl = repository.remoteUrl,
            )
        },
        workflowDefinitionId = definition.id.value,
        workflowRunId = run.id.value,
        workflowObjective = run.objective,
        taskId = task.id.value,
        taskRunId = taskRun.id.value,
        taskName = task.name,
        taskObjective = if (redaction.redactObjective) "[REDACTED]" else task.objective,
        role = role?.let { role ->
            AiveExecutorRoleEnvelope(
                id = role.id.value,
                name = role.name,
                description = role.description,
                instructions = if (redaction.redactRoleInstructions) "[REDACTED]" else role.promptInstructions(),
                requiredCapabilities = role.capabilitiesRequired.map { it.name }.sorted(),
                authorities = role.authorities.map { it.name }.sorted(),
            )
        },
        acceptanceCriteria = task.acceptanceCriteria.map { it.description },
        attempt = taskRun.attempt,
        dependencyArtifacts = artifacts,
        surfaces = resolvedSurfaces,
    )
}

data class TaskExecutorExecution(
    val status: TaskRunStatus,
    val externalRunId: String? = null,
    val artifacts: List<ArtifactRef> = emptyList(),
    val progress: Float? = null,
    val progressMessage: String? = null,
    /** The task's total spend so far when the executor reports one (a nested workflow's child run); null keeps what the task has. */
    val usage: com.hereliesaz.geministrator.domain.TaskUsage? = null,
    /** The local test runner's actual process result, independent of its report content. */
    val localTestReceipt: LocalTestReceipt? = null,
    /** Why a failure is one the runtime treats specially (for example, one it must not retry by itself). */
    val blockingReason: com.hereliesaz.geministrator.domain.BlockingReason? = null,
) {
    init {
        require(status in supportedStatuses) {
            "Executor integrations may only report Running, Verifying, Completed, or Failed"
        }
        require(progress == null || progress in 0f..1f) { "Task progress must be normalized 0f..1f" }
    }

    private companion object {
        val supportedStatuses = setOf(
            TaskRunStatus.Running,
            TaskRunStatus.Verifying,
            TaskRunStatus.Completed,
            TaskRunStatus.Failed,
        )
    }
}

class TaskExecutorIntegrationRegistry(
    integrations: Collection<TaskExecutorIntegration> = emptyList(),
    private val inferenceDataRegistry: InferenceDataRegistry? =
        integrations.takeIf(Collection<TaskExecutorIntegration>::isNotEmpty)?.let { durableExecutorEvidenceRegistry() },
    private val orchestrationUtilities: LocalOrchestrationUtilityFamily =
        DeterministicLocalOrchestrationUtilities,
) {
    private val integrations = integrations.toList()

    fun integrationFor(executor: TaskExecutor): TaskExecutorIntegration? =
        routeIntegration(executor, integrations.filter { it.supports(executor) })?.withEvidenceIndexing()?.withProceduralTracing()

    fun integrationFor(executor: TaskExecutor, project: Project): TaskExecutorIntegration? =
        routeIntegration(executor, integrations.filter { it.supports(executor, project) })?.withEvidenceIndexing()?.withProceduralTracing()

    fun isAvailable(executor: TaskExecutor): Boolean =
        integrations.any { it.supports(executor) }

    fun isAvailable(executor: TaskExecutor, project: Project): Boolean =
        integrations.any { it.supports(executor, project) }

    /** Tells every integration of a person's approval. One that fails does not undo the approval; the failure is logged. */
    suspend fun recordHumanApproval(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        approvalTaskId: TaskDefinitionId,
        nowEpochMillis: Long,
    ) = integrations.forEach { integration ->
        runCatchingCancellable { integration.onHumanApproval(definition, run, approvalTaskId, nowEpochMillis) }
            .onFailure { AppLog.record("Approval", "${integration.orchestrationToolId} could not record the approval: ${it.message}") }
    }

    fun withIntegration(integration: TaskExecutorIntegration): TaskExecutorIntegrationRegistry =
        TaskExecutorIntegrationRegistry(
            integrations + integration,
            inferenceDataRegistry ?: durableExecutorEvidenceRegistry(),
            orchestrationUtilities,
        )

    fun withPriorityIntegration(integration: TaskExecutorIntegration): TaskExecutorIntegrationRegistry =
        TaskExecutorIntegrationRegistry(
            listOf(integration) + integrations,
            inferenceDataRegistry ?: durableExecutorEvidenceRegistry(),
            orchestrationUtilities,
        )

    /**
     * Return the same executor set with direct inference-evidence indexing enabled.
     *
     * The workflow artifact repository remains authoritative for payloads. This merely registers
     * symbolic ToolEvidence references in the inference data registry as soon as a system executor
     * reports them, without fabricating an agent/provider invocation.
     */
    fun withInferenceDataRegistry(registry: InferenceDataRegistry): TaskExecutorIntegrationRegistry =
        TaskExecutorIntegrationRegistry(integrations, registry, orchestrationUtilities)

    fun withOrchestrationUtilities(
        utilities: LocalOrchestrationUtilityFamily,
    ): TaskExecutorIntegrationRegistry =
        TaskExecutorIntegrationRegistry(integrations, inferenceDataRegistry, utilities)

    private fun routeIntegration(
        executor: TaskExecutor,
        candidates: List<TaskExecutorIntegration>,
    ): TaskExecutorIntegration? {
        if (candidates.isEmpty()) return null
        val operationClass = executor.orchestrationOperationClass()
        val ids = candidates.mapIndexed { index, integration ->
            "tool-${index.toString().padStart(4, '0')}:${integration.orchestrationToolId}"
        }
        val route = orchestrationUtilities.routeTool(
            ToolRoutingInput(
                operationClass = operationClass,
                capabilities = ids.mapIndexed { index, id ->
                    ToolCapability(
                        id = id,
                        operationClasses = setOf(operationClass),
                        preferenceRank = index,
                    )
                },
            ),
        )
        if (route.decision != ToolRouteDecision.Tool) return null
        val selectedIndex = ids.indexOf(route.tool)
        return candidates.getOrNull(selectedIndex)
    }

    private fun TaskExecutorIntegration.withProceduralTracing(): TaskExecutorIntegration =
        ProcedureTracingTaskExecutorIntegration(this) { MemoryRuntimeBridge.procedureTraceSink }

    private fun TaskExecutorIntegration.withEvidenceIndexing(): TaskExecutorIntegration {
        val registry = inferenceDataRegistry ?: return this
        return EvidenceIndexingTaskExecutorIntegration(this, registry)
    }

    companion object {
        val Empty = TaskExecutorIntegrationRegistry(
            emptyList(),
            null,
            DeterministicLocalOrchestrationUtilities,
        )
    }
}

private class EvidenceIndexingTaskExecutorIntegration(
    private val delegate: TaskExecutorIntegration,
    private val dataRegistry: InferenceDataRegistry,
) : TaskExecutorIntegration {
    override fun supports(executor: TaskExecutor): Boolean = delegate.supports(executor)

    override fun supports(executor: TaskExecutor, project: Project): Boolean =
        delegate.supports(executor, project)

    override val retryDispatchFailures: Boolean
        get() = delegate.retryDispatchFailures

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution =
        delegate.dispatch(context).indexEvidence()

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution =
        delegate.reconcile(context).indexEvidence()

    override suspend fun cancel(context: TaskExecutorContext) = delegate.cancel(context)

    override suspend fun holdForSpendStop(context: TaskExecutorContext, trip: SpendCapTrip) =
        delegate.holdForSpendStop(context, trip)

    override suspend fun holdForFreeze(context: TaskExecutorContext) = delegate.holdForFreeze(context)

    private suspend fun TaskExecutorExecution.indexEvidence(): TaskExecutorExecution {
        artifacts.forEach { artifact ->
            dataRegistry.register(
                InferenceDataDescriptor(
                    dataId = "artifact:${artifact.id.value}",
                    kind = InferenceDataKind.ToolEvidence,
                    artifactId = artifact.id,
                    producingTaskRunId = artifact.taskRunId,
                    label = artifact.label,
                    mediaType = artifact.mediaType,
                ),
            )
        }
        return this
    }
}


private fun TaskExecutor.orchestrationOperationClass(): String = when (this) {
    is TaskExecutor.GitHubAction -> "github-action"
    is TaskExecutor.Script -> "script"
    is TaskExecutor.TestRunner -> "test"
    is TaskExecutor.Deployment -> "deploy"
    is TaskExecutor.RepositoryOperation -> "repository-operation"
    is TaskExecutor.ExternalService -> "external-service"
    is TaskExecutor.NestedWorkflow -> "nested-workflow"
    is TaskExecutor.Distributed -> "distributed"
    is TaskExecutor.RoleAgent -> "agent"
    is TaskExecutor.HumanApproval -> "human-approval"
}

private fun durableExecutorEvidenceRegistry(): InferenceDataRegistry {
    val settings = ChunkedStringSettings(
        delegate = Settings(),
        chunkedKeys = setOf(
            SettingsInferenceStateStore.DEFAULT_STORAGE_KEY,
            SettingsInferenceGenealogyGraph.DEFAULT_STORAGE_KEY,
        ),
    )
    return SettingsCompoundInferenceFabric(SettingsInferenceStateStore(settings)).dataRegistry
}

fun TaskExecutor.isSystemExecutor(): Boolean = when (this) {
    is TaskExecutor.GitHubAction,
    is TaskExecutor.Script,
    is TaskExecutor.TestRunner,
    is TaskExecutor.Deployment,
    is TaskExecutor.RepositoryOperation,
    is TaskExecutor.ExternalService,
    is TaskExecutor.NestedWorkflow,
    is TaskExecutor.Distributed,
    -> true
    is TaskExecutor.RoleAgent,
    is TaskExecutor.HumanApproval,
    -> false
}

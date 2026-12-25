package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TaskUsage
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import kotlinx.coroutines.CancellationException

interface RepositoryOperationClient {
    fun supports(project: Project): Boolean = true
    /** Opt in to host path discovery independently of reading file contents or writing branches. */
    fun supportsFileDiscovery(project: Project): Boolean = false
    suspend fun discoverFiles(project: Project, objective: String): ExternalExecutionRun =
        error("Host file discovery is unavailable for this repository")
    /** Read bounded discovered files from one immutable tree; never falls back to native provider access. */
    suspend fun readDiscoveredFiles(project: Project, objective: String): ExternalExecutionRun =
        error("Host discovered snapshots are unavailable for this repository")
    /** Opt in to exact-file snapshots separately from branch writes. */
    fun supportsFileProposalContext(project: Project): Boolean = false
    suspend fun readFileProposalContext(project: Project, paths: List<String>): ExternalExecutionRun =
        error("Host file snapshots are not supported for this repository")
    /** Explicitly opt in to host-owned file commits; unsupported clients never silently perform another operation. */
    fun supportsFileProposals(project: Project): Boolean = false
    /** Apply a validated proposal to a new branch. Only the governed repository executor calls this. */
    suspend fun commitFileProposal(project: Project, branch: String, proposal: RepositoryFileProposal): ExternalExecutionRun =
        error("Host file commits are not supported for this repository")
    suspend fun start(project: Project, operation: String): ExternalExecutionRun
    suspend fun start(
        project: Project,
        operation: String,
        operationIdentity: String,
    ): ExternalExecutionRun = start(project, operation)
    suspend fun getRun(project: Project, runId: String): ExternalExecutionRun
}

class RepositoryOperationExecutorIntegration(
    private val client: RepositoryOperationClient,
) : TaskExecutorIntegration {
    override val retryDispatchFailures: Boolean = false

    override fun supports(executor: TaskExecutor): Boolean = executor is TaskExecutor.RepositoryOperation

    override fun supports(executor: TaskExecutor, project: Project): Boolean =
        executor is TaskExecutor.RepositoryOperation && client.supports(project) &&
            (!executor.operation.startsWith(CommitFileProposalOperation.PREFIX) || client.supportsFileProposals(project)) &&
            (executor.operation.trim() != RepositoryFileProposal.READ_CONTEXT_OPERATION || client.supportsFileProposalContext(project)) &&
            (executor.operation.trim() != RepositoryFileProposal.DISCOVER_OPERATION || client.supportsFileDiscovery(project)) &&
            (executor.operation.trim() != RepositoryFileProposal.DISCOVER_READ_OPERATION ||
                (client.supportsFileDiscovery(project) && client.supportsFileProposalContext(project)))

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
        val executor = context.executor as TaskExecutor.RepositoryOperation
        return repositoryOperation("Repository operation '${executor.operation}' failed") {
            val result = if (executor.operation.trim() == RepositoryFileProposal.DISCOVER_OPERATION) {
                require(client.supportsFileDiscovery(context.project)) { "Host file discovery is unavailable for this repository" }
                client.discoverFiles(context.project, context.task.objective)
            } else if (executor.operation.trim() == RepositoryFileProposal.DISCOVER_READ_OPERATION) {
                require(client.supportsFileDiscovery(context.project) && client.supportsFileProposalContext(context.project)) {
                    "Host discovered snapshots are unavailable for this repository"
                }
                require(context.task.resources.none { it is com.hereliesaz.geministrator.domain.TaskResource.RepositoryFiles }) {
                    "Discovered snapshots cannot replace an explicit file selection"
                }
                client.readDiscoveredFiles(context.project, context.task.objective)
            } else if (executor.operation.trim() == RepositoryFileProposal.READ_CONTEXT_OPERATION) {
                require(client.supportsFileProposalContext(context.project)) { "Host file snapshots are unavailable for this repository" }
                val paths = context.task.resources.filterIsInstance<com.hereliesaz.geministrator.domain.TaskResource.RepositoryFiles>()
                    .singleOrNull()?.paths ?: error("Snapshot task requires exactly one repository_files resource")
                RepositoryFileProposal.validateSnapshotPaths(paths)
                client.readFileProposalContext(context.project, paths)
            } else if (executor.operation.startsWith(CommitFileProposalOperation.PREFIX)) {
                require(client.supportsFileProposals(context.project)) { "Host file commits are unavailable for this repository" }
                val operation = CommitFileProposalOperation.parse(executor.operation)
                val branch = if (operation.branch == "auto") {
                    val identity = listOf(context.run.id.value, context.task.id.value)
                        .joinToString("") { "${it.length}:$it" }
                    "aive/" + com.hereliesaz.geministrator.Sha256.hex(identity.encodeToByteArray())
                } else operation.branch
                client.commitFileProposal(context.project, branch, context.approvedFileProposal(operation.producer))
            } else {
                client.start(context.project, executor.operation, repositoryOperationIdentity(context))
            }
            result.toRepositoryTaskExecution(context)
        }
    }

    /**
     * Idempotency key for one attempt. The task run ID is the same for every attempt, so a retry
     * needs the attempt in the key or the client would replay the earlier attempt's recorded result.
     * The first attempt keeps the bare ID so records written before attempts were keyed still match.
     */
    private fun repositoryOperationIdentity(context: TaskExecutorContext): String {
        val taskRun = context.taskRun
        return if (taskRun.attempt <= 1) taskRun.id.value else "${taskRun.id.value}#attempt-${taskRun.attempt}"
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution {
        val runId = requireNotNull(context.taskRun.externalRunId) {
            "Repository operation task ${context.task.id.value} is missing its external run ID"
        }
        return repositoryOperation("Repository operation '${context.task.name}' could not be reconciled") {
            client.getRun(context.project, runId).toRepositoryTaskExecution(context)
        }
    }

    private suspend fun repositoryOperation(
        fallback: String,
        block: suspend () -> TaskExecutorExecution,
    ): TaskExecutorExecution = try {
        block()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Throwable) {
        TaskExecutorExecution(
            status = TaskRunStatus.Failed,
            progressMessage = failure.message?.takeIf(String::isNotBlank) ?: fallback,
        )
    }

    private fun ExternalExecutionRun.toRepositoryTaskExecution(context: TaskExecutorContext): TaskExecutorExecution =
        copy(
            artifacts = artifacts.map { artifact ->
                artifact.copy(taskRunId = context.taskRun.id)
            },
        ).toTaskExecution()
}

interface ExternalServiceClient {
    suspend fun start(project: Project, service: String, operation: String?): ExternalExecutionRun
    suspend fun getRun(project: Project, runId: String): ExternalExecutionRun

    /** Stop [runId], best effort and idempotent. The default does nothing, for services with no cancel API. */
    suspend fun cancel(project: Project, runId: String) = Unit
}

class ExternalServiceExecutorIntegration(
    private val client: ExternalServiceClient,
) : TaskExecutorIntegration {
    override fun supports(executor: TaskExecutor): Boolean = executor is TaskExecutor.ExternalService

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
        val executor = context.executor as TaskExecutor.ExternalService
        return client.start(context.project, executor.service, executor.operation).toTaskExecution()
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution {
        val runId = requireNotNull(context.taskRun.externalRunId) {
            "External service task ${context.task.id.value} is missing its external run ID"
        }
        return client.getRun(context.project, runId).toTaskExecution()
    }

    override suspend fun cancel(context: TaskExecutorContext) {
        val runId = context.taskRun.externalRunId ?: return
        client.cancel(context.project, runId)
    }
}

interface NestedWorkflowClient {
    suspend fun start(
        project: Project,
        workflowDefinitionId: WorkflowDefinitionId,
        targetProjectId: ProjectId? = null,
    ): ExternalExecutionRun

    /** Start with the parent task context, which clients need for idempotent child IDs and safeguards. */
    suspend fun start(
        context: TaskExecutorContext,
        workflowDefinitionId: WorkflowDefinitionId,
        targetProjectId: ProjectId?,
    ): ExternalExecutionRun = start(context.project, workflowDefinitionId, targetProjectId)

    suspend fun getRun(project: Project, runId: String): ExternalExecutionRun

    /** Poll with the parent task context, so a client can carry the parent run's pause and resume into the child. */
    suspend fun getRun(context: TaskExecutorContext, runId: String): ExternalExecutionRun =
        getRun(context.project, runId)

    /** Stops child run [runId] for a spend cap its parent reached; returns the child's usage so far. */
    suspend fun holdForSpendStop(project: Project, runId: String, trip: SpendCapTrip): TaskUsage? = null

    /** Stops the sessions of child run [runId] while its parent is frozen; returns the child's usage so far. */
    suspend fun holdForFreeze(project: Project, runId: String): TaskUsage? = null

    /**
     * Cancel child run [runId] and, through it, everything it still runs (provider sessions,
     * external runs and its own nested children). Best effort and idempotent: a finished or
     * already cancelled child is left as it is. The default does nothing.
     */
    suspend fun cancel(project: Project, runId: String) = Unit
}

class NestedWorkflowExecutorIntegration(
    private val client: NestedWorkflowClient,
) : TaskExecutorIntegration {
    // Refusals (depth limit, cycle, missing definition) are deterministic; retrying cannot succeed.
    override val retryDispatchFailures: Boolean = false

    override fun supports(executor: TaskExecutor): Boolean = executor is TaskExecutor.NestedWorkflow

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
        val executor = context.executor as TaskExecutor.NestedWorkflow
        return try {
            client.start(context, executor.workflowDefinitionId, executor.projectId).toTaskExecution()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            TaskExecutorExecution(
                status = TaskRunStatus.Failed,
                progressMessage = failure.message?.takeIf(String::isNotBlank)
                    ?: "Nested workflow ${executor.workflowDefinitionId.value} could not start",
            )
        }
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution {
        val runId = requireNotNull(context.taskRun.externalRunId) {
            "Nested workflow task ${context.task.id.value} is missing its external run ID"
        }
        return client.getRun(context, runId).toTaskExecution()
    }

    override suspend fun cancel(context: TaskExecutorContext) {
        val runId = context.taskRun.externalRunId ?: return
        client.cancel(context.project, runId)
    }

    override suspend fun holdForSpendStop(context: TaskExecutorContext, trip: SpendCapTrip): TaskUsage? {
        val runId = context.taskRun.externalRunId ?: return null
        return client.holdForSpendStop(context.project, runId, trip)
    }

    override suspend fun holdForFreeze(context: TaskExecutorContext): TaskUsage? {
        val runId = context.taskRun.externalRunId ?: return null
        return client.holdForFreeze(context.project, runId)
    }
}

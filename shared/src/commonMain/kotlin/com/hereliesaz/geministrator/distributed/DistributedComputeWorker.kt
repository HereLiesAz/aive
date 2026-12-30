package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.policy.ApprovalEvidence
import com.hereliesaz.geministrator.policy.InProcessPolicyDecisionPoint
import com.hereliesaz.geministrator.policy.PolicyAction
import com.hereliesaz.geministrator.policy.PolicyContext
import com.hereliesaz.geministrator.policy.PolicyProvenance
import com.hereliesaz.geministrator.policy.PolicyRequest
import com.hereliesaz.geministrator.policy.PolicyResource
import com.hereliesaz.geministrator.policy.PolicySubject
import com.hereliesaz.geministrator.policy.isDenied
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.WorkflowGraphValidator
import com.hereliesaz.geministrator.workflow.isSystemExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

fun interface DistributedWorkloadRunner {
    suspend fun run(
        envelope: DistributedTaskEnvelope,
        onProgress: suspend (DistributedExecutionProgress) -> Unit,
    ): DistributedExecutionResult

    fun supports(envelope: DistributedTaskEnvelope): Boolean = true
}

/**
 * Runs pool leases with this device's own integrations and credentials.
 *
 * A lease is only a request from another pool member, so it is re-checked here before anything
 * runs: the workflow must validate, the task must really be a distributed placement of the
 * delegated executor, a repository change must carry a person's approval of exactly that work, signed
 * by the paired device that sent it ([approvalRefusal]), and work that uses this device's repository
 * credentials must target a repository of a project linked on this device ([trustedRepositories]).
 */
class SystemExecutorDistributedWorkloadRunner(
    private val integrations: TaskExecutorIntegrationRegistry,
    private val nowEpochMillis: () -> Long,
    private val pollIntervalMillis: Long = 1_000,
    private val trustedRepositories: suspend () -> Collection<RepositoryRef> = { emptyList() },
    /** Why a repository change has no approval this device can check, or null when it has ([RelayDistributedComputeClient.approvalRefusal]). */
    private val approvalRefusal: (DistributedTaskEnvelope) -> String? = { "this device has no way to check an approval" },
) : DistributedWorkloadRunner {
    override fun supports(envelope: DistributedTaskEnvelope): Boolean =
        envelope.delegatedExecutor.isSystemExecutor() &&
            envelope.delegatedExecutor !is TaskExecutor.Distributed &&
            integrations.isAvailable(envelope.delegatedExecutor, envelope.project)

    override suspend fun run(
        envelope: DistributedTaskEnvelope,
        onProgress: suspend (DistributedExecutionProgress) -> Unit,
    ): DistributedExecutionResult {
        leaseRefusal(envelope)?.let { reason ->
            return DistributedExecutionResult(status = TaskRunStatus.Failed, failureMessage = "Lease refused: $reason")
        }
        val integration = integrations.integrationFor(envelope.delegatedExecutor, envelope.project)
            ?: return DistributedExecutionResult(
                status = TaskRunStatus.Failed,
                failureMessage = "No local integration can execute " + envelope.delegatedExecutor.distributedKind(),
            )

        val delegatedTask = envelope.task.copy(executor = envelope.delegatedExecutor)
        var delegatedTaskRun = envelope.taskRun.copy(
            status = TaskRunStatus.Ready,
            executor = envelope.delegatedExecutor,
            assignedProviderId = null,
            providerRunId = null,
            externalRunId = null,
            blockingReason = null,
            progress = null,
            progressMessage = null,
        )
        var delegatedRun = envelope.run.copy(
            taskRuns = envelope.run.taskRuns + (delegatedTask.id to delegatedTaskRun),
        )

        suspend fun context(): TaskExecutorContext = TaskExecutorContext(
            project = envelope.project,
            definition = envelope.definition,
            run = delegatedRun,
            task = delegatedTask,
            taskRun = delegatedTaskRun,
            executor = envelope.delegatedExecutor,
            nowEpochMillis = nowEpochMillis(),
            slice = envelope.slice,
        )

        var execution = integration.dispatch(context())
        try {
          while (true) {
            delegatedTaskRun = delegatedTaskRun.apply(execution)
            delegatedRun = delegatedRun.copy(
                taskRuns = delegatedRun.taskRuns + (delegatedTask.id to delegatedTaskRun),
                updatedAtEpochMillis = nowEpochMillis(),
            )

            when (execution.status) {
                TaskRunStatus.Completed -> return DistributedExecutionResult(
                    status = TaskRunStatus.Completed,
                    artifacts = execution.artifacts.map(::withoutLocalPaths),
                    progressMessage = execution.progressMessage,
                )
                TaskRunStatus.Failed -> return DistributedExecutionResult(
                    status = TaskRunStatus.Failed,
                    artifacts = execution.artifacts.map(::withoutLocalPaths),
                    progressMessage = execution.progressMessage,
                    failureMessage = execution.progressMessage ?: "Remote executor failed",
                )
                TaskRunStatus.Running,
                TaskRunStatus.Verifying,
                -> onProgress(
                    DistributedExecutionProgress(
                        status = execution.status,
                        progress = execution.progress,
                        message = execution.progressMessage,
                    ),
                )
                else -> error("Unsupported distributed executor status " + execution.status)
            }

            delay(pollIntervalMillis)
            execution = integration.reconcile(context())
          }
        } catch (cancelled: CancellationException) {
            // The lease is gone (cancelled, requeued or moved), so what was started for it is stopped here.
            delegatedTaskRun = delegatedTaskRun.apply(execution)
            withContext(NonCancellable) { runCatchingCancellable { integration.cancel(context()) } }
            throw cancelled
        }
    }

    private suspend fun leaseRefusal(envelope: DistributedTaskEnvelope): String? {
        val definition = envelope.definition
        if (WorkflowGraphValidator.validate(definition).isNotEmpty()) return "the submitted workflow does not validate"
        val declared = definition.tasks.firstOrNull { it.id == envelope.task.id }
            ?: return "the task is not part of the submitted workflow"
        val placement = declared.executor as? TaskExecutor.Distributed
        if (placement?.delegate != envelope.delegatedExecutor) {
            return "the task is not a distributed placement of the requested executor"
        }
        if (envelope.slice != null && envelope.slice.count > placement.slices) {
            return "the task does not declare that many slices"
        }
        val delegate = envelope.delegatedExecutor
        // The run in the envelope says whether its approval step completed, but only on its sender's word, so that is
        // never evidence. A signed approval of exactly this work is, once its signature has been checked here.
        if (delegate is TaskExecutor.RepositoryOperation) {
            val unverified = if (delegate.changesRepository()) approvalRefusal(envelope) else null
            val decision = InProcessPolicyDecisionPoint.decide(
                PolicyRequest(
                    subject = PolicySubject.RemotePeer(envelope.originNodeId),
                    action = PolicyAction.RunRepositoryOperation(delegate.operation),
                    resource = PolicyResource.task(declared.id, envelope.project.repository),
                    context = PolicyContext(
                        workflowRunId = envelope.run.id,
                        taskDefinitionId = declared.id,
                        approval = if (delegate.changesRepository() && unverified == null) ApprovalEvidence.Verified else ApprovalEvidence.None,
                        provenance = PolicyProvenance.RemoteLease,
                    ),
                ),
            )
            if (decision.isDenied) return listOfNotNull(decision.reason, unverified).joinToString("; ")
        }
        // Dispatching workflows runs code with the keeper's repository token. A signed approval covers a named
        // repository change, not whatever a workflow file does when it runs, so these stay on the origin device.
        remoteLeaseExecutorRefusal(delegate)?.let { return it }
        if (delegate.usesRepositoryCredentials()) {
            val repository = envelope.project.repository ?: return "the project has no linked repository"
            if (trustedRepositories().none { it.sameRepositoryAs(repository) }) {
                return "${repository.owner}/${repository.name} is not linked to a project on this device"
            }
        }
        return null
    }

    private fun TaskExecutor.usesRepositoryCredentials(): Boolean = when (this) {
        is TaskExecutor.RepositoryOperation, is TaskExecutor.GitHubAction -> true
        is TaskExecutor.Script -> runner is ScriptRunner.GitHubActions
        else -> false
    }

    private fun RepositoryRef.sameRepositoryAs(other: RepositoryRef): Boolean =
        source == other.source &&
            owner.equals(other.owner, ignoreCase = true) &&
            name.equals(other.name, ignoreCase = true) &&
            (localPath == null || localPath == other.localPath)

    private fun TaskRun.apply(execution: TaskExecutorExecution): TaskRun = copy(
        status = execution.status,
        externalRunId = execution.externalRunId ?: externalRunId,
        artifacts = if (execution.artifacts.isEmpty()) artifacts else execution.artifacts,
        progress = execution.progress ?: progress,
        progressMessage = execution.progressMessage ?: progressMessage,
    )
}

/** Executors that spend the keeper's repository token on workflow dispatch never run for a remote lease. */
internal fun remoteLeaseExecutorRefusal(delegate: TaskExecutor): String? =
    if (delegate is TaskExecutor.GitHubAction ||
        (delegate is TaskExecutor.Script && delegate.runner is ScriptRunner.GitHubActions)
    ) {
        "GitHub Actions work needs your approval on the origin device"
    } else {
        null
    }

/**
 * Returns why a claimed worker must stop executing, or null while it still owns a live lease.
 *
 * Once execution has begun, Pending means the relay requeued the lease and a different worker may
 * claim it. A claimed/running/verifying lease is valid only while this node remains its worker.
 */
internal fun workerLeaseInvalidationReason(
    connected: Boolean,
    state: DistributedLeaseState?,
    nodeId: String,
): String? {
    if (!connected) return "Distributed relay disconnected while the lease was running"
    val lease = state ?: return null
    return when {
        lease.phase == DistributedLeasePhase.Cancelled ->
            lease.progressMessage?.takeIf(String::isNotBlank) ?: "Distributed lease was cancelled"
        lease.phase == DistributedLeasePhase.Pending ->
            lease.progressMessage?.takeIf(String::isNotBlank) ?: "Distributed lease was requeued"
        lease.phase in setOf(
            DistributedLeasePhase.Claimed,
            DistributedLeasePhase.Running,
            DistributedLeasePhase.Verifying,
        ) && lease.workerNodeId != null && lease.workerNodeId != nodeId ->
            "Distributed lease moved to another worker"
        else -> null
    }
}

class DistributedComputeWorker(
    private val client: RelayDistributedComputeClient,
    private val nodeProvider: () -> ComputeNodeDescriptor,
    private val runners: List<DistributedWorkloadRunner>,
    private val scope: CoroutineScope,
    /** Leases already run here; keep it across restarts where the device persists anything. */
    private val finished: FinishedLeaseLedger = InMemoryFinishedLeaseLedger(),
    private val nowEpochMillis: () -> Long = ::currentEpochMillis,
) {
    private val activeMutex = Mutex()
    private val activeLeaseIds = linkedSetOf<String>()
    private var offerJob: Job? = null

    fun start() {
        client.start(scope)
        startOffers()
    }

    internal fun startOffers() {
        if (offerJob?.isActive == true) return
        offerJob = scope.launch {
            client.offers.collect { envelope ->
                val node = nodeProvider()
                if (envelope.originNodeId == node.nodeId) return@collect
                if (!node.canRun(envelope.requirements, envelope.delegatedExecutor)) return@collect
                val runner = runners.firstOrNull { it.supports(envelope) } ?: return@collect
                val accepted = activeMutex.withLock {
                    if (activeLeaseIds.size >= node.maxParallelLeases || envelope.leaseId in activeLeaseIds ||
                        finished.isFinished(envelope.leaseId)
                    ) {
                        false
                    } else {
                        activeLeaseIds += envelope.leaseId
                        true
                    }
                }
                if (!accepted) return@collect
                scope.launch { executeClaimed(envelope, runner, node.nodeId) }
            }
        }
    }

    suspend fun stop() {
        offerJob?.cancel()
        offerJob = null
        client.stop()
    }

    private suspend fun executeClaimed(
        envelope: DistributedTaskEnvelope,
        runner: DistributedWorkloadRunner,
        nodeId: String,
    ) {
        try {
            client.claim(envelope.leaseId)
            val claimed = withTimeoutOrNull(5_000) {
                client.leaseStates
                    .map { states -> states[envelope.leaseId] }
                    .first { state ->
                        state?.phase == DistributedLeasePhase.Claimed &&
                            state.workerNodeId == nodeId
                    }
            }
            if (claimed == null) {
                // The claim was lost or never answered: forget the record the claim made.
                client.forgetUnclaimed(envelope.leaseId)
                return
            }

            coroutineScope {
                val executionScope = this
                val leaseGuard = launch {
                    val reason = combine(
                        client.connected,
                        client.leaseStates,
                    ) { connected, states ->
                        workerLeaseInvalidationReason(
                            connected = connected,
                            state = states[envelope.leaseId],
                            nodeId = nodeId,
                        )
                    }.first { it != null }
                    executionScope.cancel(CancellationException(requireNotNull(reason)))
                }
                suspend fun relaySend(action: String, block: suspend () -> Unit) {
                    try {
                        block()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        throw CancellationException("Distributed relay became unavailable while $action")
                    }
                }

                val heartbeat = launch {
                    val delayMillis = (envelope.leaseDurationMillis / 3).coerceAtLeast(1_000)
                    while (true) {
                        delay(delayMillis)
                        relaySend("renewing the lease") {
                            client.heartbeatLease(envelope.leaseId)
                        }
                    }
                }
                // A repository change must never be made twice. It is written down before it starts, so a lease that comes back
                // after this device stopped half-way is not run again.
                if (envelope.delegatedExecutor.changesRepository()) recordFinished(envelope)
                try {
                    val result = runner.run(envelope) { progress ->
                        relaySend("reporting lease progress") {
                            client.progress(envelope.leaseId, progress)
                        }
                    }
                    relaySend("reporting lease completion") {
                        client.complete(envelope.leaseId, result)
                    }
                    recordFinished(envelope)
                } finally {
                    heartbeat.cancel()
                    leaseGuard.cancel()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            runCatchingCancellable {
                client.complete(
                    envelope.leaseId,
                    DistributedExecutionResult(
                        status = TaskRunStatus.Failed,
                        failureMessage = failure.message ?: failure::class.simpleName ?: "Remote execution failed",
                    ),
                )
                recordFinished(envelope)
            }
        } finally {
            activeMutex.withLock { activeLeaseIds -= envelope.leaseId }
        }
    }

    private suspend fun recordFinished(envelope: DistributedTaskEnvelope) =
        activeMutex.withLock { finished.recordFinished(envelope.leaseId, envelope.submittedAtEpochMillis, nowEpochMillis()) }
}

/**
 * Artifacts that leave this device for a remote requester report file names, never absolute local paths. Local runs
 * keep the full path (the test runner reads a worktree's path); only results sent back over a lease are scrubbed.
 */
internal fun withoutLocalPaths(artifact: ArtifactRef): ArtifactRef =
    artifact.copy(metadata = artifact.metadata.mapValues { (_, value) -> scrubLocalPaths(value) })

internal fun scrubLocalPaths(value: String): String =
    value.split(' ').joinToString(" ") { token ->
        val absolute = token.startsWith("/") || (token.length > 2 && token[1] == ':' && (token[2] == '/' || token[2] == '\\') && token[0].isLetter())
        if (absolute) token.substringAfterLast('/').substringAfterLast('\\') else token
    }

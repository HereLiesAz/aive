package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkSlice
import com.hereliesaz.geministrator.domain.releasedDependencies
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegration
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Blocking code of a task sent whole whose lease the relay no longer holds. A worker may have run it, side effects
 * included, so it is not tried again by itself: the step's escalation policy decides.
 */
const val RELAY_LEASE_LOST: String = "RELAY_LEASE_LOST"

/**
 * Places a [TaskExecutor.Distributed] task on the pool.
 *
 * A task with `slices > 1` is split: one slice runs on this device when it can ([localIntegrations]) and each of the others is
 * a lease of its own, pinned to one paired device, so no two devices race for a slice. Progress is averaged, the task completes
 * when every slice has, and any slice failing fails the task. With fewer than two devices able to take part, the task is sent whole.
 * The local slice runs in a job of its own and is polled by [reconcile], so it never holds up the caller's cycle.
 */
class DistributedComputeExecutorIntegration(
    private val gateway: DistributedComputeGateway,
    /** This device's own integrations (without the distributed one), for the slice it keeps; null means it keeps none. */
    private val localIntegrations: TaskExecutorIntegrationRegistry? = null,
    /** Where this device's slices run. */
    private val localScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /** Signs the approvals given on this device; without it a repository change cannot be placed on another one. */
    private val approvals: LeaseApprovals? = null,
    /** This device's descriptor, held to the task's requirements before it keeps a slice. */
    private val localNode: () -> ComputeNodeDescriptor? = { null },
) : TaskExecutorIntegration {
    /** The local slice's outcome by split id. Lost with the process, in which case the slice simply runs again. */
    private val localOutcomes = mutableMapOf<String, TaskExecutorExecution>()

    /** Slices still running on this device, under the same keys as [localOutcomes]. */
    private val localJobs = mutableMapOf<String, Deferred<TaskExecutorExecution>>()

    /** Which device each remote slice lease was pinned to, so a slice whose device left can come back here. */
    private val pinnedPeers = mutableMapOf<String, String>()

    override fun supports(executor: TaskExecutor): Boolean =
        executor is TaskExecutor.Distributed && gateway.isAvailable()

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
        val distributed = context.executor as? TaskExecutor.Distributed
            ?: error("DistributedComputeExecutorIntegration requires TaskExecutor.Distributed")
        if (distributed.delegate.changesRepository()) {
            // The worker would refuse either, so it is said here, where the run is.
            val refusal = when {
                distributed.requirements.requiredNodeIds.size != 1 ->
                    "A change to a repository can be sent only to one named device. Choose the device, or run this step here."
                approvals?.approvals(context.run.id).isNullOrEmpty() ->
                    "This device did not sign the approval of this step, so no other device can check it. Run this step here."
                else -> null
            }
            if (refusal != null) return TaskExecutorExecution(status = TaskRunStatus.Failed, progressMessage = refusal)
        } else if (distributed.slices > 1) {
            dispatchSlices(context, distributed)?.let { return it }
        }
        val leaseId = leaseId(context)
        gateway.submit(envelope(context, distributed, leaseId, distributed.requirements, slice = null))
        return TaskExecutorExecution(
            status = TaskRunStatus.Running,
            externalRunId = leaseId,
            progressMessage = "Waiting for an eligible compute node",
        )
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution {
        val leaseId = context.taskRun.externalRunId ?: leaseId(context)
        SplitRun.parse(leaseId)?.let { return reconcileSlices(context, it) }
        val state = gateway.leaseState(leaseId)
        if (state != null) return execution(leaseId, state)
        if (gateway.isLeaseGone(leaseId)) {
            val message = "The relay no longer holds this task, so whether it ran is unknown. It was not sent again."
            return TaskExecutorExecution(
                status = TaskRunStatus.Failed,
                externalRunId = leaseId,
                progress = context.taskRun.progress,
                progressMessage = message,
                blockingReason = BlockingReason(RELAY_LEASE_LOST, message),
            )
        }
        return TaskExecutorExecution(
            status = TaskRunStatus.Running,
            externalRunId = leaseId,
            progress = context.taskRun.progress,
            progressMessage = "Waiting for relay state",
        )
    }

    override suspend fun onHumanApproval(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        approvalTaskId: TaskDefinitionId,
        nowEpochMillis: Long,
    ) {
        approvals?.record(definition, run, approvalTaskId, nowEpochMillis)
    }

    /** Only a lease's origin may cancel it, and this node is that origin. Cancelling twice is harmless. */
    override suspend fun cancel(context: TaskExecutorContext) {
        val externalRunId = context.taskRun.externalRunId ?: return
        val reason = "Workflow run ${context.run.id.value} was cancelled"
        val split = SplitRun.parse(externalRunId)
        if (split == null) {
            gateway.cancel(externalRunId, reason)
            return
        }
        split.remoteIndices().forEach { gateway.cancel(split.leaseId(it), reason) }
        forget(split)
    }

    /** Null when this task cannot be split right now: fewer than two devices could take a slice. */
    private suspend fun dispatchSlices(context: TaskExecutorContext, distributed: TaskExecutor.Distributed): TaskExecutorExecution? {
        val local = localSliceRunner(context, distributed) != null
        val peers = gateway.eligiblePeers(distributed.requirements, distributed.delegate.distributedKind())
        val count = minOf(distributed.slices, peers.size + if (local) 1 else 0)
        if (count < 2) return null
        val split = SplitRun(count, local, leaseId(context))
        val published = mutableListOf<String>()
        try {
            split.remoteIndices().forEachIndexed { position, index ->
                val sliceLeaseId = split.leaseId(index)
                val peer = peers[position]
                pinnedPeers[sliceLeaseId] = peer
                gateway.submit(
                    envelope(context, distributed, sliceLeaseId, distributed.requirements.copy(requiredNodeIds = setOf(peer)), WorkSlice(index, count)),
                )
                published += sliceLeaseId
            }
        } catch (failure: Throwable) {
            published.forEach { runCatchingCancellable { gateway.cancel(it, "The task could not be split") } }
            forget(split)
            throw failure
        }
        return reconcileSlices(context, split)
    }

    private suspend fun reconcileSlices(context: TaskExecutorContext, split: SplitRun): TaskExecutorExecution {
        val distributed = context.executor as? TaskExecutor.Distributed
            ?: error("DistributedComputeExecutorIntegration requires TaskExecutor.Distributed")
        val slices = (0 until split.count).map { index ->
            val slice = WorkSlice(index, split.count)
            val sliceLeaseId = split.leaseId(index)
            val key = "${split.id}#$index"
            if (index == 0 && split.local) {
                localSlice(split.id, context, distributed, slice)
            } else if (key in localOutcomes || key in localJobs) {
                localSlice(key, context, distributed, slice)
            } else {
                run {
                    val state = gateway.leaseState(sliceLeaseId)
                    // Dropped by the relay, or cancelled here when this device took it over before a restart. A slice is a
                    // sandbox script that must be safe to repeat, so it can run again.
                    val gone = state == null && gateway.isLeaseGone(sliceLeaseId)
                    val pinned = pinnedPeers[sliceLeaseId]
                    // Its device left before claiming it.
                    val abandoned = state?.phase in UNCLAIMED && pinned != null &&
                        pinned !in gateway.eligiblePeers(distributed.requirements, distributed.delegate.distributedKind())
                    // In either case this device takes the slice if it can.
                    if ((gone || abandoned) && localSliceRunner(context, distributed) != null) {
                        if (abandoned) gateway.cancel(sliceLeaseId, "Its device left the pool")
                        localSlice(key, context, distributed, slice)
                    } else if (gone) {
                        TaskExecutorExecution(
                            status = TaskRunStatus.Failed,
                            progressMessage = "The relay no longer holds this slice and this device cannot run it",
                        )
                    } else if (state == null) {
                        TaskExecutorExecution(status = TaskRunStatus.Running, progressMessage = "Waiting for relay state")
                    } else {
                        execution(sliceLeaseId, state)
                    }
                }
            }
        }
        val externalRunId = split.id
        val failedIndex = slices.indexOfFirst { it.status == TaskRunStatus.Failed }
        if (failedIndex >= 0) {
            split.remoteIndices()
                .filter { slices[it].status != TaskRunStatus.Completed && it != failedIndex }
                .forEach { runCatchingCancellable { gateway.cancel(split.leaseId(it), "Another slice of this task failed") } }
            val artifacts = merged(slices)
            forget(split)
            return TaskExecutorExecution(
                status = TaskRunStatus.Failed,
                externalRunId = externalRunId,
                artifacts = artifacts,
                progressMessage = "Slice ${failedIndex + 1}/${split.count}: " + (slices[failedIndex].progressMessage ?: "failed"),
            )
        }
        val done = slices.count { it.status == TaskRunStatus.Completed }
        if (done == split.count) {
            // The local outcome is kept until the run stops asking, so a repeated reconcile does not run the slice again.
            return TaskExecutorExecution(
                status = TaskRunStatus.Completed,
                externalRunId = externalRunId,
                artifacts = merged(slices),
                progress = 1f,
                progressMessage = "Completed in ${split.count} slices",
            )
        }
        val progress = slices.map { if (it.status == TaskRunStatus.Completed) 1f else it.progress ?: 0f }.average().toFloat()
        return TaskExecutorExecution(
            status = TaskRunStatus.Running,
            externalRunId = externalRunId,
            progress = progress.coerceIn(0f, 1f),
            progressMessage = "$done of ${split.count} slices done",
        )
    }

    /** Every slice's artifacts in slice order. IDs are prefixed because each device numbers its own from zero. */
    private fun merged(slices: List<TaskExecutorExecution>): List<ArtifactRef> = slices.flatMapIndexed { index, execution ->
        execution.artifacts.map { artifact ->
            artifact.copy(
                id = ArtifactId("slice$index:${artifact.id.value}"),
                metadata = artifact.metadata + ("slice" to "${index + 1}/${slices.size}"),
            )
        }
    }

    private fun localSliceRunner(context: TaskExecutorContext, distributed: TaskExecutor.Distributed): TaskExecutorIntegration? {
        val node = localNode()
        // The task's requirements bind this device too; what it shares with others (kinds, accepting work) does not.
        if (node != null && !node.copy(acceptsWork = true, supportedExecutorKinds = emptySet())
                .canRun(distributed.requirements, distributed.delegate.distributedKind())
        ) {
            return null
        }
        return localIntegrations?.integrationFor(distributed.delegate, context.project)
    }

    /**
     * This device's slice kept under [key]: its outcome once finished, else Running. It is started, in a job of
     * its own, the first time it is asked for (and so again after a restart).
     */
    private suspend fun localSlice(
        key: String,
        context: TaskExecutorContext,
        distributed: TaskExecutor.Distributed,
        slice: WorkSlice,
    ): TaskExecutorExecution {
        localOutcomes[key]?.let { return it }
        val job = localJobs.getOrPut(key) { localScope.async { runLocalSlice(context, distributed, slice) } }
        if (!job.isCompleted) {
            return TaskExecutorExecution(status = TaskRunStatus.Running, progressMessage = "Running on this device")
        }
        localJobs.remove(key)
        return job.await().also { localOutcomes[key] = it }
    }

    private suspend fun runLocalSlice(
        context: TaskExecutorContext,
        distributed: TaskExecutor.Distributed,
        slice: WorkSlice,
    ): TaskExecutorExecution = try {
        val integration = localSliceRunner(context, distributed) ?: error("This device can no longer run its slice")
        val delegated = context.copy(
            executor = distributed.delegate,
            task = context.task.copy(executor = distributed.delegate),
            taskRun = context.taskRun.copy(executor = distributed.delegate, externalRunId = null, artifacts = emptyList()),
            slice = slice,
        )
        var execution = integration.dispatch(delegated)
        fun polled() = delegated.copy(
            taskRun = delegated.taskRun.copy(externalRunId = execution.externalRunId, artifacts = execution.artifacts),
        )
        try {
            while (execution.status == TaskRunStatus.Running || execution.status == TaskRunStatus.Verifying) {
                delay(LOCAL_POLL_MILLIS)
                execution = integration.reconcile(polled())
            }
        } catch (cancelled: CancellationException) {
            // The task stopped asking for this slice: what the slice started is stopped with it.
            withContext(NonCancellable) { runCatchingCancellable { integration.cancel(polled()) } }
            throw cancelled
        }
        execution
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        TaskExecutorExecution(status = TaskRunStatus.Failed, progressMessage = failure.message ?: "Local slice failed")
    }

    private fun envelope(
        context: TaskExecutorContext,
        distributed: TaskExecutor.Distributed,
        leaseId: String,
        requirements: DistributedComputeRequirements,
        slice: WorkSlice?,
    ): DistributedTaskEnvelope {
        // Strip artifacts from all other tasks' TaskRuns to avoid broadcasting the full WorkflowRun's artifact payloads.
        // A slice also needs what it is to divide: the artifacts of the task's released dependencies, redaction applied.
        // A commit needs the approved proposal it writes.
        val repositoryChange = (distributed.delegate as? TaskExecutor.RepositoryOperation)?.takeIf { it.changesRepository() }
        val dependencies = when {
            repositoryChange != null -> approvedInputsOf(context.definition, repositoryChange)
            slice != null -> context.definition.releasedDependencies(context.task, context.run).toSet()
            else -> emptySet()
        }
        val excluded = context.definition.payloadRedactionPolicy.excludedArtifactKinds
        val strippedTaskRuns = context.run.taskRuns.mapValues { (taskId, taskRun) ->
            when (taskId) {
                context.task.id -> taskRun
                in dependencies -> taskRun.copy(
                    artifacts = taskRun.artifacts.filterNot { it.kind in excluded }.map(::withoutLocalPaths),
                )
                else -> taskRun.copy(artifacts = emptyList())
            }
        }
        return DistributedTaskEnvelope(
            leaseId = leaseId,
            originNodeId = gateway.localNodeId,
            project = context.project,
            definition = context.definition,
            run = context.run.copy(taskRuns = strippedTaskRuns),
            task = context.task,
            taskRun = context.taskRun,
            role = context.role,
            delegatedExecutor = distributed.delegate,
            requirements = requirements,
            submittedAtEpochMillis = context.nowEpochMillis,
            slice = slice,
            approvals = if (repositoryChange != null) approvals?.approvals(context.run.id).orEmpty() else emptyList(),
        )
    }

    private fun execution(leaseId: String, state: DistributedLeaseState): TaskExecutorExecution = when (state.phase) {
        DistributedLeasePhase.Publishing,
        DistributedLeasePhase.Pending,
        -> TaskExecutorExecution(
            status = TaskRunStatus.Running,
            externalRunId = leaseId,
            progress = state.progress,
            progressMessage = state.progressMessage ?: "Waiting for an eligible compute node",
        )

        DistributedLeasePhase.Claimed -> TaskExecutorExecution(
            status = TaskRunStatus.Running,
            externalRunId = leaseId,
            progress = state.progress,
            progressMessage = "Running on " + (state.workerNodeId ?: "remote node"),
        )

        DistributedLeasePhase.Running -> TaskExecutorExecution(
            status = TaskRunStatus.Running,
            externalRunId = leaseId,
            progress = state.progress,
            progressMessage = state.progressMessage,
        )

        DistributedLeasePhase.Verifying -> TaskExecutorExecution(
            status = TaskRunStatus.Verifying,
            externalRunId = leaseId,
            progress = state.progress,
            progressMessage = state.progressMessage,
        )

        DistributedLeasePhase.Completed -> TaskExecutorExecution(
            status = TaskRunStatus.Completed,
            externalRunId = leaseId,
            artifacts = state.artifacts,
            progress = 1f,
            progressMessage = attributed(state.progressMessage ?: "Remote execution completed", state.workerNodeId),
        )

        DistributedLeasePhase.Failed -> TaskExecutorExecution(
            status = TaskRunStatus.Failed,
            externalRunId = leaseId,
            artifacts = state.artifacts,
            progress = state.progress,
            progressMessage = attributed(
                state.failureMessage ?: state.progressMessage ?: "Remote execution failed",
                state.workerNodeId,
            ),
        )

        DistributedLeasePhase.Cancelled -> TaskExecutorExecution(
            status = TaskRunStatus.Failed,
            externalRunId = leaseId,
            progress = state.progress,
            progressMessage = state.progressMessage ?: "Remote execution was cancelled",
        )
    }

    private fun forget(split: SplitRun) {
        fun String.belongsToSplit() = this == split.id || startsWith("${split.id}#")
        localJobs.filterKeys { it.belongsToSplit() }.forEach { (key, job) ->
            job.cancel()
            localJobs.remove(key)
        }
        localOutcomes.keys.removeAll { it.belongsToSplit() }
        split.remoteIndices().forEach { pinnedPeers.remove(split.leaseId(it)) }
    }

    /** Names the node that ran the lease. The relay reports it from that node's authenticated session. */
    private fun attributed(message: String, workerNodeId: String?): String =
        if (workerNodeId.isNullOrBlank()) message else "$message (ran on $workerNodeId)"

    /** The relay reads lease IDs, so this one names nothing: a hash of the run, the task run and the attempt. */
    private fun leaseId(context: TaskExecutorContext): String = "distributed:" + Sha256.hex(
        listOf(context.run.id.value, context.taskRun.id.value, context.taskRun.attempt.toString())
            .joinToString("\n").encodeToByteArray(),
    ).take(32)

    /**
     * A split task's external run ID, `split:<slices>:<L|R>:<base lease ID>` (L: slice 0 stays on this device), which is all that
     * is needed to find its leases again after a restart.
     */
    private data class SplitRun(val count: Int, val local: Boolean, val baseId: String) {
        val id: String get() = "split:$count:${if (local) "L" else "R"}:$baseId"
        fun leaseId(index: Int): String = "$baseId:slice$index"
        fun remoteIndices(): IntRange = (if (local) 1 else 0) until count

        companion object {
            fun parse(externalRunId: String): SplitRun? {
                val parts = externalRunId.split(":", limit = 4)
                if (parts.size != 4 || parts[0] != "split") return null
                val count = parts[1].toIntOrNull() ?: return null
                return SplitRun(count, parts[2] == "L", parts[3])
            }
        }
    }

    private companion object {
        const val LOCAL_POLL_MILLIS = 500L
        val UNCLAIMED = setOf(DistributedLeasePhase.Publishing, DistributedLeasePhase.Pending)
    }
}

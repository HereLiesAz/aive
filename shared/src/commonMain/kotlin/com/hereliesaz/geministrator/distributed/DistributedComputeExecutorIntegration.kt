package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegration

class DistributedComputeExecutorIntegration(
    private val gateway: DistributedComputeGateway,
) : TaskExecutorIntegration {
    override fun supports(executor: TaskExecutor): Boolean =
        executor is TaskExecutor.Distributed && gateway.isAvailable()

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
        val distributed = context.executor as? TaskExecutor.Distributed
            ?: error("DistributedComputeExecutorIntegration requires TaskExecutor.Distributed")
        val leaseId = leaseId(context)
        // Strip artifacts from all other tasks' TaskRuns to avoid broadcasting the full
        // WorkflowRun's artifact payloads to every worker node. Only the dispatched task's
        // artifacts are needed for execution.
        val dispatchedTaskId = context.task.id
        val strippedTaskRuns = context.run.taskRuns.mapValues { (taskId, taskRun) ->
            if (taskId == dispatchedTaskId) taskRun else taskRun.copy(artifacts = emptyList())
        }
        val strippedRun = context.run.copy(taskRuns = strippedTaskRuns)
        gateway.submit(
            DistributedTaskEnvelope(
                leaseId = leaseId,
                originNodeId = gateway.localNodeId,
                project = context.project,
                definition = context.definition,
                run = strippedRun,
                task = context.task,
                taskRun = context.taskRun,
                role = context.role,
                delegatedExecutor = distributed.delegate,
                requirements = distributed.requirements,
                submittedAtEpochMillis = context.nowEpochMillis,
            ),
        )
        return TaskExecutorExecution(
            status = TaskRunStatus.Running,
            externalRunId = leaseId,
            progressMessage = "Waiting for an eligible compute node",
        )
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution {
        val leaseId = context.taskRun.externalRunId ?: leaseId(context)
        val state = gateway.leaseState(leaseId)
            ?: return TaskExecutorExecution(
                status = TaskRunStatus.Running,
                externalRunId = leaseId,
                progress = context.taskRun.progress,
                progressMessage = "Waiting for relay state",
            )

        return when (state.phase) {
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
    }

    /** Only the lease's origin may cancel it, and this node is that origin. Cancelling twice is harmless. */
    override suspend fun cancel(context: TaskExecutorContext) {
        val leaseId = context.taskRun.externalRunId ?: return
        gateway.cancel(leaseId, "Workflow run ${context.run.id.value} was cancelled")
    }

    /** Names the node that ran the lease. The relay reports it from that node's authenticated session. */
    private fun attributed(message: String, workerNodeId: String?): String =
        if (workerNodeId.isNullOrBlank()) message else "$message (ran on $workerNodeId)"

    /** The relay reads lease IDs, so this one names nothing: a hash of the run, the task run and the attempt. */
    private fun leaseId(context: TaskExecutorContext): String = "distributed:" + Sha256.hex(
        listOf(context.run.id.value, context.taskRun.id.value, context.taskRun.attempt.toString())
            .joinToString("\n").encodeToByteArray(),
    ).take(32)
}

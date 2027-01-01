package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.domain.EscalationPolicy
import com.hereliesaz.geministrator.domain.RetryReason
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import uniffi.aive_ffi.EscalationKind
import uniffi.aive_ffi.FailingTaskFacts
import uniffi.aive_ffi.FailureDecisionKind
import uniffi.aive_ffi.FailureEntryKind
import uniffi.aive_ffi.FailureFacts
import uniffi.aive_ffi.FailurePolicyFacts
import uniffi.aive_ffi.FailureReasonKind
import uniffi.aive_ffi.FailureWaiterFacts
import uniffi.aive_ffi.JustFailedFacts
import uniffi.aive_ffi.TaskRunStatusKind
import uniffi.aive_ffi.WorkflowRunStatusKind
import uniffi.aive_ffi.handleTaskFailure
import uniffi.aive_ffi.routeTaskFailure
import uniffi.aive_ffi.FailureRoute as NativeFailureRoute

internal actual fun failureStep(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    taskDefinitionId: TaskDefinitionId,
    retryReason: RetryReason,
    nowEpochMillis: Long,
    allowRetry: Boolean,
    allowReassign: Boolean,
): FailureStep {
    NativeCore.require()
    val task = requireNotNull(definition.tasks.firstOrNull { it.id == taskDefinitionId }) {
        "Task ${taskDefinitionId.value} is not defined"
    }
    val taskRun = requireNotNull(run.taskRuns[taskDefinitionId]) {
        "Task run ${taskDefinitionId.value} is missing"
    }
    val escalation = task.escalationPolicy
    val answer = handleTaskFailure(
        FailureFacts(
            task = FailingTaskFacts(
                id = taskDefinitionId.value,
                runId = taskRun.id.value,
                status = nativeStatus(taskRun.status),
                attempt = taskRun.attempt,
                failedProviders = taskRun.failedProviders.size,
                heldAttempts = taskRun.heldAttempts,
            ),
            policy = FailurePolicyFacts(
                maxAttempts = task.retryPolicy.maxAttempts,
                retryOn = task.retryPolicy.retryOn.map { nativeReason(it) },
                includeFailureContext = task.retryPolicy.includeFailureContext,
                escalation = when (escalation) {
                    EscalationPolicy.FailWorkflow -> EscalationKind.FAIL_WORKFLOW
                    EscalationPolicy.RequireHumanDecision -> EscalationKind.REQUIRE_HUMAN_DECISION
                    is EscalationPolicy.Reassign -> EscalationKind.REASSIGN
                },
                reassignRole = (escalation as? EscalationPolicy.Reassign)?.roleId?.value,
                optional = task.optional,
            ),
            reason = nativeReason(retryReason),
            allowRetry = allowRetry,
            allowReassign = allowReassign,
            nowEpochMillis = nowEpochMillis,
            retryBaseMillis = EcologyValueBook.at(run.createdAtEpochMillis).retryBaseMillis?.toLong(),
            retryMaxMillis = EcologyValueBook.at(run.createdAtEpochMillis).retryMaxMillis?.toLong(),
            // The run's tasks in the run's order, then the definition's tasks with no run: they still carry the chain.
            tasks = run.taskRuns.map { (id, other) ->
                val defined = definition.tasks.firstOrNull { it.id == id }
                FailureWaiterFacts(
                    id = id.value,
                    dependsOn = defined?.dependsOn?.map { it.value }.orEmpty(),
                    status = nativeStatus(other.status),
                    conditionAlways = defined?.condition is TaskCondition.Always,
                )
            } + definition.tasks.filter { it.id !in run.taskRuns }.map { defined ->
                FailureWaiterFacts(
                    id = defined.id.value,
                    dependsOn = defined.dependsOn.map { it.value },
                    status = null,
                    conditionAlways = defined.condition is TaskCondition.Always,
                )
            },
        ),
    )
    answer.refusal?.let { throw IllegalArgumentException("Illegal task transition: ${domainStatus(it.from)} -> ${domainStatus(it.to)}") }
    return FailureStep(
        decision = when (answer.decision) {
            FailureDecisionKind.RETRY -> FailureDecision.Retry(answer.attempt)
            FailureDecisionKind.REQUIRE_HUMAN_DECISION -> FailureDecision.RequireHumanDecision
            FailureDecisionKind.REASSIGN -> FailureDecision.Reassign(RoleDefinitionId(checkNotNull(answer.reassignRole)))
            FailureDecisionKind.FAIL_WORKFLOW -> FailureDecision.FailWorkflow
        },
        entries = answer.entries.map {
            when (it.kind) {
                FailureEntryKind.RETRY_SCHEDULED -> FailureEntry.RetryScheduled(it.nextAttempt, it.delayMillis)
                FailureEntryKind.HUMAN_DECISION_REQUIRED -> FailureEntry.HumanDecisionRequired
                FailureEntryKind.TASK_ESCALATED -> FailureEntry.TaskEscalated(it.role?.let(::RoleDefinitionId))
                FailureEntryKind.TASK_FAILED -> FailureEntry.TaskFailed
                FailureEntryKind.WORKFLOW_FAILED -> FailureEntry.WorkflowFailed
                FailureEntryKind.TASK_CANCELLED -> FailureEntry.TaskCancelled(TaskDefinitionId(it.task))
            }
        },
        taskStatus = domainStatus(answer.taskStatus),
        attempt = answer.attempt,
        retryNotBefore = answer.retryNotBefore,
        keepFailureContext = answer.keepFailureContext,
        runStatus = answer.runStatus?.let {
            when (it) {
                WorkflowRunStatusKind.CREATED -> WorkflowRunStatus.Created
                WorkflowRunStatusKind.RUNNING -> WorkflowRunStatus.Running
                WorkflowRunStatusKind.AWAITING_HUMAN -> WorkflowRunStatus.AwaitingHuman
                WorkflowRunStatusKind.COMPLETED -> WorkflowRunStatus.Completed
                WorkflowRunStatusKind.FAILED -> WorkflowRunStatus.Failed
                WorkflowRunStatusKind.CANCELLED -> WorkflowRunStatus.Cancelled
            }
        },
        cancelled = answer.cancelled.map { TaskDefinitionId(it) },
    )
}

internal actual fun failureRoute(taskRun: TaskRun, previousStatus: TaskRunStatus?, optional: Boolean): FailureRoute {
    NativeCore.require()
    val route = routeTaskFailure(
        JustFailedFacts(
            optional = optional,
            timedOutAttempts = taskRun.timedOutAttempts.toUInt(),
            code = taskRun.blockingReason?.code.orEmpty(),
            was = previousStatus?.let(::nativeStatus),
        ),
    )
    return when (route) {
        NativeFailureRoute.TimedOut -> FailureRoute.TimedOut
        NativeFailureRoute.NoSecondTry -> FailureRoute.NoSecondTry
        NativeFailureRoute.OutputRejected -> FailureRoute.OutputRejected
        is NativeFailureRoute.Policy -> FailureRoute.Policy(
            when (route.reason) {
                FailureReasonKind.PROVIDER_FAILURE -> RetryReason.ProviderFailure
                FailureReasonKind.PLAN_REJECTED -> RetryReason.PlanRejected
                FailureReasonKind.VERIFICATION_FAILED -> RetryReason.VerificationFailed
                FailureReasonKind.TESTS_FAILED -> RetryReason.TestsFailed
                FailureReasonKind.INTEGRATION_CONFLICT -> RetryReason.IntegrationConflict
            },
        )
    }
}

private fun nativeReason(reason: RetryReason): FailureReasonKind = when (reason) {
    RetryReason.ProviderFailure -> FailureReasonKind.PROVIDER_FAILURE
    RetryReason.PlanRejected -> FailureReasonKind.PLAN_REJECTED
    RetryReason.VerificationFailed -> FailureReasonKind.VERIFICATION_FAILED
    RetryReason.TestsFailed -> FailureReasonKind.TESTS_FAILED
    RetryReason.IntegrationConflict -> FailureReasonKind.INTEGRATION_CONFLICT
}

internal fun domainStatus(kind: TaskRunStatusKind): TaskRunStatus = when (kind) {
    TaskRunStatusKind.CREATED -> TaskRunStatus.Created
    TaskRunStatusKind.BLOCKED -> TaskRunStatus.Blocked
    TaskRunStatusKind.READY -> TaskRunStatus.Ready
    TaskRunStatusKind.PLANNING -> TaskRunStatus.Planning
    TaskRunStatusKind.AWAITING_APPROVAL -> TaskRunStatus.AwaitingApproval
    TaskRunStatusKind.RUNNING -> TaskRunStatus.Running
    TaskRunStatusKind.VERIFYING -> TaskRunStatus.Verifying
    TaskRunStatusKind.RETRYING -> TaskRunStatus.Retrying
    TaskRunStatusKind.COMPLETED -> TaskRunStatus.Completed
    TaskRunStatusKind.FAILED -> TaskRunStatus.Failed
    TaskRunStatusKind.ESCALATED -> TaskRunStatus.Escalated
    TaskRunStatusKind.CANCELLED -> TaskRunStatus.Cancelled
}

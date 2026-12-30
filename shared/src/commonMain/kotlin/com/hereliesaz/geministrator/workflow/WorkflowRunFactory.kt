package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.ROLE_COLLECTION_MARKER_ID
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.policy.ApprovalEvidence
import com.hereliesaz.geministrator.template.StepInstantiation
import com.hereliesaz.geministrator.policy.InProcessPolicyDecisionPoint
import com.hereliesaz.geministrator.policy.PolicyAction
import com.hereliesaz.geministrator.policy.PolicyContext
import com.hereliesaz.geministrator.policy.PolicyDecision
import com.hereliesaz.geministrator.policy.PolicyRequest
import com.hereliesaz.geministrator.policy.PolicyResource
import com.hereliesaz.geministrator.policy.PolicySubject
import com.hereliesaz.geministrator.policy.isAllowed
import com.hereliesaz.geministrator.policy.isDenied

object WorkflowRunFactory {
    const val EXECUTOR_INTEGRATION_UNAVAILABLE = "EXECUTOR_INTEGRATION_UNAVAILABLE"
    /** A step that declares an effect was dispatched, and a restart left no confirmed outcome: the keeper decides. */
    const val OUTCOME_UNCERTAIN = "OUTCOME_UNCERTAIN"
    const val CONTRACT_INPUT_MISSING = "CONTRACT_INPUT_MISSING"
    const val APPROVAL_NOT_GRANTED = "APPROVAL_NOT_GRANTED"
    /** A task skipped because its condition was not met: a branch not taken, not a failure. */
    const val CONDITION_NOT_MET = "CONDITION_NOT_MET"

    /** A creature that never ran because a task it waited on failed and the run ended failed. */
    const val UPSTREAM_FAILED = "UPSTREAM_FAILED"
    /** A task not yet released: something it depends on has not settled. */
    const val WAITING_FOR_DEPENDENCIES = "WAITING_FOR_DEPENDENCIES"

    fun create(
        definition: WorkflowDefinition,
        workflowRunId: WorkflowRunId,
        projectId: ProjectId,
        objective: String,
        nowEpochMillis: Long,
        taskRunIdFactory: (TaskDefinitionId) -> TaskRunId,
        repository: RepositoryRef? = null,
        roles: Collection<RoleDefinition> = emptyList(),
        /** Runs this run continues (one) or merges (several); empty for a root run. */
        parentWorkflowRunIds: List<WorkflowRunId> = emptyList(),
        /** Where [objective] came from; anything but the keeper's own typing counts as an input to every task. */
        objectiveProvenance: ContextProvenance = ContextProvenance.KeeperWritten,
    ): WorkflowRun {
        WorkflowGraphValidator.requireValid(definition)
        val rolesById = roles.associateBy(RoleDefinition::id)

        val taskRuns = definition.tasks.associate { task ->
            val conditionTask = when (val c = task.condition) {
                is TaskCondition.Always -> null
                is TaskCondition.OnAnyOutcome -> c.ofTask
                is TaskCondition.OnFailure -> c.ofTask
            }
            val blocked = task.dependsOn.isNotEmpty() ||
                (conditionTask != null && conditionTask != task.id)
            // A step with nothing before it is still held when a required input has no value.
            val missingInput = task.contract?.let(StepInstantiation::missingInputs).orEmpty()
            val status = if (blocked || missingInput.isNotEmpty()) TaskRunStatus.Blocked else TaskRunStatus.Ready
            task.id to TaskRun(
                id = taskRunIdFactory(task.id),
                taskDefinitionId = task.id,
                status = status,
                assignedRoleId = task.roleId,
                executor = task.effectiveExecutor(task.roleId?.let(rolesById::get)),
                blockingReason = if (!blocked && missingInput.isNotEmpty()) {
                    BlockingReason(
                        code = CONTRACT_INPUT_MISSING,
                        message = "This step needs its ${missingInput.joinToString(", ")} before it can start.",
                    )
                } else if (status == TaskRunStatus.Blocked) {
                    BlockingReason(
                        code = WAITING_FOR_DEPENDENCIES,
                        message = "Waiting for task dependencies.",
                    )
                } else {
                    null
                },
            )
        }

        return WorkflowRun(
            reviewOwed = true,
            id = workflowRunId,
            projectId = projectId,
            workflowDefinitionId = definition.id,
            objective = objective,
            status = WorkflowRunStatus.Created,
            taskRuns = taskRuns,
            createdAtEpochMillis = nowEpochMillis,
            updatedAtEpochMillis = nowEpochMillis,
            repositorySnapshot = repository,
            definitionSnapshot = definition,
            roleSnapshot = roles
                .filterNot { it.id.value == ROLE_COLLECTION_MARKER_ID }
                .distinctBy(RoleDefinition::id),
            parentWorkflowRunIds = parentWorkflowRunIds.distinct(),
            objectiveProvenance = objectiveProvenance,
        )
    }

    /**
     * Releases blocked tasks whose dependencies settled. [onPolicyDecision] hears each non-allow
     * policy decision made here (a repository mutation cancelled for want of a granted approval),
     * so a caller with an event sink can record it on the run timeline.
     *
     * A task in [undecidedFailures] has just been marked Failed and its failure policy has not run
     * yet (it may be retried, restarted on another provider or reassigned), so for what waits on it
     * it is still working: a failure handler or an any-outcome task is released only once the
     * failure is settled, not while the failed task is about to run again.
     */
    fun refreshReadiness(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        nowEpochMillis: Long,
        undecidedFailures: Set<TaskDefinitionId> = emptySet(),
        onPolicyDecision: ((PolicyRequest, PolicyDecision) -> Unit)? = null,
    ): WorkflowRun {
        val definitionsById = definition.tasks.associateBy { it.id }
        // Which blocked tasks their dependencies release, skip or leave waiting: on Android and the desktop one call
        // into Rust.
        val settlements = settleDependencies(definition, run, undecidedFailures)
        val refreshed = run.taskRuns.mapValues { (taskId, taskRun) ->
            if (taskRun.status != TaskRunStatus.Blocked) return@mapValues taskRun
            val task = definitionsById[taskId] ?: return@mapValues taskRun
            // Held by something other than its dependencies (an unavailable executor, a spend circuit breaker): not settled here.
            val settlement = settlements[taskId] ?: return@mapValues taskRun
            val conditionMet = settlement.met
            val conditionUnreachable = settlement.unreachable

            val veto = if (conditionMet) {
                releaseVeto(definition, run, task, settlement.grantedApprovalAncestor, onPolicyDecision)
            } else {
                null
            }
            when {
                veto != null -> taskRun.copy(
                    status = if (veto.cancel) TaskRunStatus.Cancelled else TaskRunStatus.Blocked,
                    blockingReason = BlockingReason(code = veto.code, message = veto.message),
                )
                conditionMet -> taskRun.copy(
                    status = TaskRunStatus.Ready,
                    blockingReason = null,
                )
                conditionUnreachable -> taskRun.copy(
                    status = TaskRunStatus.Cancelled,
                    blockingReason = BlockingReason(code = CONDITION_NOT_MET, message = CONDITION_NOT_MET_MESSAGE),
                )
                else -> taskRun
            }
        }

        // Unchanged readiness leaves the run untouched, so an idle cycle can recognise it has
        // nothing to do instead of rewriting the run every second.
        if (refreshed == run.taskRuns) return run
        return run.copy(
            taskRuns = refreshed,
            updatedAtEpochMillis = nowEpochMillis,
        )
    }

    /** Kotlin's veto on releasing a task whose dependencies are met: the blocking [code] and [message], and whether the task is [cancel]led. */
    internal data class ReleaseVeto(val code: String, val message: String, val cancel: Boolean)

    /** The blocking message of a task whose condition can never be met. */
    internal const val CONDITION_NOT_MET_MESSAGE: String = "Task condition was not satisfied; task will not run."

    /**
     * Whether a task whose dependencies are met may be released: a repository mutation or a step that declares an effect needs an approval
     * that was actually granted ([grantedApprovalAncestor]); a step whose required input has no value, or a check-work step whose work
     * cannot be reviewed, stays held with the reason in plain words. Each non-allow policy decision is passed to [onPolicyDecision].
     * Null releases the task. The rule [refreshReadiness] applies, and what the machine's `CheckRelease` effect asks of Kotlin.
     */
    internal fun releaseVeto(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        task: TaskDefinition,
        grantedApprovalAncestor: Boolean,
        onPolicyDecision: ((PolicyRequest, PolicyDecision) -> Unit)? = null,
    ): ReleaseVeto? {
        val taskId = task.id
        // A repository mutation runs only after a person approved it. The validator demands an
        // approval ancestor, but a skipped or cancelled approval also settles as "terminal", so
        // the policy decision point checks that one was actually granted before releasing it.
        val repositoryOperation = task.executor.withoutPlacement() as? TaskExecutor.RepositoryOperation
        val repositoryDenial = if (repositoryOperation != null && repositoryOperation.isMutation()) {
            val request = PolicyRequest(
                subject = PolicySubject.System,
                action = PolicyAction.RunRepositoryOperation(repositoryOperation.operation),
                resource = PolicyResource.task(taskId, run.repositorySnapshot),
                context = PolicyContext(
                    workflowRunId = run.id,
                    taskDefinitionId = taskId,
                    approval = if (grantedApprovalAncestor) ApprovalEvidence.Granted else ApprovalEvidence.None,
                ),
            )
            InProcessPolicyDecisionPoint.decide(request)
                .takeUnless { it.isAllowed }
                ?.also { onPolicyDecision?.invoke(request, it) }
        } else {
            null
        }
        // A step that declares an effect runs only with a person's approval: its plan gate, or an
        // approval step before it that was actually granted (invariant 15).
        val stepDenial = if (task.isEffectfulStep()) {
            val request = PolicyRequest(
                subject = PolicySubject.System,
                action = PolicyAction.CallTool(
                    tool = task.contract?.allowedTools?.firstOrNull() ?: task.name,
                    mutating = true,
                    stepEffect = true,
                ),
                resource = PolicyResource.task(taskId, run.repositorySnapshot),
                context = PolicyContext(
                    workflowRunId = run.id,
                    taskDefinitionId = taskId,
                    approval = stepApprovalEvidence(task, hasApprovalAncestor = grantedApprovalAncestor, granted = grantedApprovalAncestor),
                ),
            )
            InProcessPolicyDecisionPoint.decide(request)
                .takeIf { it is PolicyDecision.RequireApproval || it.isDenied }
                ?.also { onPolicyDecision?.invoke(request, it) }
        } else {
            null
        }
        val mutationDenial = repositoryDenial ?: stepDenial
        // A step whose required input has no value stays held, with the reason in plain words.
        val missingInput = task.contract?.let(StepInstantiation::missingInputs).orEmpty()
        // A check-work step whose work is an untemplated step's output that cannot be reviewed stays held, with the reason in plain words.
        val checkRefusal = if (missingInput.isEmpty()) {
            (CheckWorkWrap.decide(definition, run, task) as? CheckWorkWrapDecision.Refuse)?.reason
        } else {
            null
        }
        return when {
            checkRefusal != null -> ReleaseVeto(CheckWorkWrap.CHECK_WORK_REFUSED, checkRefusal, cancel = false)
            missingInput.isNotEmpty() ->
                ReleaseVeto(CONTRACT_INPUT_MISSING, "This step needs its ${missingInput.joinToString(", ")} before it can start.", cancel = false)
            mutationDenial != null -> ReleaseVeto(APPROVAL_NOT_GRANTED, mutationDenial.reason, cancel = true)
            else -> null
        }
    }
}

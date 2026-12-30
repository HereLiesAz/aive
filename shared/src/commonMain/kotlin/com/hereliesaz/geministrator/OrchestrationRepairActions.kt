package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.policy.auditEvent
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.OrchestrationFailure
import com.hereliesaz.geministrator.orchestration.OrchestrationPacket
import com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep
import com.hereliesaz.geministrator.orchestration.OrchestrationRole
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.workflow.ApprovalGateCoordinator
import com.hereliesaz.geministrator.workflow.OrchestratedWorkflowFactory
import com.hereliesaz.geministrator.workflow.WorkflowApprovalService
import com.hereliesaz.geministrator.workflow.WorkflowDefinitionPreparer
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.hereliesaz.geministrator.workflow.nestedDecision
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.serialization.Serializable

/*
 * What the planner is told, what a repair may not do and what each step keeps are the queen's, in Rust
 * (`rust/crates/aive-queen`, `residual`).
 */

@Serializable
private data class ResidualFailed(val progress: String?, val blocking: String?)

@Serializable
private data class ResidualRepairBrief(val currentState: String, val instruction: String, val failureSummary: String)

@Serializable
private data class ResidualRepair(
    val completed: List<String>, val current: List<OrchestrationPlanStep>, val repaired: List<OrchestrationPlanStep>,
)

@Serializable
private data class ResidualCarried(val id: String, val priorStatus: TaskRunStatus?, val priorAttempt: Int?)

@Serializable
private data class ResidualMerge(val failedId: String, val failedAttempt: Int, val steps: List<ResidualCarried>)

@Serializable
private data class ResidualStart(val keepPrior: Boolean, val attempt: Int?)

@OptIn(ExperimentalTime::class)
suspend fun ApplicationRuntime.repairFailureEscalation(
    taskDefinitionId: TaskDefinitionId,
    orchestrationRuntime: OrchestrationAgentRuntime,
    note: String = "Failure escalation approved; repaired plan scheduled",
) {
    val live = state.value as? ApplicationRuntimeState.Live
        ?: error("No active workflow is loaded")
    val presentation = live.presentation
    val failedTaskRun = requireNotNull(presentation.run.taskRuns[taskDefinitionId]) {
        "Task ${taskDefinitionId.value} has no runtime state"
    }
    if (failedTaskRun.nestedDecision() == TaskRunStatus.Escalated) {
        // A nested child's step is not part of this plan to repair: the approval is a retry in the child.
        decideFailureEscalation(taskDefinitionId, approved = true, note = note)
        return
    }
    require(failedTaskRun.status == TaskRunStatus.Escalated) {
        "Task ${taskDefinitionId.value} is not awaiting an escalation decision"
    }

    val roles = com.hereliesaz.geministrator.template.LaunchRoles.resolve(activeRoles(resolveRoleCollection(persistence.roles.all())))
    val completedTaskIds = presentation.run.taskRuns
        .filterValues { it.status == TaskRunStatus.Completed }
        .keys
        .mapTo(mutableSetOf()) { it.value }
    val brief = askQueenRules<ResidualFailed, ResidualRepairBrief>(
        "residual.repairBrief",
        ResidualFailed(failedTaskRun.progressMessage, failedTaskRun.blockingReason?.message),
    )
    val packet = OrchestrationPacket(
        objective = presentation.run.objective,
        currentState = brief.currentState,
        acceptanceCriteria = presentation.definition.tasks
            .flatMap { task -> task.acceptanceCriteria.map { it.description } }
            .distinct(),
        availableAgents = roles.map { role ->
            OrchestrationRole(
                id = role.id.value,
                name = role.name,
                authorities = role.authorities.map { it.name }.sorted(),
            )
        },
        artifacts = presentation.run.taskRuns.values
            .flatMap { it.artifacts }
            .map { it.id.value },
        previousSteps = presentation.run.taskRuns
            .filterValues { it.status == TaskRunStatus.Completed }
            .keys
            .map { it.value },
        currentPlan = presentation.definition.tasks.map { task ->
            OrchestrationPlanStep(
                id = task.id.value,
                name = task.name,
                objective = task.objective,
                roleId = requireNotNull(task.roleId) {
                    "Orchestration plan task ${task.id.value} has no role"
                }.value,
                dependsOn = task.dependsOn.map { it.value }.sorted(),
                requiresHumanApproval = task.approvalPolicy != com.hereliesaz.geministrator.domain.ApprovalPolicy.None,
                place = task.place,
            )
        },
        failures = listOf(
            OrchestrationFailure(
                stepId = taskDefinitionId.value,
                summary = brief.failureSummary,
                attempt = failedTaskRun.attempt,
            ),
        ),
        instruction = brief.instruction,
    )

    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(
        listOf(presentation.run.id.value), captureWorkflowId = presentation.run.id.value,
    )
    val repairPlan = try {
        memory.planner(orchestrationRuntime, com.hereliesaz.geministrator.domain.BuiltInRoles.Planner.id.value).repair(packet)
    } finally {
        memory.flushReplies()
    }
    askQueenRules<ResidualRepair, String?>(
        "residual.repairProblem",
        ResidualRepair(completedTaskIds.toList(), packet.currentPlan, repairPlan.steps),
    )?.let { throw IllegalArgumentException(it) }

    val repairedDefinition = OrchestratedWorkflowFactory.create(
        id = presentation.definition.id,
        objective = presentation.run.objective,
        plan = repairPlan,
        packet = packet,
        roles = roles,
        templates = com.hereliesaz.geministrator.template.DeviceTemplates.catalog(),
    )
    val preparedDefinition = WorkflowDefinitionPreparer(providerRegistry, roles)
        .prepare(repairedDefinition, presentation.project.repository)

    val now = Clock.System.now().toEpochMilliseconds()
    val gateId = ApprovalGateId(
        "failure:${presentation.run.id.value}:${taskDefinitionId.value}:${failedTaskRun.attempt}",
    )
    val approvalService = WorkflowApprovalService(
        gateRepository = persistence.approvalGates,
        gateCoordinator = ApprovalGateCoordinator(
            repository = persistence.approvalGates,
            eventSink = RepositoryWorkflowEventSink(persistence.events),
        ),
        sessionGateway = sessionGateway,
        failureEscalationDecisionStore = persistence,
    )
    val approvedRun = approvalService.decideFailureEscalation(
        run = presentation.run,
        gateId = gateId,
        approved = true,
        decidedByRoleId = null,
        note = note,
        nowEpochMillis = now,
    )

    val freshRun = WorkflowRunFactory.create(
        definition = preparedDefinition,
        workflowRunId = approvedRun.id,
        projectId = approvedRun.projectId,
        objective = approvedRun.objective,
        nowEpochMillis = now,
        taskRunIdFactory = { taskId ->
            TaskRunId("${approvedRun.id.value}:${taskId.value}:repair-${failedTaskRun.attempt + 1}")
        },
        // A repair rebuilds the same run: it keeps the run's own lineage, it does not continue itself.
        parentWorkflowRunIds = approvedRun.parentWorkflowRunIds,
        objectiveProvenance = approvedRun.objectiveProvenance,
    )
    val freshSteps = freshRun.taskRuns.entries.toList()
    val starts = askQueenRules<ResidualMerge, List<ResidualStart>>(
        "residual.repairMerge",
        ResidualMerge(
            taskDefinitionId.value,
            failedTaskRun.attempt,
            freshSteps.map { (taskId, _) ->
                val prior = approvedRun.taskRuns[taskId]
                ResidualCarried(taskId.value, prior?.status, prior?.attempt)
            },
        ),
    )
    val mergedTaskRuns = freshSteps.zip(starts).associate { (fresh, start) ->
        val (taskId, freshTaskRun) = fresh
        taskId to if (start.keepPrior) {
            approvedRun.taskRuns.getValue(taskId)
        } else {
            start.attempt?.let { freshTaskRun.copy(attempt = it) } ?: freshTaskRun
        }
    }
    val policyEvents = mutableListOf<WorkflowEvent>()
    val repairedRun = WorkflowRunFactory.refreshReadiness(
        definition = preparedDefinition,
        run = freshRun.copy(
            status = WorkflowRunStatus.Running,
            taskRuns = mergedTaskRuns,
            createdAtEpochMillis = approvedRun.createdAtEpochMillis,
            updatedAtEpochMillis = now,
        ),
        nowEpochMillis = now,
        onPolicyDecision = { request, decision -> request.auditEvent(decision, now)?.let(policyEvents::add) },
    ).copy(status = WorkflowRunStatus.Running)

    persistence.definitions.put(preparedDefinition)
    persistence.runs.put(repairedRun)
    policyEvents.forEach { persistence.events.append(it) }
    refresh()
}

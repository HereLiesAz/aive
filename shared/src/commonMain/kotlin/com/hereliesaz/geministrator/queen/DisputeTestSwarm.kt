package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.AcceptanceCriterion
import com.hereliesaz.geministrator.domain.EnvironmentPlanningPolicy
import com.hereliesaz.geministrator.domain.IntegrationPolicy
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.TimeLimit
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import kotlinx.serialization.Serializable

/** The id of the Reviewer's report step in the test swarm. */
const val TEST_REPORT_TASK_ID = "dispute-test-report"

/** At most this many report lines are read back as facts. */
const val MAX_TEST_REPORT_FACTS = 5

@Serializable
private data class DisputeSwarmAsk(val dispute: Dispute, val request: InvestigationRequest, val reportTaskId: String)

@Serializable
private data class DisputeSwarmStep(val id: String, val name: String, val objective: String, val criterion: String)

@Serializable
private data class DisputeSwarm(
    val name: String, val description: String, val minutes: Int, val tries: List<DisputeSwarmStep>, val report: DisputeSwarmStep,
)

/**
 * The small swarm that tries the disputed options on a small generated task (Test investigation): one generic planner
 * creature per option, each told to work the option through on the same small task, and one generic reviewer creature that
 * reports how each did. Only options named in [request] and listed in [dispute] are tried, and only safe ones, so a test
 * never exercises something that relaxes a gate. Null when fewer than two options qualify. The swarm is built from the
 * dispute alone: no model writes it, and it is a Manual-integration swarm, evidence only.
 */
fun disputeTestDefinition(
    id: WorkflowDefinitionId,
    dispute: Dispute,
    request: InvestigationRequest,
    planner: RoleDefinition,
    reviewer: RoleDefinition,
): WorkflowDefinition? {
    val swarm = askQueenRules<DisputeSwarmAsk, DisputeSwarm?>(
        "dispute.testSwarm", DisputeSwarmAsk(dispute, request, TEST_REPORT_TASK_ID),
    ) ?: return null
    fun task(step: DisputeSwarmStep, role: RoleDefinition, after: Set<TaskDefinitionId>) = TaskDefinition(
        id = TaskDefinitionId(step.id),
        name = step.name,
        objective = step.objective,
        roleId = role.id,
        executor = TaskExecutor.RoleAgent(role.id),
        dependsOn = after,
        acceptanceCriteria = listOf(AcceptanceCriterion(step.criterion)),
        environmentPlanningPolicy = EnvironmentPlanningPolicy.NotRequired,
        timeLimit = TimeLimit.minutes(swarm.minutes),
    )
    val tries = swarm.tries.map { task(it, planner, emptySet()) }
    return WorkflowDefinition(
        id = id,
        name = swarm.name,
        description = swarm.description,
        tasks = tries + task(swarm.report, reviewer, tries.mapTo(linkedSetOf()) { it.id }),
        integrationPolicy = IntegrationPolicy.Manual,
        testDesignPolicy = TestDesignPolicy.None,
    )
}

/** What the test swarm for [dispute] is launched to do. */
internal fun disputeTestObjective(dispute: Dispute): String = askQueenRules("dispute.testObjective", dispute.question)

@Serializable
private data class DisputeReportAsk(val reportStatus: String?, val texts: List<String>, val runStatus: String, val maxFacts: Int)

/**
 * What the test swarm's Reviewer reported, as listed facts for one more ruling: null while the report is not complete and the
 * run is still going; an empty list when the run ended without a complete report (nothing to read back). Otherwise the first
 * non-empty lines of the report, each one line, capped, marked as untrusted reference (the report is text written by a model).
 */
fun testReportFacts(run: com.hereliesaz.geministrator.domain.WorkflowRun): List<String>? {
    val report = run.taskRuns.values.firstOrNull { it.taskDefinitionId.value == TEST_REPORT_TASK_ID }
    val texts = report?.takeIf { it.status == com.hereliesaz.geministrator.domain.TaskRunStatus.Completed }
        ?.artifacts?.mapNotNull { it.textContent }.orEmpty()
    return askQueenRules(
        "dispute.testReport", DisputeReportAsk(report?.status?.name, texts, run.status.name, MAX_TEST_REPORT_FACTS),
    )
}

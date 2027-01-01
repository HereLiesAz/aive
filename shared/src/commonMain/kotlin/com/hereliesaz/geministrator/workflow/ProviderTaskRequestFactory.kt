package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.releasedDependencies
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.leftOutOf
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.promptInstructions
import com.hereliesaz.geministrator.domain.effectiveAllowedTools
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.memory.memoryRepositoryKey
import com.hereliesaz.geministrator.orchestration.CapabilityAssessment
import com.hereliesaz.geministrator.orchestration.CompletionInput
import com.hereliesaz.geministrator.orchestration.CriterionEvidence
import com.hereliesaz.geministrator.orchestration.DeterministicLocalOrchestrationUtilities
import com.hereliesaz.geministrator.orchestration.EvidenceStatus
import com.hereliesaz.geministrator.orchestration.HandoffInput
import com.hereliesaz.geministrator.orchestration.LocalOrchestrationUtilityFamily
import com.hereliesaz.geministrator.orchestration.VerificationPlanningInput
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.headCommit
import com.hereliesaz.geministrator.providers.OnDeviceTextAgentProvider
import com.hereliesaz.geministrator.providers.PromptContext
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.policy.InProcessPolicyDecisionPoint
import com.hereliesaz.geministrator.policy.PolicyAction
import com.hereliesaz.geministrator.policy.PolicyContext
import com.hereliesaz.geministrator.policy.PolicyRequest
import com.hereliesaz.geministrator.policy.PolicyResource
import com.hereliesaz.geministrator.policy.PolicySubject
import com.hereliesaz.geministrator.policy.isAllowed
import kotlinx.serialization.json.Json

/**
 * The commit [task]'s working copy starts from: the nearest finished work upstream of it, looking past reviews, approvals and other
 * tasks that made no commit. Where several tasks are equally near, the one of the same role comes first, so a specialist goes on from
 * its own work; otherwise the last one listed. Held output is never built on. Null when nothing upstream has a commit.
 */
internal fun upstreamCommitOf(definition: WorkflowDefinition, run: WorkflowRun, task: TaskDefinition): String? {
    val byId = definition.tasks.associateBy(TaskDefinition::id)
    val excluded = definition.payloadRedactionPolicy.excludedArtifactKinds
    val seen = mutableSetOf(task.id)
    var level = definition.releasedDependencies(task)
    while (level.isNotEmpty()) {
        val near = level.filter { seen.add(it) }
        val found = near.mapNotNull { id ->
            run.taskRuns[id]?.artifacts?.filter { it.kind !in excluded }?.mapNotNull { it.headCommit() }?.lastOrNull()?.let { id to it }
        }
        if (found.isNotEmpty()) {
            val own = found.lastOrNull { (id, _) -> task.roleId != null && byId[id]?.roleId == task.roleId }
            return (own ?: found.last()).second
        }
        level = near.flatMap { id -> byId[id]?.let { definition.releasedDependencies(it) }.orEmpty() }
    }
    return null
}

/**
 * Builds the exact provider-facing request used for both initial dispatch and persisted-run resume.
 *
 * Keeping this in one place prevents restart from bypassing payload redaction or drifting from the
 * request shape the provider originally received. The local orchestration utility family contributes
 * bounded control context only; workflow persistence remains the execution source of truth.
 */
internal fun buildProviderTaskRequest(
    project: Project,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    task: TaskDefinition,
    taskRun: TaskRun,
    role: RoleDefinition,
    orchestrationUtilities: LocalOrchestrationUtilityFamily =
        DeterministicLocalOrchestrationUtilities,
    resolvedSurfaces: List<AiveRoleSurfaceEnvelope> = emptyList(),
    correctiveContext: List<PromptContextBlock> = emptyList(),
): AgentTaskRequest {
    val redaction = definition.payloadRedactionPolicy
    val objective = if (redaction.redactObjective) "[redacted]" else task.objective
    val roleInstructions = if (redaction.redactRoleInstructions) {
        swarmInstructions
    } else {
        "$swarmInstructions\n\n${role.promptInstructions()}"
    }
    val dependencyArtifacts = definition.releasedDependencies(task)
        .mapNotNull(run.taskRuns::get)
        .flatMap(TaskRun::artifacts)
        .filter { it.kind !in redaction.excludedArtifactKinds }

    val (utilityBlocks, handoffLeftOut) = buildUtilityPromptBlocks(
        definition = definition,
        run = run,
        task = task,
        role = role,
        objective = objective,
        dependencyArtifacts = dependencyArtifacts,
        redactTaskNames = redaction.redactObjective,
        orchestrationUtilities = orchestrationUtilities,
    )

    // A step that can change a linked repository stops for a person's approval of its plan unless the step names a policy of its own
    // (THREAT_MODEL invariant 4); a step that only reads, or that changes nothing, keeps whatever it had.
    val planPolicy = planApprovalPolicyFor(task, role, project)
    // The step's contract names its tools; a role's tool ceiling (none unless a selected revision set one) only narrows them.
    val allowedTools = if (task.usesHostFileContext) emptyList() else effectiveAllowedTools(task.contract?.takeUnless { it.startingPoint }?.allowedTools, role.toolCeiling)
    // The provider stops for approval unless the policy decision point lets the plan proceed.
    val requirePlanApproval = !InProcessPolicyDecisionPoint.decide(
        PolicyRequest(
            subject = PolicySubject.of(role),
            action = PolicyAction.ProceedPastPlan(planPolicy),
            resource = PolicyResource.task(task.id, project.repository),
            context = PolicyContext(workflowRunId = run.id, taskDefinitionId = task.id),
        ),
    ).isAllowed

    return AgentTaskRequest(
        taskRunId = taskRun.id,
        objective = objective,
        roleInstructions = roleInstructions,
        acceptanceCriteria = task.acceptanceCriteria,
        contextArtifacts = dependencyArtifacts.map { it.scannedForInjection() },
        upstreamCommit = upstreamCommitOf(definition, run, task),
        leftOut = handoffLeftOut,
        requiredArtifacts = task.requiredArtifacts,
        repository = task.providerRepositoryFor(project.repository),
        resources = task.resources,
        resourceTaskRuns = task.resources
            .filterIsInstance<com.hereliesaz.geministrator.domain.TaskResource.UpstreamArtifacts>()
            .firstOrNull()?.fromTasks?.takeIf { it.isNotEmpty() }
            ?.let { named -> named.mapNotNull { run.taskRuns[it]?.id }.toSet().takeIf { it.isNotEmpty() } },
        allowedTools = allowedTools,
        requirePlanApproval = requirePlanApproval,
        promptContext = PromptContext(
            stablePrefix = listOf(
                PromptContextBlock(
                    "Workflow objective",
                    if (redaction.redactObjective) "[redacted]" else run.objective,
                    ContextProvenance.KeeperWritten,
                ),
                PromptContextBlock(
                    OnDeviceTextAgentProvider.ROLE_BLOCK_LABEL,
                    if (redaction.redactRoleInstructions) "[redacted]" else role.promptInstructions(),
                    ContextProvenance.KeeperWritten,
                ),
            ),
            dynamicContext = buildList {
                add(PromptContextBlock("Task", objective, ContextProvenance.KeeperWritten))
                add(PromptContextBlock("Attempt", taskRun.attempt.toString(), ContextProvenance.KeeperWritten))
                add(stepSituationBlock(project, definition, run, task, role, allowedTools, requirePlanApproval))
                // What the last attempt got wrong, so this one can fix it (RetryPolicy.includeFailureContext).
                taskRun.lastFailure?.takeIf { it.isNotBlank() && taskRun.attempt > 1 }?.let {
                    add(PromptContextBlock("Last attempt was turned back", it, ContextProvenance.AgentArtifact))
                }
                if (resolvedSurfaces.isNotEmpty()) {
                    add(
                        PromptContextBlock(
                            "Attached role surfaces",
                            Json.encodeToString(
                                kotlinx.serialization.builtins.ListSerializer(AiveRoleSurfaceEnvelope.serializer()),
                                resolvedSurfaces,
                            ),
                        ),
                    )
                }
                // A check of an untemplated step's plain text is given the four generic criteria; a step with a template of its own is unchanged.
                (CheckWorkWrap.decide(definition, run, task) as? CheckWorkWrapDecision.Wrap)?.let {
                    add(PromptContextBlock("Criteria to check", it.requirements, ContextProvenance.KeeperWritten))
                }
                addAll(utilityBlocks)
                if (com.hereliesaz.geministrator.domain.ArtifactKind.TestResult !in redaction.excludedArtifactKinds) {
                    addAll(correctiveContext)
                }
            },
            reusePolicy = definition.promptReusePolicy,
            cacheNamespace = "${run.id.value}:${role.id.value}",
        ),
        orchestrationContext = AgentOrchestrationContext(
            projectId = project.id,
            workflowRunId = run.id,
            workflowDefinitionId = definition.id,
            taskDefinitionId = task.id,
            roleId = role.id,
            parentWorkflowRunIds = run.parentWorkflowRunIds,
            taskName = if (redaction.redactObjective) null else task.name,
            repositoryId = memoryRepositoryKey(project.repository),
            roleName = role.keeperName(),
            projectName = project.name,
        ),
    )
}

/**
 * Rough input size of [task] as the on-device provider would render it
 * ([OnDeviceTextAgentProvider.renderTask]): the role's instructions, the objective, its acceptance
 * criteria and the released upstream artifacts' text. Used before dispatch, when no request exists yet.
 */
internal fun estimateTaskInputTokens(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    task: TaskDefinition,
    role: RoleDefinition,
    correctiveContext: List<PromptContextBlock> = emptyList(),
): Int {
    val redaction = definition.payloadRedactionPolicy
    val artifactChars = definition.releasedDependencies(task)
        .mapNotNull(run.taskRuns::get)
        .flatMap(TaskRun::artifacts)
        .filter { it.kind !in redaction.excludedArtifactKinds }
        .sumOf { artifact -> artifact.textContent?.let { artifact.label.length + it.length } ?: 0 }
    val chars = task.objective.length +
        role.promptInstructions().length +
        task.acceptanceCriteria.sumOf { it.description.length } +
        artifactChars + correctiveContext.sumOf { it.label.length + it.content.length }
    return OnDeviceTextAgentProvider.estimateTokens(chars)
}

/** The runtime's own control summaries, with what their size limit left out of the handoff. */
private fun buildUtilityPromptBlocks(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    task: TaskDefinition,
    role: RoleDefinition,
    objective: String,
    dependencyArtifacts: List<com.hereliesaz.geministrator.domain.ArtifactRef>,
    redactTaskNames: Boolean,
    orchestrationUtilities: LocalOrchestrationUtilityFamily,
): Pair<List<PromptContextBlock>, Map<LeftOutKind, Int>> {
    val taskById = definition.tasks.associateBy { it.id }
    val dependencies = task.dependsOn.mapNotNull { dependencyId ->
        run.taskRuns[dependencyId]?.let { dependencyRun ->
            dependencyId to dependencyRun
        }
    }

    fun dependencyLabel(
        id: com.hereliesaz.geministrator.domain.TaskDefinitionId,
    ): String = if (redactTaskNames) {
        id.value
    } else {
        taskById[id]?.name ?: id.value
    }

    val execution = orchestrationUtilities.summarizeExecution(definition, run)
    val executionBlock = PromptContextBlock(
        "Execution state",
        buildString {
            if (redactTaskNames) {
                appendLine("Completed tasks: ${execution.completedSteps.size}")
                appendLine("Active tasks: ${execution.activeSteps.size}")
                appendLine("Blocked tasks: ${execution.blockedSteps.size}")
                appendLine("Failed/escalated tasks: ${execution.failedSteps.size}")
                append("Awaiting approval tasks: ${execution.waitingForApprovalSteps.size}")
            } else {
                appendLine("Completed: ${execution.completedSteps.joinToString().ifBlank { "none" }}")
                appendLine("Active: ${execution.activeSteps.joinToString().ifBlank { "none" }}")
                appendLine("Blocked: ${execution.blockedSteps.joinToString().ifBlank { "none" }}")
                appendLine("Failed/escalated: ${execution.failedSteps.joinToString().ifBlank { "none" }}")
                append("Awaiting approval: ${execution.waitingForApprovalSteps.joinToString().ifBlank { "none" }}")
                if (execution.criticalPath.size > 1) append("\nCritical path: ${execution.criticalPath.joinToString(" → ")}")
                if (execution.failureGroups.values.any { it.size > 1 }) {
                    execution.failureGroups.filterValues { it.size > 1 }.forEach { (pattern, tasks) ->
                        append("\nSame failure ($pattern): ${tasks.joinToString()}")
                    }
                }
            }
        },
    )

    val completionCriteria = dependencies.map { (dependencyId, dependencyRun) ->
        val evidenceIds = buildList {
            add("task-run:${dependencyRun.id.value}")
            dependencyRun.artifacts.forEach { add("artifact:${it.id.value}") }
        }
        CriterionEvidence(
            criterion = "${dependencyLabel(dependencyId)} reached a successful terminal state",
            evidenceIds = evidenceIds,
            status = when (dependencyRun.status) {
                TaskRunStatus.Completed -> EvidenceStatus.Passed
                TaskRunStatus.Failed,
                TaskRunStatus.Escalated,
                TaskRunStatus.Cancelled,
                -> EvidenceStatus.Failed
                TaskRunStatus.Blocked -> EvidenceStatus.Blocked
                else -> EvidenceStatus.NotRun
            },
        )
    }
    val dependencyCompletion = orchestrationUtilities.evaluateCompletion(
        CompletionInput(
            objective = objective,
            criteria = completionCriteria,
            taskTerminal = dependencies.all { (_, dependencyRun) ->
                dependencyRun.status in setOf(
                    TaskRunStatus.Completed,
                    TaskRunStatus.Failed,
                    TaskRunStatus.Escalated,
                    TaskRunStatus.Cancelled,
                )
            },
        ),
    )

    val handoff = orchestrationUtilities.composeHandoff(
        HandoffInput(
            objective = objective,
            completed = dependencies
                .filter { (_, dependencyRun) -> dependencyRun.status == TaskRunStatus.Completed }
                .map { (dependencyId, _) -> dependencyLabel(dependencyId) },
            artifacts = dependencyArtifacts.map { it.id.value },
            state = dependencies.associate { (dependencyId, dependencyRun) ->
                dependencyLabel(dependencyId) to dependencyRun.status.name
            },
            unresolved = dependencies
                .filterNot { (_, dependencyRun) -> dependencyRun.status == TaskRunStatus.Completed }
                .map { (dependencyId, _) -> dependencyLabel(dependencyId) },
            failures = dependencies
                .filter { (_, dependencyRun) ->
                    dependencyRun.status in setOf(
                        TaskRunStatus.Failed,
                        TaskRunStatus.Escalated,
                        TaskRunStatus.Cancelled,
                    )
                }
                .map { (dependencyId, _) -> dependencyLabel(dependencyId) },
            nextAction = if (redactTaskNames) task.id.value else task.name,
            acceptanceCriteria = task.acceptanceCriteria.map { it.description },
            provenance = dependencies.map { (_, dependencyRun) -> "task-run:${dependencyRun.id.value}" },
            sources = dependencies.associate { (dependencyId, dependencyRun) -> dependencyLabel(dependencyId) to "task-run:${dependencyRun.id.value}" },
            maxChars = MAX_HANDOFF_CHARS,
        ),
    )
    val handoffBlock = PromptContextBlock(
        "Handoff",
        buildString {
            appendLine("Dependency gate: ${if (dependencies.isEmpty()) "no dependencies" else dependencyCompletion.decision.name}")
            append(handoff.render())
        },
    )

    val escalation = orchestrationUtilities.evaluateEscalation(
        CapabilityAssessment(
            requiresMultiStepReasoning = task.dependsOn.size > 1,
            requiresCodebaseWideReasoning =
                AgentCapability.RepositoryWrite in role.capabilitiesRequired,
            requiredToolAvailable = true,
            hasEnoughEvidence = dependencyCompletion.unsatisfiedCriteria.isEmpty(),
            recommendedTier = "provider",
            retryCount = ((run.taskRuns[task.id]?.attempt ?: 1) - 1).coerceAtLeast(0),
            localFailureRate = run.failureRate(),
            // On-device only: the decision model reads the real objective even when the provider prompt is redacted.
            objective = task.objective,
        ),
    )
    val escalationBlock = PromptContextBlock(
        "Local control assessment",
        buildString {
            append(escalation.decision.name)
            if (escalation.reasonCodes.isNotEmpty()) {
                append(" · ")
                append(escalation.reasonCodes.joinToString())
            }
        },
    )

    val verification = orchestrationUtilities.planVerification(
        VerificationPlanningInput(
            objective = objective,
            acceptanceCriteria = task.acceptanceCriteria.map { it.description },
            artifactKinds = dependencyArtifacts.mapTo(linkedSetOf()) { it.kind } + task.requiredArtifacts,
        ),
    )
    val verificationBlock = verification.steps.takeIf { it.isNotEmpty() }?.let { steps ->
        PromptContextBlock(
            "Verification plan",
            steps.joinToString("\n") { step ->
                buildString {
                    append("- ")
                    append(step.operationClass)
                    step.criterion?.let { criterion ->
                        append(": ")
                        append(criterion)
                    }
                    append(" [")
                    append(step.reasonCode)
                    append("]")
                }
            },
        )
    }

    // The runtime's own control summaries: built from the keeper's definition and run state, never
    // from artifact text.
    val blocks = buildList {
        add(executionBlock)
        if (dependencies.isNotEmpty()) add(handoffBlock)
        add(escalationBlock)
        verificationBlock?.let(::add)
    }.map { it.copy(provenance = ContextProvenance.KeeperWritten) }
    // The criteria a handoff drops still stand whole in the request; everything else it drops is about earlier steps ("section: n dropped").
    val dropped = if (dependencies.isEmpty()) 0 else handoff.cuts.filterNot { it.startsWith("acceptance criteria:") }
        .sumOf { it.substringAfterLast(": ").substringBefore(' ').toIntOrNull() ?: 0 }
    return blocks to leftOutOf(LeftOutKind.UpstreamWork, dropped)
}

/** Handoff blocks are cut to this size, least important sections first. */
private const val MAX_HANDOFF_CHARS = 2_000

/** Share of this run's finished tasks that failed, escalated or were cancelled; 0 when none finished. */
private fun WorkflowRun.failureRate(): Double {
    val finished = taskRuns.values.filter {
        it.status in setOf(TaskRunStatus.Completed, TaskRunStatus.Failed, TaskRunStatus.Escalated, TaskRunStatus.Cancelled)
    }
    if (finished.isEmpty()) return 0.0
    return finished.count { it.status != TaskRunStatus.Completed }.toDouble() / finished.size
}

/**
 * The approval policy a step's plan is held to. A step with no policy of its own that can write to the project's linked repository is held to a
 * person's approval; a step that names a policy (a role's authority, a person) keeps it.
 */
internal fun planApprovalPolicyFor(task: TaskDefinition, role: RoleDefinition, project: Project): ApprovalPolicy {
    if (task.approvalPolicy != ApprovalPolicy.None) return task.approvalPolicy
    val writes = AgentCapability.RepositoryWrite in task.providerCapabilitiesFor(role) && task.providerRepositoryFor(project.repository) != null
    return if (writes) ApprovalPolicy.HumanApproval else ApprovalPolicy.None
}

package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.workflow.launchStamp
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.normalized
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.orchestration.ReviewedPlanStore
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.share.ShareSources
import com.hereliesaz.geministrator.workflow.WorkflowDefinitionPreparer
import com.hereliesaz.geministrator.workflow.WorkflowLaunchService
import com.hereliesaz.geministrator.workflow.improvement.ImprovementState
import com.hereliesaz.geministrator.workflow.improvement.LoopIntegrity
import com.hereliesaz.geministrator.workflow.improvement.RecallEvidence
import com.hereliesaz.geministrator.workflow.improvement.SelfImprovementLoop
import com.hereliesaz.geministrator.workflow.improvement.SwarmEvidence
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
private data class ReviewLoopAsk(val definitionId: String, val loopId: String, val objective: String, val startedByKeeper: Boolean)

/**
 * How a start of a saved hive is treated for being the improvement loop: whether it must still keep the loop's rules, whether it
 * starts with the swarm's evidence, and whether its objective is then external content.
 */
@Serializable
private data class ReviewLoopStart(val checksRules: Boolean, val carriesEvidence: Boolean, val external: Boolean)

/**
 * The improvement loop's objective: [objective] followed by the swarm's evidence (docs/architecture/SELF_IMPROVEMENT.md §2),
 * read as this device holds it now. The memory counts come from the memory layer while it is the app's memory.
 */
private suspend fun ApplicationRuntime.withSwarmEvidence(definition: WorkflowDefinition, objective: String, nowEpochMillis: Long): String {
    val roles = resolveRoleCollection(persistence.roles.all())
    val window = SwarmEvidence.DEFAULT_WINDOW_MILLIS
    // Every delivery record is decoded to count them: not on the caller's thread.
    val recall = ShareSources.recall?.let { source ->
        runCatchingCancellable {
            withContext(Dispatchers.Default) {
                RecallEvidence(
                    now = source.recallCounts(nowEpochMillis - window, nowEpochMillis),
                    before = source.recallCounts(nowEpochMillis - 2 * window, nowEpochMillis - window),
                )
            }
        }.getOrNull()
    }
    return SwarmEvidence.objective(
        objective = objective,
        runs = loadRunHistory().flatMap { it.second },
        roles = roles,
        state = queenLedger?.state() ?: ImprovementState(),
        nowEpochMillis = nowEpochMillis,
        loopDescription = SelfImprovementLoop.describe(
            definition = definition,
            hallMonitor = roles.firstOrNull { it.id == HallMonitorRole.id } ?: HallMonitorRole.definition,
        ),
        recall = recall,
    )
}

@OptIn(ExperimentalTime::class)
suspend fun ApplicationRuntime.launchSavedWorkflow(
    definition: WorkflowDefinition,
    existingProject: Project? = null,
    projectName: String = existingProject?.name ?: definition.name,
    objective: String = definition.description ?: definition.name,
    repository: RepositoryRef? = existingProject?.repository,
    supplementalRoles: Collection<com.hereliesaz.geministrator.domain.RoleDefinition> = emptyList(),
    /** Runs the new run continues (one) or merges (several); empty starts a new root lineage. */
    continuesWorkflowRunIds: List<WorkflowRunId> = emptyList(),
    /**
     * With all four, a saved hive that holds an Orchestrator (a rough design: see SavedHivePlanning.kt) is planned,
     * reviewed and decided by the keeper before any run exists, as for [launchOrchestratedWorkflow]. Without them,
     * and for every other saved hive, it launches as drawn. A remote interface passes none: it cannot be the keeper.
     */
    planner: OrchestrationAgentRuntime? = null,
    planReviewer: PlanReviewer? = null,
    confirmPlan: (suspend (PlanDecision) -> Boolean)? = null,
    planStore: ReviewedPlanStore? = null,
    /** Where [objective] came from; a remote agent's or a model-fed schedule's objective is not the keeper's own typing. */
    objectiveProvenance: ContextProvenance = ContextProvenance.KeeperWritten,
    /**
     * The keeper started this hive themselves. Every other start (a schedule, a web call or new mail, a remote interface) is
     * refused for an improvement loop that no longer keeps its own rules (SELF_IMPROVEMENT.md §4); the keeper's is not.
     */
    startedByKeeper: Boolean = false,
    /**
     * False for a start with no keeper at the screen (a schedule, a remote interface): it goes on beside the run on show and does
     * not take its place there, unless nothing unfinished is on show. A planned launch is the keeper's and is always shown.
     */
    show: Boolean = true,
) {
    val loop = askQueenRules<ReviewLoopAsk, ReviewLoopStart>(
        "review.loopStart",
        ReviewLoopAsk(definition.id.value, SelfImprovementLoop.HIVE_ID, objective, startedByKeeper),
    )
    if (loop.checksRules) {
        // An IllegalArgumentException, so a remote interface is told why; a schedule keeps the reason in its note.
        LoopIntegrity.startRefusal(definition, resolveRoleCollection(persistence.roles.all()))?.let { throw IllegalArgumentException(it) }
    }
    // The improvement loop starts with the swarm's evidence however it is started. The evidence quotes earlier model text,
    // so a run that carries it is external content to the context-taint rule, whoever typed the rest.
    val runObjective = if (loop.carriesEvidence) {
        withSwarmEvidence(definition, objective, Clock.System.now().toEpochMilliseconds())
    } else {
        objective
    }
    val provenance = if (loop.external) ContextProvenance.ExternalContent else objectiveProvenance
    if (planner != null && planReviewer != null && confirmPlan != null) {
        val planned = launchPlannedSavedWorkflow(
            definition = definition,
            projectName = projectName,
            objective = runObjective,
            repository = repository,
            existingProject = existingProject,
            supplementalRoles = supplementalRoles.toList(),
            continuesWorkflowRunIds = continuesWorkflowRunIds,
            orchestrationRuntime = planner,
            planReviewer = planReviewer,
            confirmPlan = confirmPlan,
            planStore = planStore,
            objectiveProvenance = provenance,
        )
        if (planned) return
    }
    val parents = requireKnownParentRuns(continuesWorkflowRunIds)
    val cleanProjectName = projectName.trim()
    val cleanObjective = runObjective.trim()
    require(cleanProjectName.isNotEmpty()) { "Project name is required" }
    require(cleanObjective.isNotEmpty()) { "Objective is required" }

    val now = Clock.System.now().toEpochMilliseconds()
    val stamp = launchStamp(now)
    val project = existingProject?.copy(
        name = cleanProjectName,
        repository = repository?.normalized() ?: existingProject.repository,
        updatedAtEpochMillis = now,
    ) ?: Project(
        id = ProjectId("project-$stamp"),
        name = cleanProjectName,
        repository = repository?.normalized(),
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    // The stored roles stay as the keeper made them; the resolved generation is only what this run uses.
    val storedLaunchRoles = activeRoles(resolveRoleCollection(persistence.roles.all()))
    val globalLaunchRoles = com.hereliesaz.geministrator.template.LaunchRoles.resolve(storedLaunchRoles)
    val launchRoles = (supplementalRoles + globalLaunchRoles)
        .filter(com.hereliesaz.geministrator.domain.RoleDefinition::enabled)
        .distinctBy(com.hereliesaz.geministrator.domain.RoleDefinition::id)
    val launchService = WorkflowLaunchService(
        preparer = WorkflowDefinitionPreparer(providerRegistry, launchRoles),
        persistence = persistence,
        eventSink = RepositoryWorkflowEventSink(persistence.events),
        roles = launchRoles,
        rolesToPersist = storedLaunchRoles,
    )
    launchService.launch(
        project = project,
        definition = definition,
        workflowRunId = WorkflowRunId("run-$stamp"),
        objective = cleanObjective,
        nowEpochMillis = now,
        taskRunIdFactory = { id -> TaskRunId("run-$stamp-${id.value}") },
        parentWorkflowRunIds = parents,
        objectiveProvenance = provenance,
    )
    rememberMissing("run-$stamp", staffingMissing(com.hereliesaz.geministrator.queen.staffQueen(launchRoles), providerRegistry.linkedSourceIds()))
    startStored(WorkflowRunId("run-$stamp"), show)
}

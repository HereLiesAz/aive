package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.workflow.launchStamp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.rt_rework_unusable
import org.jetbrains.compose.resources.getString
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.isUntrusted
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.normalized
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.OrchestrationPacket
import com.hereliesaz.geministrator.research.toAvailableTools
import com.hereliesaz.geministrator.orchestration.OrchestrationRole
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.orchestration.OrchestrationPlan
import com.hereliesaz.geministrator.orchestration.PendingPlanLaunch
import com.hereliesaz.geministrator.orchestration.PlanReviewOutcome
import com.hereliesaz.geministrator.orchestration.PlanReviewRound
import com.hereliesaz.geministrator.orchestration.PlanVerdict
import com.hereliesaz.geministrator.orchestration.ReviewedPlanStore
import com.hereliesaz.geministrator.orchestration.StoredPlanRound
import com.hereliesaz.geministrator.orchestration.planInputsFingerprint
import com.hereliesaz.geministrator.orchestration.validateAgainst
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.orchestration.PlanningPhase
import com.hereliesaz.geministrator.orchestration.PlanningStage
import com.hereliesaz.geministrator.orchestration.PlanningVerdict
import com.hereliesaz.geministrator.orchestration.reportPlanningStage
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.orchestration.planReviewNotes
import com.hereliesaz.geministrator.orchestration.planReviewerRole
import com.hereliesaz.geministrator.orchestration.reviewUntilApproved
import com.hereliesaz.geministrator.orchestration.reportLaunchProgress
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.queen.PlanningNotes
import com.hereliesaz.geministrator.queen.PlanningRecord
import com.hereliesaz.geministrator.workflow.OrchestratedWorkflowFactory
import com.hereliesaz.geministrator.workflow.improvement.PlanDecisionScore
import com.hereliesaz.geministrator.workflow.improvement.declinedPlanRunId
import com.hereliesaz.geministrator.workflow.improvement.planScoreBatch
import com.hereliesaz.geministrator.workflow.WorkflowDefinitionPreparer
import com.hereliesaz.geministrator.workflow.WorkflowLaunchService
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** What a launch's plan is made from, read once so a plan, its review and its fingerprint all see the same. */
private class PlanInputs(
    val projectName: String,
    val objective: String,
    val repository: RepositoryRef?,
    val existingProject: Project?,
    val parentRunIds: List<WorkflowRunId>,
    val launchRoles: List<RoleDefinition>,
    val plannerRoles: List<RoleDefinition>,
    val packet: OrchestrationPacket,
    /** The saved hive whose rough design the plan is made from; null for an objective typed into Feed it. */
    val design: WorkflowDefinition? = null,
    /** Roles a package brings with a saved hive. */
    val supplementalRoles: List<RoleDefinition> = emptyList(),
    /** The global roles a launch records with its run, as the keeper stored them (never a revision's resolved generation). */
    val rolesToPersist: List<RoleDefinition>? = null,
    /** Where [objective] came from; the run made from the plan keeps it. */
    val objectiveProvenance: ContextProvenance = ContextProvenance.KeeperWritten,
    /** What the queen consulted before planning, for the run's Story and Messages; null when she did not. */
    val research: com.hereliesaz.geministrator.research.ResearchRecord? = null,
    /** What the queen found missing when she staffed her planner and reviewer, said once in Messages after the run starts. */
    val missing: List<com.hereliesaz.geministrator.queen.Missing> = emptyList(),
    /** Her planner and reviewer, staffed from the generic roles. */
    val staffing: com.hereliesaz.geministrator.queen.QueenStaffing? = null,
    /** The keeper switched on "have every result reviewed" in the launch form's options: the checklist then holds `R-review`. */
    val requireReview: Boolean = false,
) {
    fun withResearch(outcome: com.hereliesaz.geministrator.research.ResearchOutcome): PlanInputs {
        if (outcome.record.isEmpty) return this
        // The "From the Aive's own docs" lines come after the leads, already bounded and cleaned by the docs reader.
        val tools = outcome.leads.toAvailableTools() + outcome.docs
        return PlanInputs(
            projectName, objective, repository, existingProject, parentRunIds, launchRoles, plannerRoles,
            packet.copy(
                availableTools = tools,
                instruction = if (tools.isEmpty()) {
                    packet.instruction
                } else {
                    packet.instruction + com.hereliesaz.geministrator.research.RESEARCH_PLAN_INSTRUCTION +
                        (if (outcome.docs.isEmpty()) "" else com.hereliesaz.geministrator.research.AiveDocsResearch.PLAN_INSTRUCTION)
                },
            ),
            design, supplementalRoles, rolesToPersist, objectiveProvenance, outcome.record, missing, staffing, requireReview,
        )
    }

    /** What the plan is checked against: a launch's plan always records its bisociations. */
    fun requirementInputs() = com.hereliesaz.geministrator.orchestration.RequirementInputs(
        objective = objective,
        objectiveExternal = objectiveProvenance.isUntrusted(),
        roles = launchRoles,
        availableRoleIds = plannerRoles.map { it.id.value }.toSet(),
        requireReview = requireReview,
        requireBisociation = true,
    )

    fun fingerprint(reviewer: RoleDefinition): String = planInputsFingerprint(
        objective = objective,
        repository = repository,
        parentRunIds = parentRunIds.map { it.value },
        plannerRoles = plannerRoles,
        reviewer = reviewer,
        design = design,
        queenInstructions = packet.instruction.substringAfter(com.hereliesaz.geministrator.domain.KeeperInstructions.BEGIN, "")
            .substringBefore(com.hereliesaz.geministrator.domain.KeeperInstructions.END),
    )
}

private suspend fun ApplicationRuntime.planInputs(
    projectName: String,
    objective: String,
    repository: RepositoryRef?,
    existingProject: Project?,
    continuesWorkflowRunIds: List<WorkflowRunId>,
    /** A saved hive and its rough design, when the plan is made from one. */
    design: Pair<WorkflowDefinition, RoughDesign>? = null,
    supplementalRoles: List<RoleDefinition> = emptyList(),
    objectiveProvenance: ContextProvenance = ContextProvenance.KeeperWritten,
    requireReview: Boolean = false,
): PlanInputs {
    val parents = requireKnownParentRuns(continuesWorkflowRunIds)
    val cleanProjectName = projectName.trim()
    val cleanObjective = objective.trim()
    require(cleanProjectName.isNotEmpty()) { "Project name is required" }
    require(cleanObjective.isNotEmpty()) { "Objective is required" }
    val normalizedRepository = repository?.normalized()
    reportLaunchProgress("Gathering available agent roles…")
    // What the keeper has stored is what stays stored: an adopted revision is the generation this run uses, never written over the role.
    val storedRoles = activeRoles(resolveRoleCollection(persistence.roles.all()))
    val globalRoles = com.hereliesaz.geministrator.template.LaunchRoles.resolve(storedRoles)
    val launchRoles = if (design == null) {
        globalRoles
    } else {
        (supplementalRoles + globalRoles).filter(RoleDefinition::enabled).distinctBy(RoleDefinition::id)
    }
    // Offer the planner only roles a linked provider can staff: a step for any other role could
    // never be dispatched. With nothing staffable, keep them all so the failure names the gap.
    val plannerRoles = launchRoles
        .filter { role -> providerRegistry.canStaff(role.capabilitiesRequired, normalizedRepository) }
        .ifEmpty { launchRoles }
    // What each role is made of and the numbers it has earned, so the queen can plan with the creatures she is choosing from.
    val details = roleReportsFor(plannerRoles)
    val agents = plannerRoles.map { role ->
        OrchestrationRole(
            id = role.id.value,
            name = role.name,
            authorities = role.authorities.map { it.name }.sorted(),
            details = details[role.id],
        )
    }
    val staffing = com.hereliesaz.geministrator.queen.staffQueen(launchRoles)
    // The keeper's own instructions for the queen (her role's "Your instructions"), in one delimited block ahead of the planner prompt.
    val queenInstructions = storedRoles.firstOrNull { it.id == com.hereliesaz.geministrator.domain.BuiltInRoles.Orchestrator.id }?.keeperInstructions.orEmpty()
    val packet = (if (design == null) {
        OrchestrationPacket(
            objective = cleanObjective,
            currentState = "new-workflow",
            availableAgents = agents,
            availableTemplates = com.hereliesaz.geministrator.template.BuiltInTemplates.forPlanner(),
            instruction = newWorkflowInstruction(cleanObjective, normalizedRepository) +
                com.hereliesaz.geministrator.template.BuiltInTemplates.PLANNER_INSTRUCTION +
                com.hereliesaz.geministrator.orchestration.PLACE_INSTRUCTION,
        )
    } else {
        val start = askQueenRules<String, PlanLoopRoughDesign>("plan_loop.roughDesign", com.hereliesaz.geministrator.domain.TaskResources.PLAN_INSTRUCTION)
        OrchestrationPacket(
            objective = cleanObjective,
            currentState = start.currentState,
            availableAgents = agents,
            currentPlan = design.second.steps,
            instruction = start.instruction,
        )
    }).let {
        // Writing and rhetoric steps record a bisociation (docs/Bisociation.md): the planner is told so, and given the unlinked memory pairs there are.
        val asksBisociation = plannerRoles.any { role -> role.id.value in com.hereliesaz.geministrator.orchestration.Bisociation.ROLE_IDS }
        val pairs = if (asksBisociation) {
            runCatchingCancellable { com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.bisociationCandidates(cleanObjective, parents.map { run -> run.value }, existingProject?.id?.value) }
                .getOrDefault(emptyList())
        } else emptyList()
        it.copy(
            instruction = com.hereliesaz.geministrator.domain.KeeperInstructions.prependTo(
                it.instruction + if (asksBisociation) com.hereliesaz.geministrator.orchestration.Bisociation.plannerInstruction() else "",
                queenInstructions,
            ),
            bisociationCandidates = pairs,
        )
    }.withScores(scoreBreakdownForPlanning()).withReviews(swarmReviewsForPlanning())
    return PlanInputs(
        projectName = cleanProjectName,
        objective = cleanObjective,
        repository = normalizedRepository,
        existingProject = existingProject,
        parentRunIds = parents,
        launchRoles = launchRoles,
        plannerRoles = plannerRoles,
        packet = packet,
        design = design?.first,
        supplementalRoles = supplementalRoles,
        rolesToPersist = storedRoles,
        objectiveProvenance = objectiveProvenance,
        missing = staffingMissing(staffing, providerRegistry.linkedSourceIds()),
        staffing = staffing,
        requireReview = requireReview,
    )
}

@Serializable
private data class PlanStaffingMissingAsk(
    val staffed: Boolean,
    val missing: List<com.hereliesaz.geministrator.queen.Missing>,
    val linkedSourceIds: List<String>,
    val plannerPin: String?,
    val reviewerPin: String?,
)

/**
 * What is missing for the queen to plan and review, from her [staffing] and the [linkedSourceIds] that can answer:
 * no Source, a disabled or broken planner or reviewer, both on one Source. Pure; nothing here blocks a launch.
 */
internal fun staffingMissing(staffing: com.hereliesaz.geministrator.queen.QueenStaffing, linkedSourceIds: List<String>): List<com.hereliesaz.geministrator.queen.Missing> =
    com.hereliesaz.geministrator.queen.askQueenRules(
        "plan.staffingMissing",
        PlanStaffingMissingAsk(
            staffed = staffing.staff != null,
            missing = staffing.missing,
            linkedSourceIds = linkedSourceIds,
            plannerPin = staffing.staff?.planner?.preferredProviderId?.value,
            reviewerPin = staffing.staff?.reviewer?.preferredProviderId?.value,
        ),
    )

@Serializable
private data class PlanRepository(val name: String, val source: String)

@Serializable
private data class PlanInstructionAsk(
    val objective: String,
    val repository: PlanRepository?,
    val hasTools: Boolean,
    val tutorialGoal: Boolean,
    val controlIds: List<String>,
    val resourcesInstruction: String,
    val researchInstruction: String,
)

/**
 * What the planner is told to do with a new objective. A linked repository is named, with the limit of what a step sees
 * of it; an objective to teach or explain gets the shape of a lesson, since the minimal plan for it is one step that
 * cannot read the repository. The words are hers, in aive-queen.
 */
internal fun newWorkflowInstruction(objective: String, repository: RepositoryRef?, availableTools: List<String> = emptyList()): String =
    com.hereliesaz.geministrator.queen.askQueenRules(
        "plan.newWorkflowInstruction",
        PlanInstructionAsk(
            objective = objective,
            repository = repository?.let { PlanRepository(it.name, it.source.name) },
            hasTools = availableTools.isNotEmpty(),
            tutorialGoal = com.hereliesaz.geministrator.intro.TutorialRouter.isTutorialGoal(objective),
            controlIds = com.hereliesaz.geministrator.tour.TourTargetId.entries.map { it.name },
            resourcesInstruction = com.hereliesaz.geministrator.domain.TaskResources.PLAN_INSTRUCTION,
            researchInstruction = com.hereliesaz.geministrator.research.RESEARCH_PLAN_INSTRUCTION,
        ),
    )

@Serializable
private data class PlanLoopRoughDesign(val currentState: String, val instruction: String)

@Serializable
private data class PlanLoopEarned(val scores: Boolean, val reviews: Boolean)

/** The packet with the queen's scores, when there are any. */
private fun OrchestrationPacket.withScores(scores: List<String>): OrchestrationPacket =
    if (scores.isEmpty()) this else copy(scoreBreakdown = scores, instruction = instruction + earnedInstruction(PlanLoopEarned(scores = true, reviews = false)))

/** The packet with the queen's earlier reviews, which she reads as she sets up a swarm. */
private fun OrchestrationPacket.withReviews(reviews: List<String>): OrchestrationPacket =
    if (reviews.isEmpty()) this else copy(swarmReviews = reviews, instruction = instruction + earnedInstruction(PlanLoopEarned(scores = false, reviews = true)))

/** Her words for what the planner is given of her record. */
private fun earnedInstruction(earned: PlanLoopEarned): String = askQueenRules("plan_loop.earned", earned)

/** Makes the run from an approved [plan]: the workflow, the project, the run. */
@OptIn(ExperimentalTime::class)
private suspend fun ApplicationRuntime.startPlannedWorkflow(
    inputs: PlanInputs,
    plan: OrchestrationPlan,
    notes: PlanningNotes? = null,
    decision: PlanDecisionScore = PlanDecisionScore.Unreviewed,
    planningBank: String? = null,
) {
    val now = Clock.System.now().toEpochMilliseconds()
    val stamp = launchStamp(now)
    val project = inputs.existingProject?.copy(
        name = inputs.projectName,
        repository = inputs.repository ?: inputs.existingProject.repository,
        updatedAtEpochMillis = now,
    ) ?: Project(
        id = ProjectId("project-$stamp"),
        name = inputs.projectName,
        repository = inputs.repository,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )
    reportLaunchProgress("Planner returned ${plan.steps.size} step${if (plan.steps.size == 1) "" else "s"}")
    reportLaunchProgress("Assembling the swarm…")
    val definition = if (inputs.design != null) {
        // The saved design stays as drawn: the run is of the planned hive, under a new id.
        plannedHiveDefinition(
            design = inputs.design,
            plan = plan,
            packet = inputs.packet,
            roles = inputs.launchRoles,
            id = WorkflowDefinitionId("${inputs.design.id.value}--planned-$stamp"),
            templates = com.hereliesaz.geministrator.template.DeviceTemplates.catalog(),
        )
    } else {
        OrchestratedWorkflowFactory.create(
            id = WorkflowDefinitionId("workflow-$stamp"),
            objective = inputs.objective,
            plan = plan,
            packet = inputs.packet,
            roles = inputs.launchRoles,
            templates = com.hereliesaz.geministrator.template.DeviceTemplates.catalog(),
        )
    }
    val launchService = WorkflowLaunchService(
        preparer = WorkflowDefinitionPreparer(providerRegistry, inputs.launchRoles),
        persistence = persistence,
        eventSink = RepositoryWorkflowEventSink(persistence.events),
        roles = inputs.launchRoles,
        rolesToPersist = inputs.rolesToPersist ?: inputs.launchRoles,
    )
    reportLaunchProgress("Saving project and starting run…")
    launchService.launch(
        project = project,
        definition = definition,
        workflowRunId = WorkflowRunId("run-$stamp"),
        objective = inputs.objective,
        nowEpochMillis = now,
        taskRunIdFactory = { id -> TaskRunId("run-$stamp-${id.value}") },
        parentWorkflowRunIds = inputs.parentRunIds,
        objectiveProvenance = inputs.objectiveProvenance,
    )
    // The planning was about this project, so its runs recall it. Nothing is moved or copied, and the run goes on if it cannot be recorded.
    planningBank?.let { bank ->
        runCatchingCancellable {
            com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.promptContextProvider.placeDirectChat(bank, project.id.value)
        }.onFailure { com.hereliesaz.geministrator.log.AppLog.record("memory", "The planning chat could not join its project: ${it::class.simpleName}") }
    }
    // Before the run is first published, so its steps are scored as hers.
    recordScore { planScoreBatch(it, decision, plan.steps.size, "run-$stamp", now) }
    val skippedMissing = com.hereliesaz.geministrator.queen.missingForSkippedReviewer(notes?.record?.skipped, providerRegistry.linkedSourceIds().size)
    rememberMissing("run-$stamp", inputs.missing + listOfNotNull(skippedMissing))
    rememberHiveSigns("run-$stamp", com.hereliesaz.geministrator.queen.HiveSigns.nominated(plan))
    // What the parent runs left unmet is still missing for this one: it is carried in, after what this plan names (no duplicates).
    val carried = carriedBlockers(inputs.parentRunIds).fold(com.hereliesaz.geministrator.queen.Blockers.nominated(plan)) { acc, blocker ->
        com.hereliesaz.geministrator.queen.Blockers.add(acc, "", blocker.sentence, blocker.templateId, null, byKeeper = false)
    }
    rememberBlockers("run-$stamp", carried)
    notes?.let { recordPlanning(WorkflowRunId("run-$stamp"), definition.id.value, inputs.objectiveProvenance.isUntrusted(), it, now) }
    inputs.research?.let { record ->
        val runId = WorkflowRunId("run-$stamp")
        rememberResearch(runId.value, record)
        RepositoryWorkflowEventSink(persistence.events).append(
            com.hereliesaz.geministrator.events.PolicyDecisionRecorded(
                workflowRunId = runId,
                effect = com.hereliesaz.geministrator.policy.PolicyEffect.Allow,
                code = "research.before_planning",
                action = "consult",
                subjectType = "queen",
                resourceType = "research",
                reason = record.storyLine(),
                occurredAtEpochMillis = now,
            ),
        )
    }
    reportLaunchProgress("Loading the new run…")
    startStored(WorkflowRunId("run-$stamp"))
}

/**
 * Puts what planning did on the run's Story (one line) and keeps the reviewer's ideas beyond the requirements in the improvement
 * ledger for the NEXT run: records only, never applied to this plan. A failure is swallowed: the run has already started.
 */
private suspend fun ApplicationRuntime.recordPlanning(
    runId: WorkflowRunId,
    definitionId: String,
    objectiveOutside: Boolean,
    notes: PlanningNotes,
    now: Long,
) {
    try {
        RepositoryWorkflowEventSink(persistence.events).append(
            com.hereliesaz.geministrator.events.PolicyDecisionRecorded(
                workflowRunId = runId,
                effect = com.hereliesaz.geministrator.policy.PolicyEffect.Allow,
                code = "queen.planning",
                action = "plan",
                subjectType = "queen",
                resourceType = "plan",
                reason = notes.record.storyLine(),
                occurredAtEpochMillis = now,
            ),
        )
        keepPlanSuggestions(
            com.hereliesaz.geministrator.queen.planSuggestionRows(runId.value, definitionId, notes.suggestions, keptProposals(), now, objectiveOutside),
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The record is a courtesy to the Story and the next run; the run goes on.
    }
}

/** The plan the keeper started, and what planning left for the run (see [PlanningNotes]); null notes when no review was made. */
private class ChosenPlan(
    val plan: OrchestrationPlan,
    val notes: PlanningNotes?,
    val decision: PlanDecisionScore,
    /** The bank the planning chat is kept in, which joins the run's project (`DirectChatMemory.chatBank`). */
    val planningBank: String?,
)

/** The keeper said no to [plan]: there is no run, so the line stands on its own. */
@OptIn(ExperimentalTime::class)
private suspend fun ApplicationRuntime.recordDeclinedPlan(plan: OrchestrationPlan, objective: String) {
    val now = Clock.System.now().toEpochMilliseconds()
    recordScore { planScoreBatch(it, PlanDecisionScore.Declined, plan.steps.size, declinedPlanRunId(objective, now), now) }
}

@Serializable
private data class PlanLoopStageStep(val roleId: String, val dependsOn: List<String>)

@Serializable
private data class PlanLoopEnded(val problem: Boolean, val approved: Boolean)

@Serializable
private data class PlanLoopStageAsk(val staffed: Boolean, val roleIds: List<String>, val steps: List<PlanLoopStageStep>, val ended: PlanLoopEnded?)

/** Places in the launch's roles and the plan's steps. */
@Serializable
private data class PlanLoopStage(val planner: Int?, val firstStep: Int?, val firstStepRole: Int?, val verdict: PlanningVerdict?)

/** The planning stage for the field, from the roles in hand; [ended] is the review, once it is over. */
private fun planningStage(
    inputs: PlanInputs,
    phase: PlanningPhase,
    plan: OrchestrationPlan?,
    round: Int,
    reviewer: RoleDefinition,
    ended: PlanReviewOutcome? = null,
): PlanningStage {
    val staffed = inputs.staffing?.staff?.planner
    val picked = askQueenRules<PlanLoopStageAsk, PlanLoopStage>(
        "plan_loop.stage",
        PlanLoopStageAsk(
            staffed = staffed != null,
            roleIds = inputs.launchRoles.map { it.id.value },
            steps = plan?.steps?.map { PlanLoopStageStep(it.roleId, it.dependsOn) }.orEmpty(),
            ended = ended?.let { PlanLoopEnded(it.problem != null, it.approved) },
        ),
    )
    return PlanningStage(
        phase = phase,
        planner = picked.planner?.let(inputs.launchRoles::get) ?: staffed ?: BuiltInRoles.Planner,
        reviewer = reviewer,
        firstStepRole = picked.firstStepRole?.let(inputs.launchRoles::get),
        firstStepName = picked.firstStep?.let { checkNotNull(plan).steps[it].name },
        round = round,
        verdict = picked.verdict,
    )
}

/** Where a launch's planning stands; hers to read, the app only hands it back. */
@Serializable
private data class PlanLoopLaunch(val reviewed: Boolean, val overrideTo: String?, val proposed: Int?, val calls: Int = 0)

@Serializable
private sealed class PlanLoopLaunchHeard {
    @Serializable
    @SerialName("start")
    data class Start(val reviewed: Boolean) : PlanLoopLaunchHeard()

    @Serializable
    @SerialName("drafted")
    data class Drafted(val companions: Boolean, val steps: Int) : PlanLoopLaunchHeard()

    @Serializable
    @SerialName("parentGate")
    data class ParentGate(val allowed: Boolean) : PlanLoopLaunchHeard()

    @Serializable
    @SerialName("raised")
    data class Raised(val calls: Int, val steps: Int) : PlanLoopLaunchHeard()

    @Serializable
    @SerialName("decided")
    data class Decided(val start: Boolean, val resizeRequested: Boolean, val single: Boolean, val calls: Int) : PlanLoopLaunchHeard()

    @Serializable
    @SerialName("resumed")
    data class Resumed(val start: Boolean, val resized: Boolean) : PlanLoopLaunchHeard()
}

@Serializable
private sealed class PlanLoopLaunchEffect {
    @Serializable
    @SerialName("asking")
    data object Asking : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("planning")
    data object Planning : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("askingAgain")
    data class AskingAgain(val choice: com.hereliesaz.geministrator.orchestration.PlanSizeChoice) : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("draft")
    data class Draft(val append: String?) : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("unreviewed")
    data object Unreviewed : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("parentGate")
    data class ParentGate(val callsSoFar: Int) : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("raise")
    data object Raise : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("review")
    data class Review(
        val planningCalls: Int,
        val proposed: Int,
        val overrideTo: com.hereliesaz.geministrator.orchestration.PlanSizeChoice?,
        val offerResize: Boolean,
    ) : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("declined")
    data object Declined : PlanLoopLaunchEffect()

    @Serializable
    @SerialName("start")
    data class Start(val edited: Boolean) : PlanLoopLaunchEffect() {
        val score: PlanDecisionScore get() = if (edited) PlanDecisionScore.Edited else PlanDecisionScore.StartedAsWritten
    }
}

@Serializable
private data class PlanLoopLaunchAsk(val state: PlanLoopLaunch?, val heard: PlanLoopLaunchHeard)

@Serializable
private data class PlanLoopLaunchStep(val state: PlanLoopLaunch, val effects: List<PlanLoopLaunchEffect>)

/** What a launch's planning does next (`plan_loop.launch`). */
private fun planLoopLaunch(state: PlanLoopLaunch?, heard: PlanLoopLaunchHeard): PlanLoopLaunchStep =
    askQueenRules("plan_loop.launch", PlanLoopLaunchAsk(state, heard))

/** The plan on the card the keeper is answering, and what planning left of it. */
private class PlanLoopCard(val plan: OrchestrationPlan, val rounds: Int, val notes: PlanningNotes)

/**
 * The plan raised from the queen's [queenDraft] and her companions' drafts ([planFromParents]). Whether the extra calls may
 * be made is asked before this (see `plan_loop.launch`).
 */
private suspend fun ApplicationRuntime.raisePlanFromParents(
    inputs: PlanInputs,
    packet: OrchestrationPacket,
    queen: OrchestrationAgentRuntime,
    queenDraft: OrchestrationPlan,
): com.hereliesaz.geministrator.orchestration.ParentedPlan {
    reportLaunchProgress("Asking two more planners for their drafts…")
    val requirementInputs = inputs.requirementInputs()
    val checklist = com.hereliesaz.geministrator.orchestration.Requirements.extract(requirementInputs)
    return com.hereliesaz.geministrator.orchestration.planFromParents(packet, queen, queenDraft) { candidate ->
        com.hereliesaz.geministrator.orchestration.Requirements.checkPure(requirementInputs, candidate, checklist)
            .count { it.verdict == com.hereliesaz.geministrator.orchestration.RequirementVerdict.Unmet }
    }
}

/**
 * The plan for [inputs], made by [orchestrationRuntime] and, when [review] is set, read by the reviewer, reworked,
 * kept while it waits (with [planStore]) and put to the keeper through [confirmPlan]. Null when the keeper declines.
 * Without a review the planner's plan is returned as it is. What happens next is hers (`plan_loop.launch`).
 */
@OptIn(ExperimentalTime::class)
private suspend fun ApplicationRuntime.planAndDecide(
    inputs: PlanInputs,
    rawRuntime: OrchestrationAgentRuntime,
    rawReview: Pair<PlanReviewer, RoleDefinition>?,
    confirmPlan: (suspend (PlanDecision) -> Boolean)?,
    planStore: ReviewedPlanStore?,
): ChosenPlan? {
    val parentIds = inputs.parentRunIds.map { it.value }
    val collectiveBanks = try {
        com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.heredityBanks(
            parentIds.firstOrNull().orEmpty(),
            inputs.existingProject?.id?.value,
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }
    val planningBanks = (parentIds + collectiveBanks).distinct()
    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(planningBanks, captureStandalone = true)
    try {
        val orchestrationRuntime = memory.planner(rawRuntime, (inputs.staffing?.staff?.planner ?: BuiltInRoles.Planner).id.value)
        val review = rawReview?.let { (model, role) -> memory.reviewer(model, role.id.value) to role }
        var packet = inputs.packet
        var draft: OrchestrationPlan? = null
        var parented: com.hereliesaz.geministrator.orchestration.ParentedPlan? = null
        var card: PlanLoopCard? = null
        var state: PlanLoopLaunch? = null
        var heard: PlanLoopLaunchHeard = PlanLoopLaunchHeard.Start(reviewed = review != null)
        while (true) {
            val step = planLoopLaunch(state, heard)
            state = step.state
            for (effect in step.effects) {
                when (effect) {
                    PlanLoopLaunchEffect.Asking ->
                        reportLaunchProgress("Asking the planner for a swarm (${inputs.plannerRoles.size} roles available)…")
                    // Only a launch that will be reviewed has a planning field: the planner's egg, the reviewer who hatches from it.
                    PlanLoopLaunchEffect.Planning ->
                        review?.let { (_, role) -> reportPlanningStage(planningStage(inputs, PlanningPhase.Planning, null, 0, role)) }
                    is PlanLoopLaunchEffect.AskingAgain ->
                        reportLaunchProgress("Asking the planner again for ${if (effect.choice == com.hereliesaz.geministrator.orchestration.PlanSizeChoice.One) "one creature" else "a swarm"}…")
                    is PlanLoopLaunchEffect.Draft -> {
                        packet = effect.append?.let { inputs.packet.copy(instruction = inputs.packet.instruction + it) } ?: inputs.packet
                        val drafted = orchestrationRuntime.plan(packet)
                        draft = drafted
                        parented = null
                        heard = PlanLoopLaunchHeard.Drafted(
                            companions = review != null && orchestrationRuntime.planners.isNotEmpty(),
                            steps = drafted.steps.size,
                        )
                    }
                    PlanLoopLaunchEffect.Unreviewed ->
                        return ChosenPlan(checkNotNull(draft), null, PlanDecisionScore.Unreviewed, memory.chatBank)
                    // A reviewed plan is raised from the queen's draft and two planners' (the parents), when the money rule allows the calls.
                    is PlanLoopLaunchEffect.ParentGate -> heard = PlanLoopLaunchHeard.ParentGate(
                        reviewGateFor(checkNotNull(review).first, effect.callsSoFar) == com.hereliesaz.geministrator.queen.CallDecision.Allow,
                    )
                    PlanLoopLaunchEffect.Raise -> {
                        val raised = raisePlanFromParents(inputs, packet, orchestrationRuntime, checkNotNull(draft))
                        parented = raised
                        draft = raised.plan
                        heard = PlanLoopLaunchHeard.Raised(raised.calls, raised.plan.steps.size)
                    }
                    is PlanLoopLaunchEffect.Review -> {
                        val (reviewer, role) = checkNotNull(review)
                        val requirementInputs = inputs.requirementInputs()
                        val checklist = com.hereliesaz.geministrator.orchestration.Requirements.extract(requirementInputs)
                        val outcome = reviewUntilApproved(
                            packet = packet,
                            firstPlan = checkNotNull(draft),
                            planner = orchestrationRuntime,
                            reviewer = reviewer,
                            reviewerName = role.name,
                            instructions = role.instructions,
                            pinnedProviderId = role.preferredProviderId?.value,
                            onStage = { phase, current, round -> reportPlanningStage(planningStage(inputs, phase, current, round, role)) },
                            pureCheck = { candidate ->
                                com.hereliesaz.geministrator.orchestration.Requirements.checkPure(requirementInputs, candidate, checklist)
                            },
                            // The reviewer asks another Source than the planner's first, and is skipped (the checklist is the whole review) when the caps, a price or the room say so.
                            plannerSource = { orchestrationRuntime.lastSourceId },
                            reviewGate = { callsSoFar -> reviewGateFor(reviewer, callsSoFar) },
                            planningCalls = effect.planningCalls,
                        )
                        val plan = outcome.plan
                        val size = com.hereliesaz.geministrator.orchestration.PlanSizing.measure(inputs.objective, plan)
                        val ruleResults = com.hereliesaz.geministrator.orchestration.Requirements.checkPure(requirementInputs, plan, checklist)
                        val notes = PlanningNotes(
                            record = PlanningRecord(
                                plannerRole = (inputs.staffing?.staff?.planner ?: BuiltInRoles.Planner).name,
                                plannerSource = orchestrationRuntime.lastSourceId,
                                reviewerRole = role.name,
                                reviewerSource = outcome.reviewerSource,
                                rounds = outcome.rounds.size,
                                skipped = outcome.skipped,
                                checkedByRules = ruleResults.size,
                                metByRules = ruleResults.count { it.verdict == com.hereliesaz.geministrator.orchestration.RequirementVerdict.Met },
                                suggestions = outcome.suggestions.size,
                                sizeLine = com.hereliesaz.geministrator.orchestration.PlanSizing.storyLine(effect.proposed, effect.overrideTo, plan.steps.size, size.bigForSmallGoal),
                                parentsLine = parented?.storyLine(),
                            ),
                            suggestions = outcome.suggestions,
                        )
                        reportPlanningStage(planningStage(inputs, PlanningPhase.AwaitingKeeper, plan, outcome.rounds.size, role, outcome))
                        reportLaunchProgress("Waiting for your decision on the plan…")
                        // Kept while the keeper decides, so a restart does not cost them the plan or the reviewer's reasons.
                        planStore?.setPending(
                            PendingPlanLaunch(
                                fingerprint = inputs.fingerprint(role),
                                objective = inputs.objective,
                                projectName = inputs.projectName,
                                existingProjectId = inputs.existingProject?.id?.value,
                                repository = inputs.repository,
                                parentRunIds = inputs.parentRunIds.map { it.value },
                                packet = inputs.packet,
                                plan = plan,
                                rounds = outcome.rounds.map { StoredPlanRound(it.plan, it.verdict is PlanVerdict.Approve, it.verdict.reasons) },
                                problem = outcome.problem,
                                reviewerRoleId = role.id.value,
                                reviewerName = role.name,
                                createdAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
                                savedDefinitionId = inputs.design?.id?.value,
                                supplementalRoles = inputs.supplementalRoles,
                                design = inputs.design,
                                objectiveProvenance = inputs.objectiveProvenance,
                                notes = notes,
                                requireReview = inputs.requireReview,
                                resized = effect.overrideTo != null,
                                planningBank = memory.chatBank,
                            ),
                        )
                        // The keeper may ask once for the other size: the card's button sets [resize] and answers "do not start", and the plan is made again with that constraint.
                        val resize = com.hereliesaz.geministrator.orchestration.PlanResize()
                        val start = checkNotNull(confirmPlan)(
                            PlanDecision(
                                inputs.objective, role.name, outcome, inputs.packet.availableAgents.associate { it.id to it.name },
                                size = size, resize = resize.takeIf { effect.offerResize },
                            ),
                        )
                        planStore?.clearPending()
                        card = PlanLoopCard(plan, outcome.rounds.size, notes)
                        heard = PlanLoopLaunchHeard.Decided(start, resize.requested, size.single, outcome.calls)
                    }
                    PlanLoopLaunchEffect.Declined -> {
                        recordDeclinedPlan(checkNotNull(card).plan, inputs.objective)
                        reportLaunchProgress("The plan was not started")
                        return null
                    }
                    is PlanLoopLaunchEffect.Start -> {
                        val answered = checkNotNull(card)
                        reportPlanningStage(planningStage(inputs, PlanningPhase.Started, answered.plan, answered.rounds, checkNotNull(review).second))
                        return ChosenPlan(answered.plan, answered.notes, effect.score, memory.chatBank)
                    }
                }
            }
        }
    } finally {
        memory.flushReplies()
    }
}

@OptIn(ExperimentalTime::class)
suspend fun ApplicationRuntime.launchOrchestratedWorkflow(
    projectName: String,
    objective: String,
    orchestrationRuntime: OrchestrationAgentRuntime,
    repository: RepositoryRef? = null,
    existingProject: Project? = null,
    /** Runs the new run continues (one) or merges (several); empty starts a new root lineage. */
    continuesWorkflowRunIds: List<WorkflowRunId> = emptyList(),
    /**
     * Reads the planner's plan before a run exists and sends it back for rework until it approves (see
     * [reviewUntilApproved]). It reviews only together with [confirmPlan]: the keeper always has the final say.
     */
    planReviewer: PlanReviewer? = null,
    /** Shows the keeper the reviewed plan and the reviewer's reasons; true starts the run, false does not. */
    confirmPlan: (suspend (PlanDecision) -> Boolean)? = null,
    /** Keeps a reviewed plan that waits for the keeper across a restart (see [resumePendingPlanLaunch]). */
    planStore: ReviewedPlanStore? = null,
    /** Where [objective] came from; a remote agent's request is not the keeper's own typing. */
    objectiveProvenance: ContextProvenance = ContextProvenance.KeeperWritten,
    /** The queen's research before planning (docs/Keepers-Room.md); null plans without it. */
    research: com.hereliesaz.geministrator.research.ResearchStep? = null,
    researchContext: com.hereliesaz.geministrator.research.ResearchContext = com.hereliesaz.geministrator.research.ResearchContext(),
    /** The keeper asked, in the launch form's options, for every result to be reviewed (OR-ed with the goal's own words). */
    requireReview: Boolean = false,
) {
    reportLaunchProgress("Reading your objective…")
    val cleanObjective = objective.trim()
    parseHallMonitorTrialLaunchObjective(cleanObjective)?.let { trial ->
        testHallMonitorSolution(
            findingId = trial.findingId,
            solutionIndex = trial.solutionIndex,
            orchestrationRuntime = orchestrationRuntime,
        )
        return
    }

    var inputs = planInputs(projectName, objective, repository, existingProject, continuesWorkflowRunIds, objectiveProvenance = objectiveProvenance, requireReview = requireReview)
    if (research != null) {
        reportLaunchProgress("Looking for what could help before planning…")
        val outcome = try {
            research.run(inputs.objective, researchContext.copy(repositoryLinked = researchContext.repositoryLinked || inputs.repository != null), "plan-${inputs.objective.hashCode()}")
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            com.hereliesaz.geministrator.research.ResearchOutcome.None
        }
        inputs = inputs.withResearch(outcome)
    }
    val review = reviewRole(planReviewer, confirmPlan, inputs.launchRoles)
    val chosen = planAndDecide(inputs, orchestrationRuntime, review, confirmPlan, planStore) ?: return
    startPlannedWorkflow(inputs, chosen.plan, chosen.notes, chosen.decision, chosen.planningBank)
    retainPlanningForCurrentRun(orchestrationRuntime, planReviewer)
}

/**
 * Launches a saved hive. One with an Orchestrator in it is a rough design (see SavedHivePlanning.kt): the Orchestrator
 * plans from it before any run exists, the reviewer reads the plan, and the keeper decides, as for [launchOrchestratedWorkflow];
 * the run is of the planned hive and the saved design is left as drawn. Every other saved hive, and any launch
 * without a planner, a reviewer and a keeper to decide (a remote interface cannot be one: invariant 8), launches as it always did.
 */
@OptIn(ExperimentalTime::class)
internal suspend fun ApplicationRuntime.launchPlannedSavedWorkflow(
    definition: WorkflowDefinition,
    projectName: String,
    objective: String,
    repository: RepositoryRef?,
    existingProject: Project?,
    supplementalRoles: List<RoleDefinition>,
    continuesWorkflowRunIds: List<WorkflowRunId>,
    orchestrationRuntime: OrchestrationAgentRuntime,
    planReviewer: PlanReviewer,
    confirmPlan: suspend (PlanDecision) -> Boolean,
    planStore: ReviewedPlanStore?,
    objectiveProvenance: ContextProvenance = ContextProvenance.KeeperWritten,
): Boolean {
    val rough = savedHiveRoughDesign(definition) ?: return false
    val inputs = planInputs(
        projectName, objective, repository, existingProject, continuesWorkflowRunIds,
        design = definition to rough,
        supplementalRoles = supplementalRoles,
        objectiveProvenance = objectiveProvenance,
    )
    val review = reviewRole(planReviewer, confirmPlan, inputs.launchRoles) ?: return false
    val chosen = planAndDecide(inputs, orchestrationRuntime, review, confirmPlan, planStore) ?: return true
    startPlannedWorkflow(inputs, chosen.plan, chosen.notes, chosen.decision, chosen.planningBank)
    retainPlanningForCurrentRun(orchestrationRuntime, planReviewer)
    return true
}

/**
 * Offers again the reviewed plan a restart interrupted, if there is one and nothing it was made from has
 * changed: the same objective, repository, runs it continues, planner roles and reviewer (and, for a saved hive,
 * its rough design). The keeper is resuming the decision they were looking at; if anything differs, or the plan
 * has gone stale, it is dropped and they start afresh. Returns true when a decision was offered (and answered).
 * Starting it is still the keeper's Start in the app, through [confirmPlan].
 */
@OptIn(ExperimentalTime::class)
suspend fun ApplicationRuntime.resumePendingPlanLaunch(
    planStore: ReviewedPlanStore,
    confirmPlan: suspend (PlanDecision) -> Boolean,
): Boolean {
    val pending = planStore.pending(Clock.System.now().toEpochMilliseconds()) ?: return false
    val inputs = try {
        val saved = pending.savedDefinitionId?.let { id ->
            // A hive in the library is read again, so an edit to it is seen; one a package brought is not saved, so the plan's own copy is used.
            val definition = persistence.definitions.get(WorkflowDefinitionId(id)) ?: pending.design ?: error("The saved swarm is gone")
            definition to (savedHiveRoughDesign(definition) ?: error("The saved swarm is no longer a rough design"))
        }
        planInputs(
            projectName = pending.projectName,
            objective = pending.objective,
            repository = pending.repository,
            existingProject = pending.existingProjectId?.let { persistence.projects.get(ProjectId(it)) ?: error("The project is gone") },
            continuesWorkflowRunIds = pending.parentRunIds.map(::WorkflowRunId),
            design = saved,
            supplementalRoles = pending.supplementalRoles,
            objectiveProvenance = pending.objectiveProvenance,
            requireReview = pending.requireReview,
        )
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        planStore.clearPending()
        return false
    }
    val role = planReviewerRole(inputs.launchRoles)
    val stillValid = role != null && role.id.value == pending.reviewerRoleId &&
        inputs.fingerprint(role) == pending.fingerprint &&
        runCatching { pending.plan.validateAgainst(inputs.packet) }.isSuccess
    if (!stillValid || role == null) {
        planStore.clearPending()
        return false
    }
    val outcome = PlanReviewOutcome(
        plan = pending.plan,
        rounds = pending.rounds.map { PlanReviewRound(it.plan, if (it.approved) PlanVerdict.Approve(it.reasons) else PlanVerdict.Reject(it.reasons)) },
        problem = pending.problem,
        skipped = pending.notes?.record?.skipped,
    )
    reportPlanningStage(planningStage(inputs, PlanningPhase.AwaitingKeeper, pending.plan, outcome.rounds.size, role, outcome))
    reportLaunchProgress("Waiting for your decision on the plan…")
    val start = confirmPlan(
        PlanDecision(
            inputs.objective, pending.reviewerName, outcome, inputs.packet.availableAgents.associate { it.id to it.name },
            size = com.hereliesaz.geministrator.orchestration.PlanSizing.measure(inputs.objective, pending.plan),
        ),
    )
    planStore.clearPending()
    val answered = planLoopLaunch(null, PlanLoopLaunchHeard.Resumed(start, pending.resized)).effects.single()
    if (answered !is PlanLoopLaunchEffect.Start) {
        recordDeclinedPlan(pending.plan, inputs.objective)
        reportLaunchProgress("The plan was not started")
        return true
    }
    reportPlanningStage(planningStage(inputs, PlanningPhase.Started, pending.plan, outcome.rounds.size, role))
    startPlannedWorkflow(inputs, pending.plan, pending.notes, answered.score, pending.planningBank)
    return true
}

/**
 * Asks the planner to propose a swarm for [prompt] and returns it for the keeper to edit. A draft
 * only proposes: no project, run or repository is created or read. Actual returned outputs join collective memory when enabled.
 */
internal suspend fun ApplicationRuntime.draftSwarm(
    prompt: String,
    orchestrationRuntime: OrchestrationAgentRuntime,
    /** Reviews the draft before it is shown; what it said is added to the draft's notes. Null drafts unreviewed. */
    planReviewer: PlanReviewer? = null,
): SwarmDraftResult {
    val roles = com.hereliesaz.geministrator.template.LaunchRoles.resolve(activeRoles(resolveRoleCollection(persistence.roles.all())))
    // Only roles a linked provider can staff, as at launch; with none, offer them all so the failure names the gap.
    val staffable = swarmDraftRoles(roles)
        .filter { role -> providerRegistry.canStaff(role.capabilitiesRequired, null) }
        .ifEmpty { swarmDraftRoles(roles) }
    val queenInstructions = roles.firstOrNull { it.id == com.hereliesaz.geministrator.domain.BuiltInRoles.Orchestrator.id }?.keeperInstructions.orEmpty()
    val packet = swarmDraftPacket(prompt, staffable).let {
        it.copy(instruction = com.hereliesaz.geministrator.domain.KeeperInstructions.prependTo(it.instruction, queenInstructions))
    }.withScores(scoreBreakdownForPlanning()).withReviews(swarmReviewsForPlanning())
    if (packet.objective.isEmpty()) return SwarmDraftResult.Problem(SwarmDraftProblem.NoPrompt)
    if (packet.availableAgents.isEmpty()) return SwarmDraftResult.Problem(SwarmDraftProblem.NoRoles)
    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(emptyList(), captureStandalone = true)
    try {
        val planner = memory.planner(orchestrationRuntime, BuiltInRoles.Planner.id.value)
        val notes = mutableListOf<String>()
        val plan = try {
            // Failover notes ("OpenAI is out of credit; continued with Claude.") ride back with the draft.
            kotlinx.coroutines.withContext(com.hereliesaz.geministrator.workflow.FailoverNotes { notes += it }) {
                planner.plan(packet)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            return swarmDraftFailure(failure)
        }
        var chosen = plan
        reviewRole(planReviewer, planReviewer, roles)?.let { (reviewer, role) ->
            val outcome = try {
                kotlinx.coroutines.withContext(com.hereliesaz.geministrator.workflow.FailoverNotes { notes += it }) {
                    reviewUntilApproved(packet, plan, planner, memory.reviewer(reviewer, role.id.value), role.name, role.instructions, role.preferredProviderId?.value)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            }
            notes += planReviewNotes(role.name, outcome)
            // A rework that cannot be drafted (too many creatures, say) must not cost the draft the keeper already had.
            if (swarmDraftFromPlan(prompt, outcome.plan, staffable) is SwarmDraftResult.Ready) {
                chosen = outcome.plan
            } else if (outcome.plan !== plan) {
                notes += getString(Res.string.rt_rework_unusable)
            }
        }
        return swarmDraftFromPlan(prompt, chosen, staffable).let { if (it is SwarmDraftResult.Ready) it.copy(notes = notes.toList()) else it }
    } finally {
        memory.flushReplies()
    }
}

/**
 * The reviewer and the role it speaks as, when a review should happen: a reviewer exists, a role may review
 * plans, and (for a launch) a keeper decision exists to show it to. Otherwise the plan goes ahead as it always did.
 */
private fun reviewRole(
    reviewer: PlanReviewer?,
    keeperDecision: Any?,
    roles: List<com.hereliesaz.geministrator.domain.RoleDefinition>,
): Pair<PlanReviewer, com.hereliesaz.geministrator.domain.RoleDefinition>? {
    if (reviewer == null || keeperDecision == null) return null
    val role = planReviewerRole(roles) ?: return null
    return reviewer to role
}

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
import com.hereliesaz.geministrator.orchestration.firstStep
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
        OrchestrationPacket(
            objective = cleanObjective,
            currentState = "rough-design",
            availableAgents = agents,
            currentPlan = design.second.steps,
            instruction = ROUGH_DESIGN_INSTRUCTION,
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

/**
 * What is missing for the queen to plan and review, from her [staffing] and the [linkedSourceIds] that can answer:
 * no Source, a disabled or broken planner or reviewer, both on one Source. Pure; nothing here blocks a launch.
 */
internal fun staffingMissing(staffing: com.hereliesaz.geministrator.queen.QueenStaffing, linkedSourceIds: List<String>): List<com.hereliesaz.geministrator.queen.Missing> {
    val staff = staffing.staff
    val fromSources = com.hereliesaz.geministrator.queen.missingForPlanning(
        linkedSourceIds,
        staff?.planner?.preferredProviderId?.value,
        staff?.reviewer?.preferredProviderId?.value,
    ).filter { staff != null || it.kind == com.hereliesaz.geministrator.queen.MissingKind.NoSource }
    val none = fromSources.filter { it.kind == com.hereliesaz.geministrator.queen.MissingKind.NoSource }
    return none + staffing.missing + (fromSources - none.toSet())
}

private val TEACHING_WORDS = Regex("\\b(teach|taught|tutor|learn|explain|walk me through|ins and outs|show me how)", RegexOption.IGNORE_CASE)

/**
 * What the planner is told to do with a new objective. A linked repository is named, with the limit of what a step sees
 * of it; an objective to teach or explain gets the shape of a lesson, since the minimal plan for it is one step that
 * cannot read the repository.
 */
internal fun newWorkflowInstruction(objective: String, repository: RepositoryRef?, availableTools: List<String> = emptyList()): String = buildString {
    append("Create the minimal executable dependency-correct workflow DAG needed to satisfy the objective.")
    append(com.hereliesaz.geministrator.orchestration.SMALLEST_PLAN_INSTRUCTION)
    append(com.hereliesaz.geministrator.domain.TaskResources.PLAN_INSTRUCTION)
    if (repository != null) {
        append(" A repository is linked (").append(repository.name).append("). A step sees only short excerpts of it, its README and docs first,")
        append(" so name the files or parts each step should read in that step's objective.")
        if (repository.source in setOf(com.hereliesaz.geministrator.domain.RepositorySource.GitHub,
                com.hereliesaz.geministrator.domain.RepositorySource.GitLab,
                com.hereliesaz.geministrator.domain.RepositorySource.Local)) {
            append(" For a read-only question about known repository files, choose the read-repository-files template, ")
            append(" declare the literal paths in repository_files, and leave the target input empty. Aive supplies the files. ")
            if (repository.source in setOf(com.hereliesaz.geministrator.domain.RepositorySource.GitHub,
                    com.hereliesaz.geministrator.domain.RepositorySource.GitLab)) {
                append(" If exact paths are unknown, omit repository_files for that read template; Aive discovers and reads a bounded relevant sample. ")
                append(" Never invent paths or claim that the sample is exhaustive.")
            }
            append(" Do not assign repository edits merely to answer a question.")
        }
        if (repository.source in setOf(com.hereliesaz.geministrator.domain.RepositorySource.GitHub,
                com.hereliesaz.geministrator.domain.RepositorySource.Local)) {
            append(" For a file-editing objective with known exact paths, choose the prepare-files-for-repository template and ")
            append(" declare those literal paths in its repository_files resource (no globs). Aive reads and commits the files ")
            append(" itself after reviewing the proposed contents; leave the target branch input empty unless the user specifies one. ")
            append(" Do not request repository editing for a task that only answers a question.")
        }
    }
    if (TEACHING_WORDS.containsMatchIn(objective)) {
        append(" The objective is to teach: plan a survey of the material, a curriculum ordered by prerequisites, then one step per major part")
        append(" that explains it with examples (size the plan to the material). Each step's result is text the user reads, so require no approval unless a step changes something.")
        append(" The user is never tested: the only thing ever asked of them is qualitative, like \"With me so far?\", and that is asked outside the plan.")
        append(" Plan no quiz, no question about what the user knows, no verification of understanding and no step that judges whether the user did a task or answered,")
        append(" because no step can see the user and a reviewer asked to judge that can only reject it, which fails the swarm.")
        if (com.hereliesaz.geministrator.intro.TutorialRouter.isTutorialGoal(objective)) {
            // The tutorial hive is both the lesson and its writer: each lesson creature hands in the overlay itself (tour/LessonArtifactBridge.kt).
            append(" Each step that teaches one control of the app must END its output with exactly one JSON line, a lesson payload, and nothing after it:")
            append(" {\"target\":\"<a registered control id>\",\"sentence\":\"<one short instruction>\",\"expect\":{\"type\":\"tapped\",\"target\":\"<the same id>\"},")
            append("\"explain\":\"<a few sentences>\",\"ifMissed\":\"<a hint>\",\"checkIn\":\"<one short question ending in ?>\",\"anotherWay\":\"<the same, said another way>\",")
            append("\"smaller\":[\"<tiny move one>\",\"<tiny move two>\"]}.")
            append(" The registered control ids are: ")
            append(com.hereliesaz.geministrator.tour.TourTargetId.entries.map { it.name }.filter { it != "HIVE_CREATURES" }.joinToString(", "))
            append(". Use only those.")
            append(" The checkIn only asks how the user feels (for example \"With me so far?\"), never what they know. A payload that breaks the lesson rules is turned back and the step is done again.")
        }
    }
    if (availableTools.isNotEmpty()) append(com.hereliesaz.geministrator.research.RESEARCH_PLAN_INSTRUCTION)
}

/** The packet with the queen's scores, when there are any. */
private fun OrchestrationPacket.withScores(scores: List<String>): OrchestrationPacket =
    if (scores.isEmpty()) this else copy(scoreBreakdown = scores, instruction = instruction + SCORE_INSTRUCTION)

/** The packet with the queen's earlier reviews, which she reads as she sets up a swarm. */
private fun OrchestrationPacket.withReviews(reviews: List<String>): OrchestrationPacket =
    if (reviews.isEmpty()) this else copy(swarmReviews = reviews, instruction = instruction + REVIEW_INSTRUCTION)

private const val REVIEW_INSTRUCTION =
    " swarmReviews are your own reviews of earlier swarms, each creature with its mark, and after each the keeper's judgment " +
        "where one was given, which is separate from yours. Read them before you set up this one."

private const val SCORE_INSTRUCTION =
    " scoreBreakdown says how your earlier plans and choices of worker scored, run by run and line by line."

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

/** The planning stage for the field, from the roles in hand. */
private fun planningStage(
    inputs: PlanInputs,
    phase: PlanningPhase,
    plan: OrchestrationPlan?,
    round: Int,
    reviewer: RoleDefinition,
    verdict: PlanningVerdict? = null,
): PlanningStage {
    val planner = BuiltInRoles.Planner
    val first = plan?.firstStep()
    return PlanningStage(
        phase = phase,
        planner = inputs.staffing?.staff?.planner ?: inputs.launchRoles.firstOrNull { it.id == planner.id } ?: planner,
        reviewer = reviewer,
        firstStepRole = first?.let { step -> inputs.launchRoles.firstOrNull { it.id.value == step.roleId } },
        firstStepName = first?.name,
        round = round,
        verdict = verdict,
    )
}

private fun PlanReviewOutcome.verdict(): PlanningVerdict = when {
    problem != null -> PlanningVerdict.Unreachable
    approved -> PlanningVerdict.Approved
    else -> PlanningVerdict.NotApproved
}

/**
 * The plan raised from the queen's [queenDraft] and her companions' drafts ([planFromParents]), or null when the money rule
 * does not allow the extra calls (the first planning call is already made, so [callsSoFar] is one) or nobody else can draft.
 */
private suspend fun ApplicationRuntime.raisePlanFromParents(
    inputs: PlanInputs,
    packet: OrchestrationPacket,
    queen: OrchestrationAgentRuntime,
    queenDraft: OrchestrationPlan,
    reviewer: PlanReviewer,
): com.hereliesaz.geministrator.orchestration.ParentedPlan? {
    if (queen.planners.isEmpty() || reviewGateFor(reviewer, 1) != com.hereliesaz.geministrator.queen.CallDecision.Allow) return null
    reportLaunchProgress("Asking two more planners for their drafts…")
    val requirementInputs = com.hereliesaz.geministrator.orchestration.RequirementInputs(
        objective = inputs.objective,
        objectiveExternal = inputs.objectiveProvenance.isUntrusted(),
        roles = inputs.launchRoles,
        availableRoleIds = inputs.plannerRoles.map { it.id.value }.toSet(),
        requireReview = inputs.requireReview,
        requireBisociation = true,
    )
    val checklist = com.hereliesaz.geministrator.orchestration.Requirements.extract(requirementInputs)
    return com.hereliesaz.geministrator.orchestration.planFromParents(packet, queen, queenDraft) { candidate ->
        com.hereliesaz.geministrator.orchestration.Requirements.checkPure(requirementInputs, candidate, checklist)
            .count { it.verdict == com.hereliesaz.geministrator.orchestration.RequirementVerdict.Unmet }
    }
}

/**
 * The plan for [inputs], made by [orchestrationRuntime] and, when [review] is set, read by the reviewer, reworked,
 * kept while it waits (with [planStore]) and put to the keeper through [confirmPlan]. Null when the keeper declines.
 * Without a review the planner's plan is returned as it is.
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
        reportLaunchProgress("Asking the planner for a swarm (${inputs.plannerRoles.size} roles available)…")
        // Only a launch that will be reviewed has a planning field: the planner's egg, the reviewer who hatches from it.
        review?.let { (_, role) -> reportPlanningStage(planningStage(inputs, PlanningPhase.Planning, null, 0, role)) }
        var packet = inputs.packet
        var firstPlan = orchestrationRuntime.plan(packet)
        if (review == null) return ChosenPlan(firstPlan, null, PlanDecisionScore.Unreviewed, memory.chatBank)
        // A reviewed plan is raised from the queen's draft and two planners' (the parents), when the money rule allows the calls.
        var parented: com.hereliesaz.geministrator.orchestration.ParentedPlan? = raisePlanFromParents(inputs, packet, orchestrationRuntime, firstPlan, review.first)
        firstPlan = parented?.plan ?: firstPlan
        val proposed = firstPlan.steps.size
        var overrideTo: com.hereliesaz.geministrator.orchestration.PlanSizeChoice? = null
        while (true) {
            val (reviewer, role) = review
            val requirementInputs = com.hereliesaz.geministrator.orchestration.RequirementInputs(
                objective = inputs.objective,
                objectiveExternal = inputs.objectiveProvenance.isUntrusted(),
                roles = inputs.launchRoles,
                availableRoleIds = inputs.plannerRoles.map { it.id.value }.toSet(),
                requireReview = inputs.requireReview,
                requireBisociation = true,
            )
            val checklist = com.hereliesaz.geministrator.orchestration.Requirements.extract(requirementInputs)
            val outcome = reviewUntilApproved(
                packet = packet,
                firstPlan = firstPlan,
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
                planningCalls = parented?.calls ?: 1,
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
                    sizeLine = com.hereliesaz.geministrator.orchestration.PlanSizing.storyLine(proposed, overrideTo, plan.steps.size, size.bigForSmallGoal),
                    parentsLine = parented?.storyLine(),
                ),
                suggestions = outcome.suggestions,
            )
            reportPlanningStage(planningStage(inputs, PlanningPhase.AwaitingKeeper, plan, outcome.rounds.size, role, outcome.verdict()))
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
                    resized = overrideTo != null,
                    planningBank = memory.chatBank,
                ),
            )
            // The keeper may ask once for the other size: the card's button sets [resize] and answers "do not start", and the plan is made again with that constraint.
            val resize = com.hereliesaz.geministrator.orchestration.PlanResize()
            val start = checkNotNull(confirmPlan)(
                PlanDecision(
                    inputs.objective, role.name, outcome, inputs.packet.availableAgents.associate { it.id to it.name },
                    size = size, resize = if (overrideTo == null) resize else null,
                ),
            )
            planStore?.clearPending()
            if (!start && resize.requested && overrideTo == null) {
                val choice = size.choice.opposite
                overrideTo = choice
                packet = inputs.packet.copy(instruction = inputs.packet.instruction + com.hereliesaz.geministrator.orchestration.PlanSizing.overrideInstruction(choice))
                reportLaunchProgress("Asking the planner again for ${if (choice == com.hereliesaz.geministrator.orchestration.PlanSizeChoice.One) "one creature" else "a swarm"}…")
                reportPlanningStage(planningStage(inputs, PlanningPhase.Planning, null, 0, role))
                firstPlan = orchestrationRuntime.plan(packet)
                parented = raisePlanFromParents(inputs, packet, orchestrationRuntime, firstPlan, review.first)
                firstPlan = parented?.plan ?: firstPlan
                continue
            }
            if (!start) {
                recordDeclinedPlan(plan, inputs.objective)
                reportLaunchProgress("The plan was not started")
                return null
            }
            reportPlanningStage(planningStage(inputs, PlanningPhase.Started, plan, outcome.rounds.size, role))
            return ChosenPlan(plan, notes, if (overrideTo == null) PlanDecisionScore.StartedAsWritten else PlanDecisionScore.Edited, memory.chatBank)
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
    reportPlanningStage(planningStage(inputs, PlanningPhase.AwaitingKeeper, pending.plan, outcome.rounds.size, role, outcome.verdict()))
    reportLaunchProgress("Waiting for your decision on the plan…")
    val start = confirmPlan(
        PlanDecision(
            inputs.objective, pending.reviewerName, outcome, inputs.packet.availableAgents.associate { it.id to it.name },
            size = com.hereliesaz.geministrator.orchestration.PlanSizing.measure(inputs.objective, pending.plan),
        ),
    )
    planStore.clearPending()
    if (!start) {
        recordDeclinedPlan(pending.plan, inputs.objective)
        reportLaunchProgress("The plan was not started")
        return true
    }
    reportPlanningStage(planningStage(inputs, PlanningPhase.Started, pending.plan, outcome.rounds.size, role))
    startPlannedWorkflow(
        inputs, pending.plan, pending.notes,
        if (pending.resized) PlanDecisionScore.Edited else PlanDecisionScore.StartedAsWritten,
        pending.planningBank,
    )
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

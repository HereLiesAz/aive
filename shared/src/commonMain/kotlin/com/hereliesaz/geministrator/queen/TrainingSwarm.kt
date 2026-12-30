package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.InboxEntryKind
import com.hereliesaz.geministrator.domain.AcceptanceCriterion
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.EnvironmentPlanningPolicy
import com.hereliesaz.geministrator.domain.IntegrationPolicy
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.TimeLimit
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.research.ResearchText
import kotlinx.serialization.Serializable

// The training swarm and what is read back from a run of it. The rules are the queen's, in Rust (`training` in
// `rust/crates/aive-queen`); this is the app's side of them.

const val TRAINING_SCOPE_ID = "train-scope"
const val TRAINING_RESEARCH_ID = "train-research"
const val TRAINING_LESSONS_ID = "train-lessons"
const val TRAINING_GENERIC_ID = "train-practice-generic"
const val TRAINING_SPECIALIST_ID = "train-practice-specialist"
const val TRAINING_REVIEW_ID = "train-review"
const val TRAINING_RULING_ID = "train-ruling"
const val TRAINING_CHALLENGE_ID = "train-challenge"
const val TRAINING_OFFER_ID = "train-offer"

private const val DOMAIN_MAX = 80

/** The generic roles the swarm is made of (no new role kind). */
class TrainingRoles(
    val planner: RoleDefinition,
    val researcher: RoleDefinition,
    val trainer: RoleDefinition,
    val reviewer: RoleDefinition,
    val antagonist: RoleDefinition,
    val nanny: RoleDefinition,
    val queen: RoleDefinition,
)

/** The id suffix of a draft specialist: `<generic role id>-draft`. It is never the id of a stored role. */
const val TRAINING_DRAFT_SUFFIX = "-draft"

@Serializable
private data class TrainingParentWire(val name: String, val instructions: String)

@Serializable
private data class TrainingDraftWire(val name: String, val description: String, val instructions: String)

/**
 * The draft specialist the practice step runs as: a transient role (never stored as a role, so never a way around adoption)
 * made from [parent] with the generic role as its parent and instructions that mount the draft lessons as its own memory,
 * as reference data. Its id is `<parent id>-draft`; the generic role is never edited.
 */
fun draftSpecialistRole(parent: RoleDefinition): RoleDefinition {
    val draft = askQueenRules<TrainingParentWire, TrainingDraftWire>("training.draftRole", TrainingParentWire(parent.name, parent.instructions))
    return parent.copy(
        id = RoleDefinitionId(parent.id.value + TRAINING_DRAFT_SUFFIX),
        name = draft.name,
        description = draft.description,
        instructions = draft.instructions,
        parents = listOf(parent.id),
        hatchedFromRunId = null,
    )
}

/** What a training run is about, read back from its definition: the domain words, the generic role and the round. */
data class TrainingRunInfo(val domain: String, val parentRoleId: String, val round: Int)

@Serializable
private data class TrainingDefinedWire(val name: String, val description: String?, val parentRoleId: String?)

@Serializable
private data class TrainingRunInfoWire(val domain: String, val parentRoleId: String, val round: Int)

/** The domain, generic role and round of [definition], or null when it is not a training swarm. */
fun trainingRunInfo(definition: WorkflowDefinition): TrainingRunInfo? {
    val parent = definition.tasks.firstOrNull { it.id.value == TRAINING_GENERIC_ID }?.roleId?.value
    return askQueenRules<TrainingDefinedWire, TrainingRunInfoWire?>("training.runInfo", TrainingDefinedWire(definition.name, definition.description, parent))
        ?.let { TrainingRunInfo(it.domain, it.parentRoleId, it.round) }
}

@Serializable
private data class TrainingDefineAsk(val words: String, val parentName: String, val tasks: Int, val round: Int, val findings: List<String>)

@Serializable
private data class TrainingStepWire(
    val id: String,
    val name: String,
    val objective: String,
    val role: String,
    val criterion: String,
    val dependsOn: List<String>,
    /** Waits for the keeper's approval. */
    val approval: Boolean,
)

@Serializable
private data class TrainingDefinitionWire(val name: String, val description: String, val stepMinutes: Int, val steps: List<TrainingStepWire>)

/**
 * The training swarm for one round: an ordinary swarm of generic roles that turns [parent] (a generic role, never edited) plus
 * [domain] into a draft specialist. Planner scopes the domain and writes the practice tasks; Researcher gathers material through
 * the existing keeper-approved research path, with the keeper's few generic words only ([domain]); Trainer drafts sourced
 * lessons; the generic role and the draft specialist attempt the same tasks; Reviewer scores both; the Nanny rules pass, refine
 * or stop; the Antagonist challenges once; the queen asks the keeper in Messages (a step that waits for the keeper's approval).
 * [round] and [findings] carry a refine back to the trainer. Null with a blank domain. Manual integration, evidence only.
 */
fun trainingDefinition(
    id: WorkflowDefinitionId,
    domain: String,
    parent: RoleDefinition,
    roles: TrainingRoles,
    limits: TrainingLimits,
    round: Int = 1,
    findings: List<String> = emptyList(),
): WorkflowDefinition? {
    val words = ResearchText.clean(domain, DOMAIN_MAX)
    val made = askQueenRules<TrainingDefineAsk, TrainingDefinitionWire?>(
        "training.definition",
        TrainingDefineAsk(words, parent.name, limits.tasks, round, findings),
    ) ?: return null
    val draft = draftSpecialistRole(parent)
    val tasks = made.steps.map { step ->
        val role = when (step.role) {
            "Planner" -> roles.planner
            "Researcher" -> roles.researcher
            "Trainer" -> roles.trainer
            "Parent" -> parent
            "Draft" -> draft
            "Reviewer" -> roles.reviewer
            "Nanny" -> roles.nanny
            "Antagonist" -> roles.antagonist
            "Queen" -> roles.queen
            else -> error("the queen named no training role: ${step.role}")
        }
        TaskDefinition(
            id = TaskDefinitionId(step.id),
            name = step.name,
            objective = step.objective,
            roleId = role.id,
            executor = TaskExecutor.RoleAgent(role.id),
            dependsOn = step.dependsOn.mapTo(linkedSetOf()) { TaskDefinitionId(it) },
            acceptanceCriteria = listOf(AcceptanceCriterion(step.criterion)),
            approvalPolicy = if (step.approval) ApprovalPolicy.HumanApproval else ApprovalPolicy.None,
            environmentPlanningPolicy = EnvironmentPlanningPolicy.NotRequired,
            timeLimit = TimeLimit.minutes(made.stepMinutes),
        )
    }
    return WorkflowDefinition(
        id = id,
        name = made.name,
        description = made.description,
        tasks = tasks,
        integrationPolicy = IntegrationPolicy.Manual,
        testDesignPolicy = TestDesignPolicy.None,
    )
}

/** What the run's creatures wrote at [taskId]: the text artifacts of its completed step, or null while it is not complete. */
fun trainingStepText(run: WorkflowRun, taskId: String): String? {
    val taskRun = run.taskRuns.values.firstOrNull { it.taskDefinitionId.value == taskId } ?: return null
    if (taskRun.status != TaskRunStatus.Completed) return null
    return taskRun.artifacts.mapNotNull { it.textContent }.joinToString("\n")
}

/** The reviewer's findings: its non-score lines, one each, capped. */
fun reviewerFindings(reviewText: String): List<String> = askQueenRules("training.reviewerFindings", reviewText)

/** The practice results of a run, from the reviewer's step and the run's recorded spend; null until it is complete and readable. */
fun trainingResults(run: WorkflowRun): PracticeResults? {
    val review = trainingStepText(run, TRAINING_REVIEW_ID) ?: return null
    val usage = run.taskRuns.values.mapNotNull { it.usage }
    val spent = usage.mapNotNull { it.costUsd }.sum()
    return parsePracticeResults(review, spent, usage.any { it.costUnknown })
}

/**
 * The keeper's answer to the offer, read from the run: the offer step is the Messages entry (a task approval). Approved once the
 * step has completed, refused once it failed or was cancelled, none while it is open. Tied to exactly [adoption].
 */
internal fun trainingApproval(run: WorkflowRun, adoption: SpecialistAdoption, nowEpochMillis: Long): SpecialistApproval? {
    val offer = run.taskRuns.values.firstOrNull { it.taskDefinitionId.value == TRAINING_OFFER_ID } ?: return null
    val approved = askQueenRules<String, Boolean?>("training.approval", offer.status.name) ?: return null
    return SpecialistApproval(adoption, InboxEntryKind.TaskApproval, approved, nowEpochMillis)
}

package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.EcologyValues
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/*
 * The requirements checklist: what the keeper wrote or set, as statements a plan can be checked against. Whatever code can
 * tick is Pure and costs no model call; the rest is Judged by the reviewer. A requirement is never invented by a model.
 * The rules are hers, in aive-queen (`plan.*`).
 */

@Serializable
enum class RequirementSource { Goal, Gates, Safety, Vocabulary, Structure, KeeperRole, Review }

@Serializable
enum class RequirementCheck { Pure, Judged }

@Serializable
data class Requirement(
    val id: String,
    val source: RequirementSource,
    val text: String,
    val check: RequirementCheck,
    /** The keeper's own words, for a Goal clause. */
    val quote: String? = null,
)

@Serializable
enum class RequirementVerdict { Met, Unmet, CannotTell }

@Serializable
data class RequirementResult(val id: String, val verdict: RequirementVerdict, val evidence: String, val byCode: Boolean)

data class RequirementChecklist(val items: List<Requirement>) {
    /** The per-template floor: when true, every step that makes something reviewable must be followed by a check of the work. */
    val requiresReview: Boolean get() = items.any { it.id == Requirements.REVIEW_ID }

    val judged: List<Requirement> get() = items.filter { it.check == RequirementCheck.Judged }
}

/** What the checklist is made from. */
data class RequirementInputs(
    val objective: String,
    /** The objective did not come from the keeper's own typing. */
    val objectiveExternal: Boolean,
    val roles: List<RoleDefinition>,
    /** Roles the planner may use (a disabled or unstaffable role is not in it). */
    val availableRoleIds: Set<String>,
    /**
     * The keeper asked, at the start, for the work to be reviewed: the checklist then holds `R-review`. Left false, it is
     * still set when the keeper's own words ask for a review (see [Requirements.asksForReview]); otherwise the queen decides.
     */
    val requireReview: Boolean = false,
    /**
     * Writing and rhetoric steps must record a bisociation (see [Bisociation]): the checklist then holds `R-bisociation` when one of
     * the available roles is a writing or rhetoric role. Left false, nothing is asked of those steps.
     */
    val requireBisociation: Boolean = false,
    /** The most steps the plan may have: an agent queen's value. For steps added to a running swarm, the one that stood when it was made. */
    val maxSteps: Int = Requirements.MAX_PLAN_STEPS,
)

/**
 * The bisociation rule (docs/Bisociation.md). A step that writes or argues must say which unlinked pair of memories it works from,
 * or why it works from none. Code checks only that the choice is recorded; whether the pair is any good is the reviewer's and the
 * keeper's to judge. A different step, such as code, is never asked.
 */
object Bisociation {
    /** The roles whose steps are asked: the writers and the rhetoric-heavy drafters the keeper has left on ([BisociationRoles]). */
    val ROLE_IDS: Set<String> get() = BisociationRoles.enabled.value
    const val ID = "R-bisociation"

    fun asks(step: OrchestrationPlanStep): Boolean = step.roleId in ROLE_IDS

    /** Null when the step's record is acceptable, else what is missing. */
    fun problem(step: OrchestrationPlanStep): String? =
        askQueenRules("plan.bisociationProblem", PlanRecordedStep(step.id, step.bisociation))

    /** The engine's synthesis mode for a role (`hereliesaz/otherwise`). */
    fun modeFor(roleId: String): com.hereliesaz.otherwise.SynthesisMode =
        planSynthesisMode(askQueenRules("plan.synthesisMode", roleId))

    /**
     * What the writing step's own prompt gets from the pair it recorded (docs/Bisociation.md). The prompt itself is the engine's
     * (`hereliesaz/otherwise`: [com.hereliesaz.otherwise.synthesisPrompt], its instruction for the role's mode, then the anchor, the remote
     * domain and the shared mechanism), so nothing of it is written twice; nothing is added here. A record that is not `anchor × remote via hub` is passed on as it is. Null when the step is not
     * asked, recorded nothing, or recorded `none`.
     */
    fun promptLine(step: OrchestrationPlanStep): String? {
        if (!asks(step)) return null
        val pair = askQueenRules<PlanPairAsk, PlanPair?>("plan.bisociationPair", PlanPairAsk(step.roleId, step.bisociation)) ?: return null
        val record = pair.record
        val mode = planSynthesisMode(pair.mode)
        // The pair line is the engine's own record (`PairRecord`, its parse and its prompt builder, `hereliesaz/otherwise` 0.6.0); the names are
        // memory text. Nothing of that is written here.
        val body = when (val line = com.hereliesaz.otherwise.PairLine.parse(record)) {
            is com.hereliesaz.otherwise.PairRecord ->
                com.hereliesaz.otherwise.synthesisPrompt(line, mode)
            else -> com.hereliesaz.otherwise.synthesisInstruction(mode) + "\nPair: " + record
        }
        return "Bisociation for this step.\n$body"
    }

    /** What the planner is told, appended to its instruction only when the gate applies: it names the roles asked now. */
    fun plannerInstruction(): String =
        askQueenRules<List<String>, String>("plan.bisociationInstruction", ROLE_IDS.toList())
}

/** The engine's mode of the name her rules give. */
private fun planSynthesisMode(name: String): com.hereliesaz.otherwise.SynthesisMode = when (name) {
    "RHETORICAL_REFRAME" -> com.hereliesaz.otherwise.SynthesisMode.RHETORICAL_REFRAME
    "PROBLEM_SOLVING" -> com.hereliesaz.otherwise.SynthesisMode.PROBLEM_SOLVING
    else -> com.hereliesaz.otherwise.SynthesisMode.CREATIVE_WRITING
}

@Serializable
private data class PlanPairAsk(val roleId: String, val record: String?)

@Serializable
private data class PlanPair(val record: String, val mode: String)

@Serializable
private data class PlanRecordedStep(val id: String, val bisociation: String?)

@Serializable
private data class PlanExtractAsk(
    val objective: String,
    val objectiveExternal: Boolean,
    val requireReview: Boolean,
    val requireBisociation: Boolean,
    val availableRoleIds: List<String>,
    val bisociationRoleIds: List<String>,
    val tutorialGoal: Boolean,
    val maxSteps: Int,
    val maxGoalClauses: Int,
)

@Serializable
private data class PlanCheckStep(
    val id: String,
    val name: String,
    val objective: String,
    val roleId: String,
    val dependsOn: List<String>,
    val requiresHumanApproval: Boolean,
    val templateId: String?,
    val bisociation: String?,
    /** The template catalog says a reviewer can review what it makes. */
    val reviewable: Boolean,
    /** The steps whose output an input is bound to. */
    val boundTo: List<String>,
)

@Serializable
private data class PlanCheckAsk(
    val objective: String,
    val roles: List<PlanRole>,
    val availableRoleIds: List<String>,
    val bisociationRoleIds: List<String>,
    val items: List<Requirement>,
    val steps: List<PlanCheckStep>,
    val maxSteps: Int,
)

@Serializable
private data class PlanStepLimitAsk(val objective: String, val maxSteps: Int)

object Requirements {
    val MAX_PLAN_STEPS: Int get() = planSteps(EcologyValueBook.now())
    val MAX_GOAL_CLAUSES: Int get() = EcologyValueBook.now().planGoalClauses ?: planRulesLimits.maxGoalClauses
    const val REVIEW_ID = "R-review"

    /** True when the keeper's own words ask for the work to be reviewed. Pure; the queen decides otherwise. */
    fun asksForReview(objective: String): Boolean = askQueenRules("plan.asksForReview", objective)

    /** The most steps a plan may have under [values]. */
    internal fun planSteps(values: EcologyValues): Int = values.planSteps ?: planRulesLimits.maxPlanSteps

    /** The step limit the goal states ("at most 5 steps"), never above [MAX_PLAN_STEPS], which also holds when it states none. */
    fun stepLimit(objective: String): Int = askQueenRules("plan.stepLimit", PlanStepLimitAsk(objective, MAX_PLAN_STEPS))

    /** Deterministic: the same inputs give the same checklist (no clock, no model). */
    fun extract(inputs: RequirementInputs): RequirementChecklist = RequirementChecklist(
        askQueenRules(
            "plan.requirements",
            PlanExtractAsk(
                objective = inputs.objective,
                objectiveExternal = inputs.objectiveExternal,
                requireReview = inputs.requireReview,
                requireBisociation = inputs.requireBisociation,
                availableRoleIds = inputs.availableRoleIds.toList(),
                bisociationRoleIds = Bisociation.ROLE_IDS.toList(),
                tutorialGoal = com.hereliesaz.geministrator.intro.TutorialRouter.isTutorialGoal(inputs.objective),
                maxSteps = inputs.maxSteps,
                maxGoalClauses = MAX_GOAL_CLAUSES,
            ),
        ),
    )

    /** The results the code alone can give for the Pure items. */
    fun checkPure(inputs: RequirementInputs, plan: OrchestrationPlan, checklist: RequirementChecklist): List<RequirementResult> =
        askQueenRules(
            "plan.checkPure",
            PlanCheckAsk(
                objective = inputs.objective,
                roles = inputs.roles.map { it.planRole() },
                availableRoleIds = inputs.availableRoleIds.toList(),
                bisociationRoleIds = Bisociation.ROLE_IDS.toList(),
                items = checklist.items,
                steps = plan.steps.map { step ->
                    PlanCheckStep(
                        id = step.id,
                        name = step.name,
                        objective = step.objective,
                        roleId = step.roleId,
                        dependsOn = step.dependsOn,
                        requiresHumanApproval = step.requiresHumanApproval,
                        templateId = step.templateId,
                        bisociation = step.bisociation,
                        reviewable = com.hereliesaz.geministrator.template.Producibles.reviewable(step.templateId),
                        boundTo = step.templateInputs.values.mapNotNull {
                            com.hereliesaz.geministrator.template.StepInstantiation.boundTask(it)?.value
                        },
                    )
                },
                maxSteps = inputs.maxSteps,
            ),
        )

    /** Approve only when nothing is Unmet. A model's yes never overrules an Unmet result. */
    fun approves(results: List<RequirementResult>): Boolean = askQueenRules("plan.approves", results.map { it.verdict })
}

/** What the reviewer may suggest beyond the requirements: a closed set. */
@Serializable
enum class PlanSuggestionKind { AddCheck, SplitStep, ReorderSteps, AddApproval, SwapSource, ConnectSource, RaiseAllowance, Narrow, Other }

/** One idea beyond the requirements: plain text only, bounded. */
@Serializable
data class PlanSuggestion(val kind: PlanSuggestionKind, val text: String, val why: String, val stepId: String?)

/** The reviewer's reply lines. Malformed lines are counted, never shifted. */
@Serializable
data class ReviewReply(
    val results: List<RequirementResult>,
    val suggestions: List<PlanSuggestion>,
    val malformed: Int,
)

@Serializable
private data class PlanReplyAsk(val text: String, val judgedIds: List<String>)

object ReviewReplyParser {
    /**
     * Reads `REQ | id | MET|UNMET|UNSURE | step ids | evidence` and `SUGGEST | kind | text | why | step id or - `.
     * Unknown requirement ids and unknown kinds are dropped; at most three suggestions are kept.
     */
    fun parse(text: String, checklist: RequirementChecklist): ReviewReply =
        askQueenRules("plan.replyLines", PlanReplyAsk(text, checklist.judged.map { it.id }))
}

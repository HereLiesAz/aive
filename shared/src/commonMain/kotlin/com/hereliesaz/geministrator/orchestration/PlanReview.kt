package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.workflow.WorkflowRevisionGate
import com.hereliesaz.geministrator.workflow.WorkflowRevisionProposal
import com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict
import com.hereliesaz.geministrator.queen.CallDecision
import com.hereliesaz.geministrator.queen.GateReason
import com.hereliesaz.geministrator.queen.ModelUse
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/*
 * The plan reviewer (docs/Orchestration_layer.md, Plan review): before a run exists, a reviewer reads
 * the plan the planner drafted and either approves it or sends it back with its objections. The
 * planner reworks it, until the reviewer approves or the rounds run out. Then the keeper sees the
 * plan and the reasons and has the final say.
 *
 * The reviewer is advisory. It decides no approval gate and changes nothing: it returns words, and
 * the rework still goes through the same validation as any plan (THREAT_MODEL.md, invariant 4).
 */

/** How many times a plan is reviewed (and so at most one fewer reworked) before the keeper decides. */
const val MAX_PLAN_REVIEW_ROUNDS = 3

/** What the reviewer said. [reasons] is the model's own text: plain text, never markup. */
sealed interface PlanVerdict {
    val reasons: String

    /** Ideas beyond the requirements, read from the reviewer's SUGGEST lines. Plain text, never applied to this plan. */
    val suggestions: List<PlanSuggestion> get() = emptyList()

    /** The Source that answered, when it is known. */
    val answeredBy: String? get() = null

    data class Approve(
        override val reasons: String,
        override val suggestions: List<PlanSuggestion> = emptyList(),
        override val answeredBy: String? = null,
    ) : PlanVerdict

    data class Reject(
        override val reasons: String,
        override val suggestions: List<PlanSuggestion> = emptyList(),
        override val answeredBy: String? = null,
    ) : PlanVerdict
}

/** [this] with the Source that gave it noted. */
fun PlanVerdict.withSource(sourceId: String): PlanVerdict = when (this) {
    is PlanVerdict.Approve -> copy(answeredBy = sourceId)
    is PlanVerdict.Reject -> copy(answeredBy = sourceId)
}

/** What a reviewer is given: the packet the plan answers, the plan, and the role that reviews it. */
data class PlanReviewRequest(
    val packet: OrchestrationPacket,
    val plan: OrchestrationPlan,
    val reviewerName: String,
    /** The reviewing role's own instructions. */
    val instructions: String,
    /** The provider the role is pinned to, or null to leave it to the app. A pinned reviewer never switches silently. */
    val pinnedProviderId: String?,
    /** The Source that drafted the plan, when known: an unpinned reviewer asks another Source first (see reviewerSourceOrder). */
    val plannerSourceId: String? = null,
    /** Recipient-scoped tags only; advisory reference data, never reviewer instructions. */
    val memoryTags: List<String> = emptyList(),
)

/** Reads a plan and gives a verdict. It throws when it cannot be reached; callers treat that as no review. */
fun interface PlanReviewer {
    suspend fun review(request: PlanReviewRequest): PlanVerdict

    /** The Sources it may ask, for the gate's price check. Empty when it does not say, which a dollar cap treats as unpriced. */
    val uses: List<ModelUse> get() = emptyList()
}

/** One review: the plan that was read and what the reviewer said of it. */
data class PlanReviewRound(val plan: OrchestrationPlan, val verdict: PlanVerdict)

/**
 * How a review ended. [plan] is the last plan: the approved one, or the last one the reviewer saw (or the
 * last reworked) when it was never approved. [problem] says why the loop stopped early, when it did.
 */
data class PlanReviewOutcome(
    val plan: OrchestrationPlan,
    val rounds: List<PlanReviewRound>,
    val problem: String? = null,
    /** Why the reviewer was not asked (a price, a limit, no room): the checklist code can tick was then the whole review. */
    val skipped: GateReason? = null,
    /** What [WorkflowRevisionGate] made of a revision proposed to the reviewed plan; empty when none was proposed. Advisory, never applied. */
    val revisionFindings: List<String> = emptyList(),
) {
    /** Up to three ideas beyond the requirements, newest last, none repeated: kept for the next swarm, never applied to this plan. */
    val suggestions: List<PlanSuggestion>
        get() {
            val ideas = rounds.flatMap { it.verdict.suggestions }
            return askQueenRules<List<List<String>>, List<Int>>("plan.keptSuggestions", ideas.map { listOf(it.kind.name, it.text) })
                .map(ideas::get)
        }

    /** The Source of the last review that was asked, when it is known. */
    val reviewerSource: String? get() = rounds.lastOrNull { it.verdict.answeredBy != null }?.verdict?.answeredBy

    val approved: Boolean get() = problem == null && rounds.lastOrNull()?.verdict is PlanVerdict.Approve

    /** Every objection the reviewer raised, in order, for the keeper. */
    val objections: List<String> get() = rounds.map { it.verdict }.filterIsInstance<PlanVerdict.Reject>().map { it.reasons }
}

/**
 * Passes a revision proposed to a reviewed plan's workflow through [WorkflowRevisionGate] and records the result on the
 * outcome as plain-text findings for the keeper. Nothing is applied and the plan is unchanged.
 */
fun PlanReviewOutcome.withRevisionCheck(
    base: WorkflowDefinition,
    proposal: WorkflowRevisionProposal,
    /** The role catalog the review runs with (the same list [planReviewerRole] reads), so only a role it does not hold is unresolvable. */
    roles: List<RoleDefinition>,
): PlanReviewOutcome {
    val finding = when (val verdict = WorkflowRevisionGate.check(base, proposal, roles)) {
        WorkflowRevisionVerdict.Accept -> "Proposed revision by ${proposal.author}: no gate or capability changes."
        is WorkflowRevisionVerdict.NeedsKeeper ->
            "Proposed revision by ${proposal.author} needs the keeper: " + verdict.findings.joinToString(" ") { it.message }
        is WorkflowRevisionVerdict.Reject -> "Proposed revision by ${proposal.author} is rejected: " + verdict.reasons.joinToString(" ")
    }
    return copy(revisionFindings = revisionFindings + finding)
}

/**
 * Reviews [firstPlan], sending it back to [planner] with the reviewer's objections until it is approved
 * or [maxRounds] reviews have been made. A reviewer or planner that fails stops the loop with a
 * [PlanReviewOutcome.problem] and the plan so far; it never stops the launch.
 */
suspend fun reviewUntilApproved(
    packet: OrchestrationPacket,
    firstPlan: OrchestrationPlan,
    planner: OrchestrationAgentRuntime,
    reviewer: PlanReviewer,
    reviewerName: String,
    instructions: String,
    pinnedProviderId: String?,
    maxRounds: Int = MAX_PLAN_REVIEW_ROUNDS,
    /** Told where the loop is as it goes, so the field can show it: the phase, the plan in hand, the round under way. */
    onStage: suspend (PlanningPhase, OrchestrationPlan, Int) -> Unit = { _, _, _ -> },
    /**
     * What code alone can check of a plan (see [Requirements.checkPure]). A plan with an Unmet result is turned back at
     * no cost: no review call is made, and the model's yes can never overrule it.
     */
    pureCheck: ((OrchestrationPlan) -> List<RequirementResult>)? = null,
    /** The Source that drafted the plan, read when a review is asked for, so the reviewer can prefer another. */
    plannerSource: () -> String? = { null },
    /**
     * Asked before each review that code did not already settle, with the model calls made so far: anything but Allow skips the
     * reviewer, and the checklist is the whole review (see planningMayCall). Null always asks.
     */
    reviewGate: (suspend (callsSoFar: Int) -> CallDecision)? = null,
    /** Planning calls already made when the first review is asked for: one, or more when the plan was raised from parents. */
    planningCalls: Int = 1,
): PlanReviewOutcome {
    require(maxRounds > 0) { "maxRounds must be positive" }
    var plan = firstPlan
    val rounds = mutableListOf<PlanReviewRound>()
    for (round in 1..maxRounds) {
        reportLaunchProgress("$reviewerName is reviewing the plan (round $round of $maxRounds)…")
        onStage(PlanningPhase.Reviewing, plan, round)
        val unmetByCode = pureCheck?.invoke(plan)?.filter { it.verdict == RequirementVerdict.Unmet }.orEmpty()
        // The planning calls so far, then two per round (a review and a rework).
        val skipped = if (unmetByCode.isEmpty()) reviewGate?.invoke(planningCalls + 2 * (round - 1))?.skippedReason() else null
        if (skipped != null) {
            // Nothing code can tick failed. With no review yet, that is the whole review; after a rejection the reworked plan is not approved unseen.
            if (rounds.isEmpty()) rounds += PlanReviewRound(plan, PlanVerdict.Approve(CHECKLIST_ONLY_REASONS))
            reportLaunchProgress("$reviewerName was not asked: the checklist is the whole review")
            return PlanReviewOutcome(plan, rounds, skipped = skipped)
        }
        val verdict = if (unmetByCode.isNotEmpty()) {
            PlanVerdict.Reject(unmetByCode.joinToString("\n") { "${it.id}: ${it.evidence}" }.take(MAX_VERDICT_CHARS))
        } else try {
            reviewer.review(PlanReviewRequest(packet, plan, reviewerName, instructions, pinnedProviderId, plannerSource()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            return PlanReviewOutcome(plan, rounds, "The reviewer could not be reached: ${failure.message ?: failure::class.simpleName}")
        }
        rounds += PlanReviewRound(plan, verdict)
        if (verdict is PlanVerdict.Approve) {
            reportLaunchProgress("$reviewerName approved the plan")
            return PlanReviewOutcome(plan, rounds)
        }
        if (round == maxRounds) {
            reportLaunchProgress("$reviewerName did not approve the plan")
            return PlanReviewOutcome(plan, rounds)
        }
        reportLaunchProgress("$reviewerName asked for changes. Reworking the plan…")
        onStage(PlanningPhase.Reworking, plan, round + 1)
        plan = try {
            planner.repair(reworkPacket(packet, plan, verdict.reasons, round))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            return PlanReviewOutcome(plan, rounds, "The plan could not be reworked: ${failure.message ?: failure::class.simpleName}")
        }
    }
    error("unreachable: the last round returns")
}

@Serializable
private data class PlanRework(val currentState: String, val stepId: String, val summary: String, val instruction: String)

/** The packet that sends [plan] back to the planner: the plan, and the reviewer's objections as the failure to repair. */
internal fun reworkPacket(packet: OrchestrationPacket, plan: OrchestrationPlan, objections: String, round: Int): OrchestrationPacket {
    val rework = askQueenRules<String, PlanRework>("plan.rework", objections)
    return packet.copy(
        currentState = rework.currentState,
        currentPlan = plan.steps,
        failures = listOf(OrchestrationFailure(stepId = rework.stepId, summary = rework.summary, attempt = round)),
        instruction = rework.instruction,
    )
}

internal const val CHECKLIST_ONLY_REASONS = "Only the checklist was checked: the reviewer was not asked."

private fun CallDecision.skippedReason(): GateReason? = when (this) {
    CallDecision.Allow -> null
    is CallDecision.ChecklistOnly -> reason
    is CallDecision.Refuse -> reason
}

/**
 * The reviewer's reply as a verdict: its first nonblank line must be `VERDICT: APPROVE` or
 * `VERDICT: REJECT` (a little markdown around it is forgiven), and the rest is its reasons. Anything
 * else is no verdict, so null.
 */
fun parsePlanVerdict(text: String): PlanVerdict? = askQueenRules<String, PlanRuling?>("plan.verdict", text)?.let {
    if (it.approve) PlanVerdict.Approve(it.reasons, it.suggestions) else PlanVerdict.Reject(it.reasons, it.suggestions)
}

@Serializable
private data class PlanRuling(val approve: Boolean, val reasons: String, val suggestions: List<PlanSuggestion>)

private val MAX_VERDICT_CHARS: Int get() = planRulesLimits.maxVerdictChars

@Serializable
private data class PlanAgent(val id: String, val name: String, val details: String?)

@Serializable
private data class PlanReviewStep(
    val id: String,
    val name: String,
    val objective: String,
    val roleId: String,
    val dependsOn: List<String>,
    val requiresHumanApproval: Boolean,
    /** The "Works from" line of the step, or null when it lists nothing. */
    val worksFrom: String?,
)

@Serializable
private data class PlanPromptAsk(
    val reviewerName: String,
    val instructions: String,
    val objective: String,
    val memoryTags: List<String>,
    val roles: List<PlanAgent>,
    val steps: List<PlanReviewStep>,
    val missingDocs: List<String>,
)

/** The prompt a reviewer is asked: its role's words, the verdict contract, and the plan as data to judge. */
fun planReviewPrompt(request: PlanReviewRequest): String = askQueenRules(
    "plan.reviewPrompt",
    PlanPromptAsk(
        reviewerName = request.reviewerName,
        instructions = request.instructions,
        objective = request.packet.objective,
        memoryTags = request.memoryTags,
        roles = request.packet.availableAgents.map { PlanAgent(it.id, it.name, it.details) },
        steps = request.plan.steps.map { step ->
            PlanReviewStep(
                step.id, step.name, step.objective, step.roleId, step.dependsOn, step.requiresHumanApproval,
                request.plan.worksFromLine(step),
            )
        },
        missingDocs = request.plan.stepsMissingAiveDocs().map { it.id },
    ),
)

/**
 * The role that reviews plans: the generic Reviewer when it is enabled (a saved role under an old alias id,
 * "plan-reviewer", counts as it), else the Adversarial Reviewer, else the first enabled role that may reject
 * and approve plans (and is not the orchestrator or the planner). Null when there is none.
 */
fun planReviewerRole(roles: List<RoleDefinition>): RoleDefinition? =
    askQueenRules<List<PlanRole>, Int?>("plan.reviewerRole", roles.map { it.planRole() })?.let(roles::get)

/** What the keeper decides on at the end of a review: the objective, who reviewed, and how it went. */
data class PlanDecision(
    val objective: String,
    val reviewerName: String,
    val outcome: PlanReviewOutcome,
    /** Role id to the role's name, for the plan's steps. */
    val roleNames: Map<String, String> = emptyMap(),
    /** How many creatures the plan has and why (shown on the card); null shows no size line. */
    val size: PlanSize? = null,
    /** Set by the card's "instead" button; read by the launch after the keeper's answer. Null when the card offers no such button. */
    val resize: PlanResize? = null,
)

/** The review as short lines for a place with no room for the whole of it (the Draft box's notes). */
fun planReviewNotes(reviewerName: String, outcome: PlanReviewOutcome): List<String> = buildList {
    val rounds = outcome.rounds.size
    when {
        outcome.problem != null -> add(outcome.problem)
        outcome.approved && outcome.skipped != null -> add("The plan passed the checklist. $reviewerName was not asked, so the checklist was the whole review.")
        outcome.approved -> add(
            if (rounds == 1) "$reviewerName approved the plan." else "$reviewerName approved the plan after $rounds rounds.",
        )
        else -> add("$reviewerName did not approve the plan after $rounds rounds.")
    }
    if (!outcome.approved) outcome.rounds.lastOrNull()?.verdict?.takeIf { it is PlanVerdict.Reject }?.let { add(it.reasons) }
}

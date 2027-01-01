package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.EcologyValues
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
import kotlinx.serialization.SerialName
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

/** How many times a plan is reviewed (and so at most one fewer reworked) before the keeper decides. The number is hers. */
val MAX_PLAN_REVIEW_ROUNDS: Int get() = EcologyValueBook.now().planReviewRounds ?: planLoopLimits.maxReviewRounds

/** How many tries the queen gets at a revision the gate takes, under [values]. */
internal fun planRevisionRounds(values: EcologyValues = EcologyValueBook.now()): Int =
    values.planRevisionRounds ?: planLoopLimits.maxRevisionRounds

@Serializable
private data class PlanLoopLimits(val maxReviewRounds: Int, val maxRevisionRounds: Int)

private val planLoopLimits: PlanLoopLimits by lazy { askQueenRules<List<String>, PlanLoopLimits>("plan_loop.limits", emptyList()) }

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
    /** The planning calls made by the end of the review, for a plan made again to add to. */
    val calls: Int = 0,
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
    val found = when (val verdict = WorkflowRevisionGate.check(base, proposal, roles)) {
        WorkflowRevisionVerdict.Accept -> PlanLoopFinding(proposal.author, "accept", emptyList())
        is WorkflowRevisionVerdict.NeedsKeeper -> PlanLoopFinding(proposal.author, "needsKeeper", verdict.findings.map { it.message })
        is WorkflowRevisionVerdict.Reject -> PlanLoopFinding(proposal.author, "reject", verdict.reasons)
    }
    return copy(revisionFindings = revisionFindings + askQueenRules<PlanLoopFinding, String>("plan_loop.revisionFinding", found))
}

@Serializable
private data class PlanLoopFinding(val author: String, val gated: String, val notes: List<String>)

/**
 * Reviews [firstPlan], sending it back to [planner] with the reviewer's objections until it is approved
 * or [maxRounds] reviews have been made. A reviewer or planner that fails stops the loop with a
 * [PlanReviewOutcome.problem] and the plan so far; it never stops the launch.
 *
 * What happens next is hers (`plan_loop.review`), one step at a time; this asks the models and keeps the rounds.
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
    var reply: PlanVerdict? = null
    var skipped: GateReason? = null
    var failure: Throwable? = null
    var state: PlanLoopReview? = null
    var heard: PlanLoopReviewHeard = PlanLoopReviewHeard.Start(maxRounds, planningCalls)
    while (true) {
        val step = askQueenRules<PlanLoopReviewAsk, PlanLoopReviewStep>("plan_loop.review", PlanLoopReviewAsk(state, heard))
        state = step.state
        for (effect in step.effects) {
            when (effect) {
                PlanLoopReviewEffect.Record -> rounds += PlanReviewRound(plan, checkNotNull(reply))
                is PlanLoopReviewEffect.Reject -> rounds += PlanReviewRound(plan, PlanVerdict.Reject(effect.reasons))
                PlanLoopReviewEffect.Checklist -> rounds += PlanReviewRound(plan, PlanVerdict.Approve(CHECKLIST_ONLY_REASONS))
                is PlanLoopReviewEffect.Check -> {
                    reportLaunchProgress("$reviewerName is reviewing the plan (round ${effect.round} of ${effect.maxRounds})…")
                    onStage(PlanningPhase.Reviewing, plan, effect.round)
                    heard = PlanLoopReviewHeard.Checked(pureCheck?.invoke(plan).orEmpty())
                }
                is PlanLoopReviewEffect.Gate -> {
                    skipped = reviewGate?.invoke(effect.callsSoFar)?.skippedReason()
                    heard = PlanLoopReviewHeard.Gate(skipped != null)
                }
                PlanLoopReviewEffect.Review -> heard = try {
                    val verdict = reviewer.review(PlanReviewRequest(packet, plan, reviewerName, instructions, pinnedProviderId, plannerSource()))
                    reply = verdict
                    PlanLoopReviewHeard.Verdict(verdict is PlanVerdict.Approve)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (thrown: Throwable) {
                    failure = thrown
                    PlanLoopReviewHeard.ReviewFailed
                }
                is PlanLoopReviewEffect.Rework -> {
                    reportLaunchProgress("$reviewerName asked for changes. Reworking the plan…")
                    onStage(PlanningPhase.Reworking, plan, effect.round + 1)
                    heard = try {
                        plan = planner.repair(reworkPacket(packet, plan, rounds.last().verdict.reasons, effect.round))
                        PlanLoopReviewHeard.Reworked
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (thrown: Throwable) {
                        failure = thrown
                        PlanLoopReviewHeard.ReworkFailed
                    }
                }
                is PlanLoopReviewEffect.End -> return when (effect.how) {
                    PlanLoopEnding.Approved -> {
                        reportLaunchProgress("$reviewerName approved the plan")
                        PlanReviewOutcome(plan, rounds)
                    }
                    PlanLoopEnding.NotApproved -> {
                        reportLaunchProgress("$reviewerName did not approve the plan")
                        PlanReviewOutcome(plan, rounds)
                    }
                    PlanLoopEnding.Skipped -> {
                        reportLaunchProgress("$reviewerName was not asked: the checklist is the whole review")
                        PlanReviewOutcome(plan, rounds, skipped = skipped)
                    }
                    PlanLoopEnding.Unreachable -> PlanReviewOutcome(plan, rounds, "The reviewer could not be reached: ${failure.said()}")
                    PlanLoopEnding.NotReworked -> PlanReviewOutcome(plan, rounds, "The plan could not be reworked: ${failure.said()}")
                }.copy(calls = effect.calls)
            }
        }
    }
}

/** What a failure says for itself, or what kind it was. */
private fun Throwable?.said(): String? = checkNotNull(this).let { it.message ?: it::class.simpleName }

/** Where a review stands; hers to read, the app only hands it back. */
@Serializable
private data class PlanLoopReview(val maxRounds: Int, val calls: Int, val round: Int)

@Serializable
private sealed class PlanLoopReviewHeard {
    @Serializable
    @SerialName("start")
    data class Start(val maxRounds: Int, val planningCalls: Int) : PlanLoopReviewHeard()

    @Serializable
    @SerialName("checked")
    data class Checked(val results: List<RequirementResult>) : PlanLoopReviewHeard()

    @Serializable
    @SerialName("gate")
    data class Gate(val skipped: Boolean) : PlanLoopReviewHeard()

    @Serializable
    @SerialName("verdict")
    data class Verdict(val approve: Boolean) : PlanLoopReviewHeard()

    @Serializable
    @SerialName("reviewFailed")
    data object ReviewFailed : PlanLoopReviewHeard()

    @Serializable
    @SerialName("reworked")
    data object Reworked : PlanLoopReviewHeard()

    @Serializable
    @SerialName("reworkFailed")
    data object ReworkFailed : PlanLoopReviewHeard()
}

@Serializable
private enum class PlanLoopEnding {
    @SerialName("approved") Approved,
    @SerialName("notApproved") NotApproved,
    @SerialName("skipped") Skipped,
    @SerialName("unreachable") Unreachable,
    @SerialName("notReworked") NotReworked,
}

@Serializable
private sealed class PlanLoopReviewEffect {
    @Serializable
    @SerialName("record")
    data object Record : PlanLoopReviewEffect()

    @Serializable
    @SerialName("reject")
    data class Reject(val reasons: String) : PlanLoopReviewEffect()

    @Serializable
    @SerialName("checklist")
    data object Checklist : PlanLoopReviewEffect()

    @Serializable
    @SerialName("check")
    data class Check(val round: Int, val maxRounds: Int) : PlanLoopReviewEffect()

    @Serializable
    @SerialName("gate")
    data class Gate(val callsSoFar: Int) : PlanLoopReviewEffect()

    @Serializable
    @SerialName("review")
    data object Review : PlanLoopReviewEffect()

    @Serializable
    @SerialName("rework")
    data class Rework(val round: Int) : PlanLoopReviewEffect()

    @Serializable
    @SerialName("end")
    data class End(val how: PlanLoopEnding, val calls: Int) : PlanLoopReviewEffect()
}

@Serializable
private data class PlanLoopReviewAsk(val state: PlanLoopReview?, val heard: PlanLoopReviewHeard)

@Serializable
private data class PlanLoopReviewStep(val state: PlanLoopReview, val effects: List<PlanLoopReviewEffect>)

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

package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.providers.ModelPriceTable
import com.hereliesaz.geministrator.workflow.HourlySpend
import com.hereliesaz.geministrator.workflow.SpendCaps
import kotlinx.serialization.Serializable

/** What a model's price is known to be. Free (a keyless Source or on-device), Priced (the price table has it), or Unknown. */
enum class PriceStatus { Free, Priced, Unknown }

@Serializable
private data class PlanningNumbers(
    val rounds: Int, val roundsOwnKey: Int, val maxCalls: Int, val maxInputTokens: Int, val maxOutputTokens: Int,
    val queenInputTokens: Int, val queenOutputTokens: Int, val queenCallsPerRun: Int, val queenCallSpacingMillis: Long,
    val hourlyShare: Double,
)

/**
 * What planning and her own model calls may use. Planning is the planner's call and the reviewer's calls; her own are
 * rulings, checkpoints and wording. The numbers are tuned in one place, with the rules that hold them (aive-queen).
 */
object PlanningLimits {
    private val numbers by lazy { askQueenRules<List<String>, PlanningNumbers>("planning.limits", emptyList()) }

    /** Reviews of one plan on a keyless Source. */
    val ROUNDS: Int get() = numbers.rounds

    /** Reviews of one plan on a Source the keeper pays for with their own key. */
    val ROUNDS_OWN_KEY: Int get() = numbers.roundsOwnKey

    /** Model calls for planning one swarm, hard: a plan, a review, and at most one rework and one re-review. */
    val MAX_CALLS: Int get() = numbers.maxCalls

    /** What one planning call may be sent and may answer, in tokens. */
    val MAX_INPUT_TOKENS: Int get() = numbers.maxInputTokens
    val MAX_OUTPUT_TOKENS: Int get() = numbers.maxOutputTokens

    /** What one of her own calls may be sent and may answer, in tokens. */
    val QUEEN_INPUT_TOKENS: Int get() = numbers.queenInputTokens
    val QUEEN_OUTPUT_TOKENS: Int get() = numbers.queenOutputTokens

    /** How many calls of her own (checkpoints and wording; rulings are counted apart) one run may cost, and how far apart. */
    val QUEEN_CALLS_PER_RUN: Int get() = numbers.queenCallsPerRun
    val QUEEN_CALL_SPACING_MILLIS: Long get() = numbers.queenCallSpacingMillis

    /** Her calls stay under this share of the keeper's hourly spend cap. */
    val HOURLY_SHARE: Double get() = numbers.hourlyShare

    fun rounds(ownKey: Boolean): Int = askQueenRules("planning.rounds", ownKey)
}

/** Which planning creature is asking. The planner's call is needed for any plan; the reviewer's can be done by code alone. */
enum class PlanningCaller { Planner, Reviewer }

/** Why a call was not made. Closed: the keeper's words for each live in the queen's strings, never in run text. */
enum class GateReason { UnpricedUnderCap, OverHourlyCap, NoRoom, CallLimit, UnpricedUsage }

/** What the gate says. Fail closed: anything it cannot see is not allowed. */
sealed interface CallDecision {
    data object Allow : CallDecision

    /** The reviewer is skipped; the checklist the code can tick is the whole review. */
    data class ChecklistOnly(val reason: GateReason) : CallDecision

    /** No call: there is no plan rather than an unpriced spend the keeper's cap cannot see. */
    data class Refuse(val reason: GateReason) : CallDecision
}

/** What a call would cost, the keeper's caps and what this hour has cost already. */
@Serializable
private data class GateMoney(
    val price: PriceStatus,
    val estimateUsd: Double?,
    val runCostCapUsd: Double?,
    val hourlySpendCapUsd: Double?,
    val knownUsd: Double,
    val unpricedUsage: Boolean,
)

private fun gateMoney(price: PriceStatus, estimateUsd: Double?, caps: SpendCaps, hourly: HourlySpend) =
    GateMoney(price, estimateUsd, caps.runCostCapUsd, caps.hourlySpendCapUsd, hourly.knownUsd, hourly.unpricedUsage)

@Serializable
private data class GatePlanningAsk(val caller: PlanningCaller, val money: GateMoney, val callsSoFar: Int, val pacerRoom: Boolean)

@Serializable
private data class GateDeliberationAsk(val money: GateMoney, val pacerRoom: Boolean)

@Serializable
private data class GateAnswer(val reason: GateReason?, val checklistOnly: Boolean) {
    fun decision(): CallDecision = when {
        reason == null -> CallDecision.Allow
        checklistOnly -> CallDecision.ChecklistOnly(reason)
        else -> CallDecision.Refuse(reason)
    }
}

/**
 * Whether a planning call may be made now (pure; fail closed). [estimateUsd] is the call's priced estimate, null when the
 * price is unknown. With any dollar cap set the model must be priced, there must be no unpriced use this hour, and the known
 * hourly spend plus this call stays under half the hourly cap. A reviewer with no room on a Source's request limit, or past
 * the call limit, is skipped (checklist only) instead of blocking the plan; a planner past the limit is refused.
 */
fun planningMayCall(
    caller: PlanningCaller,
    price: PriceStatus,
    estimateUsd: Double?,
    caps: SpendCaps,
    hourly: HourlySpend,
    callsSoFar: Int,
    pacerRoom: Boolean,
): CallDecision = askQueenRules<GatePlanningAsk, GateAnswer>(
    "planning.mayCall",
    GatePlanningAsk(caller, gateMoney(price, estimateUsd, caps, hourly), callsSoFar, pacerRoom),
).decision()

/** Advisory dialogue has no call-count quota. Each actual call still requires money and Source room. */
internal fun deliberationMayCall(
    price: PriceStatus, estimateUsd: Double?, caps: SpendCaps, hourly: HourlySpend, pacerRoom: Boolean,
): CallDecision = askQueenRules<GateDeliberationAsk, GateAnswer>(
    "planning.deliberationMayCall",
    GateDeliberationAsk(gateMoney(price, estimateUsd, caps, hourly), pacerRoom),
).decision()

/** What her own call is for. A ruling settles something that cannot wait; the rest are optional and yield to the keeper's caps. */
enum class QueenCallKind { Ruling, Checkpoint }

@Serializable
private data class GateQueenAsk(
    val kind: QueenCallKind,
    val level: QueenLevel,
    val money: GateMoney,
    val checkpointCalls: Int,
    val lastCheckpointAtEpochMillis: Long?,
    val now: Long,
    val frozenOrStopped: Boolean,
    val objectiveOutside: Boolean,
    val creatureWaiting: Boolean,
)

/**
 * Whether one of her own model calls may be made now (pure; fail closed). Quiet makes rulings only. A checkpoint needs
 * Helpful, a run that is neither frozen nor stopped, the objective the keeper's own (outside content is never sent to her
 * wording), the per-run count and spacing, and no Source creature waiting for room ([creatureWaiting]). Every call needs a
 * known price under any dollar cap and half the hourly cap left, as planning does.
 */
fun queenMayCall(
    kind: QueenCallKind,
    level: QueenLevel,
    price: PriceStatus,
    estimateUsd: Double?,
    caps: SpendCaps,
    hourly: HourlySpend,
    checkpointCalls: Int,
    lastCheckpointAtEpochMillis: Long?,
    now: Long,
    frozenOrStopped: Boolean,
    objectiveOutside: Boolean,
    creatureWaiting: Boolean,
): Boolean = askQueenRules(
    "planning.queenMayCall",
    GateQueenAsk(
        kind, level, gateMoney(price, estimateUsd, caps, hourly), checkpointCalls, lastCheckpointAtEpochMillis, now,
        frozenOrStopped, objectiveOutside, creatureWaiting,
    ),
)

/** What the queen needs to know about one linked Source to order them (a pin is the keeper's, and is handled before this). */
@Serializable
data class SourceTraits(val id: String, val keyed: Boolean, val priced: Boolean, val healthy: Boolean)

@Serializable
private data class GateSourceOrderAsk(val pin: String?, val linked: List<SourceTraits>)

/**
 * The order her own calls try Sources in. A keeper's pin is the only one tried (a pinned Source never switches
 * silently). Otherwise a Source with the keeper's own key and a known price first, then any keyed one, then a healthy
 * keyless one; an unhealthy Source is last. Ties keep the order given. Empty means she has no model.
 */
fun queenSourceOrder(pin: String?, linked: List<SourceTraits>): List<String> =
    askQueenRules("planning.sourceOrder", GateSourceOrderAsk(pin, linked))

@Serializable
private data class GateReviewerOrderAsk(val plannerSource: String?, val reviewerPin: String?, val linked: List<String>)

/**
 * The order the reviewer tries Sources in: a pin alone, else every linked Source other than the planner's first (a second
 * opinion from another Source is truer), then the planner's own Source as the last resort, which the keeper is told of.
 */
fun reviewerSourceOrder(plannerSource: String?, reviewerPin: String?, linked: List<String>): List<String> =
    askQueenRules("planning.reviewerOrder", GateReviewerOrderAsk(plannerSource, reviewerPin, linked))

// --- The real price of a call, and whether a creature waits for room. Kept apart, appended. ---

/** One Source a call may be sent to: its id, its model, and whether its usage is billed per token (a keyless endpoint is not). */
data class ModelUse(val sourceId: String, val modelId: String?, val billsPerToken: Boolean)

/** The price status of the Sources a call may try, and the dearest estimate among them (null when Unknown, 0 when Free). */
@Serializable
data class PriceRead(val status: PriceStatus, val estimateUsd: Double?)

/** One Source's part of a price question: whether it bills, and what the call costs there, null with no listed price. */
@Serializable
private data class GateCallPrice(val billsPerToken: Boolean, val costUsd: Double?)

/**
 * What a call costs, read from the price table (pure; fail closed). Free only when no Source it may try bills per token;
 * Unknown when there is none listed, or when any Source that bills has no price (never free); otherwise Priced, with the
 * dearest estimate among the Sources for [inputTokens] in and [outputTokens] out, since the call may move to any of them.
 */
fun priceRead(uses: List<ModelUse>, table: ModelPriceTable, inputTokens: Long, outputTokens: Long): PriceRead =
    askQueenRules(
        "planning.priceRead",
        uses.map { use ->
            val price = if (use.billsPerToken) table.priceFor(use.sourceId, use.modelId) else null
            GateCallPrice(use.billsPerToken, price?.costUsd(inputTokens, outputTokens))
        },
    )

@Serializable
private data class GateWaitingStep(val status: String, val provider: String?)

@Serializable
private data class GateWaitingAsk(val steps: List<GateWaitingStep>, val noRoom: List<String>)

/**
 * Whether a creature of [run] is waiting for room on a Source: some step is ready (or being retried) to start, and either
 * it has no Source yet or its Source is one of [noRoom], the keyless Sources at their stated request limit now.
 */
fun creatureWaitingForRoom(run: WorkflowRun, noRoom: Set<String>): Boolean = askQueenRules(
    "planning.creatureWaiting",
    GateWaitingAsk(run.taskRuns.values.map { GateWaitingStep(it.status.name, it.assignedProviderId?.value) }, noRoom.toList()),
)

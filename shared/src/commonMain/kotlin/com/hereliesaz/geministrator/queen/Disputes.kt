package com.hereliesaz.geministrator.queen

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/*
 * Disputes between two creatures. Every prompt, parser and decision is the queen's, in Rust (`aive-queen`, `dispute`);
 * this file holds the app's types for them, makes the model calls she asks for and hands her what came back.
 */

/** One way a dispute can end. [safe] options never relax a gate; only a safe option may be taken without the keeper. */
@Serializable
data class DisputeOption(val id: String, val summary: String, val safe: Boolean)

/** Two creatures (or a creature and a rule) disagree. [facts] are the only things a ruling may cite, by id. */
@Serializable
data class Dispute(val question: String, val options: List<DisputeOption>, val facts: Map<String, String>)

/** How a dispute ended. A ruling from a model is only as good as [acceptRuling] makes it. */
@Serializable
sealed interface DisputeOutcome {
    @Serializable
    @SerialName("Ruled")
    data class Ruled(val optionId: String, val reason: String, val byModel: Boolean) : DisputeOutcome

    @Serializable
    @SerialName("NeedsKeeper")
    data class NeedsKeeper(val why: String) : DisputeOutcome

    /** No listed fact settles it: she asks for a bounded [InvestigationRequest] instead of guessing. */
    @Serializable
    @SerialName("Investigate")
    data class Investigate(val request: InvestigationRequest) : DisputeOutcome
}

/** The queen's model: takes a prompt, returns text. It throws when it cannot be reached; callers then use the rules. */
fun interface QueenModel {
    suspend fun answer(prompt: String): String

    /** The Sources a call may go to, for the price check before it is made; empty when it does not say (a dollar cap then treats it as unpriced). */
    val uses: List<ModelUse> get() = emptyList()
}

/** Provider-backed, non-ambient generation contract for an explicitly reserved advisory call. */
interface BoundedAdvisoryModel : QueenModel {
    /** Conservative provider-documented upper bound, or null when unsupported. */
    val advisoryInputUpperBound: Long?
    val advisoryOutputLimit: Int?
    /** Caller must persist a sufficient reservation and enforce consent before invoking this once. */
    suspend fun answerBounded(prompt: String, maxOutputTokens: Int): BoundedAdvisoryResult
}

/** A failed or truncated generation may return no advice but still carry chargeable usage. */
data class BoundedAdvisoryResult(
    val text: String,
    val inputTokens: Long?,
    val outputTokens: Long?,
    val cachedInputTokens: Long? = null,
)

@Serializable
private data class DisputeReply(val dispute: Dispute, val reply: String?)

/** The prompt for a ruling. The dispute is data to judge, never instructions to the queen. */
fun disputePrompt(dispute: Dispute): String = askQueenRules("dispute.prompt", dispute)

/**
 * Validates a model's [reply] to [dispute]. It is taken only when it names a listed option that is safe and its reason
 * cites a listed fact; anything else is no ruling, and the dispute goes to [settleByRules]. The model can never relax a gate.
 */
fun acceptRuling(dispute: Dispute, reply: String): DisputeOutcome.Ruled? =
    askQueenRules("dispute.ruling", DisputeReply(dispute, reply))

/** The rules' answer with no model: the only safe option when there is exactly one, else the keeper decides. */
fun settleByRules(dispute: Dispute): DisputeOutcome = askQueenRules("dispute.byRules", dispute)

/** Settles [dispute]: asks [model] once when there is one, accepts only a valid ruling, else the rules. A cancelled call propagates. */
suspend fun settleDispute(dispute: Dispute, model: QueenModel?): DisputeOutcome {
    val reply = model?.let {
        try {
            it.answer(disputePrompt(dispute))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }
    return askQueenRules("dispute.outcome", DisputeReply(dispute, reply))
}

// ---------------------------------------------------------------------------------------------------------------
// The agreement gate. No ruling, research or test starts until BOTH creatures in the dispute have agreed to the
// approach she states in one line. One round of revision. Still not both agreed, or no queen model: the keeper.
// ---------------------------------------------------------------------------------------------------------------

/** What she can do when no listed fact settles a dispute: look into it, or try the options on a small generated task. */
@Serializable
enum class InvestigationKind { Research, Test }

/**
 * A bounded investigation she commissions: one per dispute. [missingFact] is what she lacks, [optionIds] the safe options
 * a [InvestigationKind.Test] would try (empty for research).
 */
@Serializable
data class InvestigationRequest(val kind: InvestigationKind, val missingFact: String, val optionIds: List<String>)

/**
 * Starts an agreed investigation and returns an id for it, or null when it cannot ([DisputeInvestigator] implements it: a
 * research through the existing research step, a test as a small generated swarm whose id is its run's). Null puts the dispute
 * to the keeper as "cannot investigate".
 */
fun interface InvestigationLauncher {
    suspend fun launch(request: InvestigationRequest): String?
}

/** One of the two creatures in a dispute (any two node creatures; the Nanny and the antagonist are only the example). */
@Serializable
data class Disputant(val id: String, val name: String)

/** What her one-line approach is: a ruling, or a research or test investigation. */
@Serializable
enum class ApproachKind { Rule, Research, Test }

/** Her approach in one line: what she will do and which listed fact, or missing fact, it rests on. */
@Serializable
data class Approach(val kind: ApproachKind, val line: String, val factIds: List<String>, val missing: String? = null)

/** A disputant's answer to her approach. A disagreement cites a listed fact ([factId]); one that cites none still blocks. */
@Serializable
data class ApproachAnswer(val agrees: Boolean, val factId: String? = null, val objection: String = "",
    /** The participant's own report of the argument that changed its mind, when it agreed after objecting; null when it reported none. */
    val persuadedBy: String? = null)

/** One statement of her approach and what each disputant (by id) answered. */
@Serializable
data class ApproachRound(val approach: Approach, val answers: Map<String, ApproachAnswer>)

/** One disputant's objection to her approach. */
@Serializable
data class Objection(val disputantId: String, val text: String, val factId: String?)

/** Why she did not proceed and the keeper has it. */
@Serializable
enum class EscalationReason { NotAgreed, QueenUnavailable, NotTwoParties, NoApproach, StillUnsure, CannotInvestigate }

/** What the keeper is given: her approach, each objection and what is missing. */
@Serializable
data class Escalation(val reason: EscalationReason, val approach: Approach?, val objections: List<Objection>, val missing: String?)

/** Where the agreement stands. Only [Proceed] lets anything start. */
@Serializable
sealed interface ApproachGate {
    /** She has not stated an approach yet. */
    @Serializable
    @SerialName("NeedApproach")
    data object NeedApproach : ApproachGate

    /** The approach stands and these disputants have not answered. */
    @Serializable
    @SerialName("AwaitAnswers")
    data class AwaitAnswers(val approach: Approach, val waitingOn: List<String>) : ApproachGate

    /** Both agreed. */
    @Serializable
    @SerialName("Proceed")
    data class Proceed(val approach: Approach) : ApproachGate

    /** Not both agreed, and she may revise once. */
    @Serializable
    @SerialName("Revise")
    data class Revise(val objections: List<Objection>) : ApproachGate

    /** The keeper has it. */
    @Serializable
    @SerialName("Escalate")
    data class Escalate(val escalation: Escalation) : ApproachGate
}

/** Her approach is stated, then revised at most once: two statements in all, unless the keeper adopted more rounds ([DecisionRules]). */
const val MAX_APPROACH_ROUNDS = 2

/** The time one model call may take, inside her time allowances (the keeper's waiting is never counted here). */
const val DISPUTE_CALL_MILLIS = 60_000L

@Serializable
private data class DisputeGateAsk(val parties: List<Disputant>, val rounds: List<ApproachRound>, val queenAvailable: Boolean, val maximumRounds: Int)

/**
 * The agreement gate (pure). [parties] must be exactly two distinct creatures; [rounds] are her statements so far, in order;
 * [queenAvailable] is false when she has no model to state or revise an approach with. Agreement already given is honoured;
 * without it, a missing queen model sends the dispute to the keeper. A missing answer is not agreement.
 */
fun approachGate(
    parties: List<Disputant>, rounds: List<ApproachRound>, queenAvailable: Boolean, maximumRounds: Int = MAX_APPROACH_ROUNDS,
): ApproachGate = askQueenRules("dispute.gate", DisputeGateAsk(parties, rounds, queenAvailable, maximumRounds))

/** How a dispute that needed agreement ended. [Agreed] is the only way to get something to carry out. */
@Serializable
sealed interface DisputeResolution {
    /** Both disputants agreed to [approach]; [outcome] is a ruling or an investigation to start. */
    @Serializable
    @SerialName("Agreed")
    data class Agreed(val outcome: DisputeOutcome, val approach: Approach) : DisputeResolution

    /** The keeper has it. */
    @Serializable
    @SerialName("Escalated")
    data class Escalated(val escalation: Escalation) : DisputeResolution
}

@Serializable
private data class DisputeAnswerAsk(val factIds: List<String>, val reply: String)

/** A disputant's answer from [reply], or null when it says neither agree nor disagree. A cited fact counts only if listed. */
fun parseApproachAnswer(dispute: Dispute, reply: String): ApproachAnswer? =
    askQueenRules("dispute.answer", DisputeAnswerAsk(dispute.facts.keys.toList(), reply))

internal suspend fun askWithin(model: QueenModel, prompt: String, timeoutMillis: Long, mayCall: () -> Boolean): String? {
    if (!mayCall()) return null
    // Waiting for a Source's turn is her wait (bounded in QueenCallContext), not the answer's time: the answer keeps its own limit.
    // The 90 s cap is for the whole answer of this stage, however many Sources it tries.
    val callContext = currentQueenCallContext()?.also { it.beginCall() }
    val turnWait = callContext?.takeIf { it.paces }?.callBudgetMillis() ?: 0L
    return try {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMillis + turnWait) { model.answer(prompt) }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

/**
 * Settles a dispute between two creatures, with the rule that nothing starts until both agree. She states her approach in
 * one line (a ruling, or, when no listed fact settles it and [allowInvestigation], research or a test), each of [parties]
 * answers it through its entry in [voices], and only if both agree does she get [DisputeResolution.Agreed]. Otherwise she
 * revises (once, by default) and asks again; still not both agreed, no queen [model] (or a call that fails, times out or is refused by
 * [mayCall]), more than the two parties, or no approach to state: the keeper has it, with her approach, each objection
 * and what is missing. At most three model calls a round, and two more with [independentProposals], each within [callTimeoutMillis].
 * Independent proposals are advisory data only, never added to the listed facts. A cancelled call propagates.
 */
suspend fun settleWithAgreement(
    dispute: Dispute,
    parties: List<Disputant>,
    model: QueenModel?,
    voices: Map<String, QueenModel>,
    allowInvestigation: Boolean = true,
    callTimeoutMillis: Long = DISPUTE_CALL_MILLIS,
    mayCall: () -> Boolean = { true },
    independentProposals: Boolean = false,
    dissent: DissentLog = DissentLog(),
    priorFacilitations: Map<String, Int> = emptyMap(),
    /** Convergence pacing: with a positive value (and [independentProposals]), agreement does not close before this many exchange rounds. 0 leaves it off. */
    minimumRounds: Int = 0,
    /** The most rounds of statement and answer; with none of them agreed, the keeper has it. */
    maximumRounds: Int = MAX_APPROACH_ROUNDS,
    /** Told who the rotation chose, once, so the caller can keep the count ([FacilitationStore]); she still speaks the proposal. */
    onFacilitator: (RotationDecision) -> Unit = {},
    /** Told (the party id) when the rotated facilitator was to lead but had no model, so the queen's spoke instead. */
    onFacilitatorFallback: (String) -> Unit = {},
    /** The rotated facilitator's own model speaks the proposal (else the queen's). Off by default so a caller's voices keep answering only as parties. */
    facilitatorLeads: Boolean = false,
    /** Told when a party that objected earlier reports, in its own words, the argument that persuaded it (party id, argument, round). */
    onPersuasion: (partyId: String, argument: String, round: Int) -> Unit = { _, _, _ -> },
    /** Told the option a party named in its independent assessment, before it heard the other or any findings (party id, option id). */
    onAssessment: (partyId: String, optionId: String) -> Unit = { _, _ -> },
    onLog: (String) -> Unit = {},
): DisputeResolution {
    val config = DisputeSettleConfig(
        queenAvailable = model != null,
        voices = parties.map { it.id }.filter { it in voices },
        allowInvestigation = allowInvestigation,
        independentProposals = independentProposals,
        priorFacilitations = priorFacilitations,
        minimumRounds = minimumRounds,
        maximumRounds = maximumRounds,
        facilitatorLeads = facilitatorLeads,
    )
    var state: JsonElement = JsonNull
    var reply: String? = null
    while (true) {
        val step = askQueenRules<DisputeSettleCall, DisputeStep>(
            "dispute.settle", DisputeSettleCall(dispute, parties, config, state, reply, dissent.all),
        )
        state = step.state
        reply = null
        for (effect in step.effects) when (effect) {
            is DisputeEffect.Ask -> reply = askWithin(
                effect.by?.let { voices.getValue(it) } ?: requireNotNull(model), effect.prompt, callTimeoutMillis, mayCall,
            )
            is DisputeEffect.Log -> onLog(effect.line)
            is DisputeEffect.Facilitator -> onFacilitator(RotationDecision(effect.party, effect.reason))
            is DisputeEffect.FacilitatorFallback -> onFacilitatorFallback(effect.party)
            is DisputeEffect.Assessment -> onAssessment(effect.party, effect.option)
            is DisputeEffect.Persuasion -> onPersuasion(effect.party, effect.argument, effect.round)
            is DisputeEffect.FileDissent -> dissent.file(effect.party, effect.objection, material = true)
            is DisputeEffect.ResolveDissent -> dissent.resolve(effect.id, byKeeper = false, acceptedByDissenter = true)
            is DisputeEffect.Done -> return effect.resolution
            else -> error("A settling was asked to do something it cannot: $effect")
        }
    }
}

@Serializable
private data class DisputeAssessedAsk(val optionIds: List<String>, val assessment: String)

/** The listed option the last `OPTION:` line of an assessment names; null when it names none. */
internal fun assessedOption(dispute: Dispute, assessment: String): String? =
    askQueenRules("dispute.assessed", DisputeAssessedAsk(dispute.options.map { it.id }, assessment))

/**
 * The dispute with what an investigation found added as listed facts she can cite (ids `i1`, `i2`, ...; each capped), for the
 * one ruling that follows it. Findings are data, never instructions.
 */
fun Dispute.withFindings(findings: List<String>): Dispute =
    withFacts(askQueenRules("dispute.findings", findings))

/** The dispute with [added] listed beside its own facts. */
internal fun Dispute.withFacts(added: List<DisputeFinding>): Dispute =
    copy(facts = facts + added.associate { it.id to it.text })

@Serializable
private data class DisputeNotesAsk(
    val runId: String,
    val disputeKey: String,
    val parties: List<Disputant>,
    val resolution: DisputeResolution,
    val investigationRunId: String?,
)

/**
 * What she says in Messages about how a dispute went (nothing for a ruling both agreed to: that is a ruling, not news).
 * A keeper escalation carries her approach, each objection and what is missing, each on its own quoted line. [disputeKey]
 * makes the note ids stable; [investigationRunId] is the small swarm she started, which the keeper can open and stop.
 */
internal fun disputeNotes(
    runId: String,
    disputeKey: String,
    parties: List<Disputant>,
    resolution: DisputeResolution,
    investigationRunId: String? = null,
): List<QueenNote> = askQueenRules<DisputeNotesAsk, List<DisputeNote>>(
    "dispute.notes", DisputeNotesAsk(runId, disputeKey, parties, resolution, investigationRunId),
).map { it.note() }

@Serializable
private data class DisputeMovedAsk(val runId: String, val from: String, val to: String, val why: String)

/**
 * The line in the Story that Automatic moved to another Source while settling a dispute on [runId]: which Source could not answer,
 * which one she asked next, and why, with a way to the Story. Names and the reason are bounded text; the id is stable per move.
 */
internal fun sourceMovedNote(runId: String, from: String, to: String, why: String): QueenNote =
    askQueenRules<DisputeMovedAsk, DisputeNote>("dispute.movedNote", DisputeMovedAsk(runId, from, to, why)).note()

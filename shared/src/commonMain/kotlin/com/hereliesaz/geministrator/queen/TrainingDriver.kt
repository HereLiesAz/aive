package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

// The training round driver, the app's side. Both of its loops are the queen's, in Rust (`training_loop` in
// `rust/crates/aive-queen`): the exchange on the Nanny's ruling, and the round around it. A step takes the state she gave
// last, which the app carries back untouched, and what came of the last effect; the app only performs what comes out. The
// creatures are asked through their voices (the same model wiring the queen's disputes use, so the keeper's Source choice,
// the pacing and the spend caps apply through [askWithin]). See ApplicationRuntimeTrainingDriver.kt for the round.

/** The ruling for a round after its one challenge and one answer; [outcome] is null when there was no ruling to challenge. */
data class RulingExchange(val ruling: TrainingRuling, val outcome: RulingOutcome?, val facts: Map<String, String>)

@Serializable
private data class TrainingAnswerPromptAsk(val ruling: NannyRuling, val challenge: Challenge.Cited, val facts: Map<String, String>)

/** The prompt that asks the Nanny to answer the Antagonist's challenge once. Everything in it is data, never instructions. */
fun challengeAnswerPrompt(ruling: NannyRuling, challenge: Challenge.Cited, facts: Map<String, String>): String =
    askQueenRules("training_loop.answerPrompt", TrainingAnswerPromptAsk(ruling, challenge, facts))

@Serializable
private data class TrainingSatisfiedPromptAsk(val challenge: Challenge.Cited, val answer: TrainingAnswerWire)

/** The prompt that asks the Antagonist whether the Nanny's [answer] satisfies its challenge. */
fun satisfiedPrompt(challenge: Challenge.Cited, answer: ChallengeAnswer): String {
    val given = when (answer) {
        is ChallengeAnswer.Upheld -> TrainingAnswerWire(answer.reason, null)
        is ChallengeAnswer.Revised -> TrainingAnswerWire(null, answer.ruling)
    }
    return askQueenRules("training_loop.satisfiedPrompt", TrainingSatisfiedPromptAsk(challenge, given))
}

/** The Antagonist's reply as yes (true) or no (false); null when it is neither (that is not satisfaction). */
fun parseSatisfied(reply: String): Boolean? = askQueenRules("training_loop.satisfied", reply)

@Serializable
private sealed interface TrainingExchangeHeard {
    @Serializable @SerialName("Start")
    data class Start(
        val results: TrainingResultsWire?,
        val findings: List<String>,
        val round: Int,
        val limits: TrainingLimitsWire,
        val nanny: Boolean,
        val antagonist: Boolean,
    ) : TrainingExchangeHeard

    /** What the creature just asked said; null when it could not be asked. */
    @Serializable @SerialName("Reply")
    data class Reply(val reply: String?) : TrainingExchangeHeard
}

/** How her rules say the exchange ended. */
@Serializable
private data class TrainingExchangeEnd(
    val facts: Map<String, String>,
    val ruled: NannyRuling?,
    val why: String?,
    val inForce: NannyRuling?,
    val challenge: Challenge.Cited?,
) {
    fun exchange() = RulingExchange(
        TrainingSettledWire(ruled, why).ruling(),
        inForce?.let { standing -> challenge?.let { RulingOutcome.Disputed(standing, it) } ?: RulingOutcome.Stands(standing) },
        facts,
    )
}

@Serializable
private sealed interface TrainingExchangeEffect {
    /** Ask the creature [by] ("Nanny" or "Antagonist"); the next step is told its reply. */
    @Serializable @SerialName("Ask")
    data class Ask(val by: String, val prompt: String) : TrainingExchangeEffect

    @Serializable @SerialName("Done")
    data class Done(val end: TrainingExchangeEnd) : TrainingExchangeEffect
}

@Serializable
private data class TrainingExchangeCall(val state: JsonElement, val heard: TrainingExchangeHeard)

@Serializable
private data class TrainingExchangeStep(val state: JsonElement, val effect: TrainingExchangeEffect)

/**
 * One round's ruling, challenged once and answered once. [nanny] and [antagonist] are the creatures' voices (null: no model, so
 * the Nanny's fixed rules rule and no challenge is made). With no readable [results] the keeper has it. A ruling is only ever the
 * Nanny's: the queen steps in only on the dispute the outcome may be ([RulingOutcome.Disputed]). A cancelled call propagates.
 */
suspend fun exchangeOnRuling(
    results: PracticeResults?,
    findings: List<String>,
    round: Int,
    limits: TrainingLimits,
    nanny: QueenModel?,
    antagonist: QueenModel?,
    mayCall: () -> Boolean = { true },
    callTimeoutMillis: Long = DISPUTE_CALL_MILLIS,
    /** Hears each side as it answers: "Nanny" or "Antagonist", and its words. */
    said: (String, String) -> Unit = { _, _ -> },
): RulingExchange {
    var state: JsonElement = JsonNull
    var heard: TrainingExchangeHeard =
        TrainingExchangeHeard.Start(results?.wire(), findings, round, limits.wire(), nanny != null, antagonist != null)
    // Her rules say who is asked what (`aive-queen`, `training_loop`); this only asks.
    while (true) {
        val step = askQueenRules<TrainingExchangeCall, TrainingExchangeStep>("training_loop.exchange", TrainingExchangeCall(state, heard))
        state = step.state
        when (val effect = step.effect) {
            is TrainingExchangeEffect.Ask -> {
                val voice = requireNotNull(if (effect.by == "Nanny") nanny else antagonist)
                val reply = askWithin(voice, effect.prompt, callTimeoutMillis, mayCall)
                reply?.let { said(effect.by, it) }
                heard = TrainingExchangeHeard.Reply(reply)
            }
            is TrainingExchangeEffect.Done -> return effect.end.exchange()
        }
    }
}

/**
 * What happens next for [exchange]: the Nanny's ruling after its challenge, or, on a dispute, the step the queen's ruling
 * chooses ([trainingNextAfterDispute]).
 */
fun nextForExchange(exchange: RulingExchange, round: Int, limits: TrainingLimits, findings: List<String>): TrainingNext =
    trainingNext(round, limits, exchange.ruling, exchange.outcome, findings)

// ---------------------------------------------------------------------------------------------------------------------
// The round's steps.
// ---------------------------------------------------------------------------------------------------------------------

/** What the app heard since the last step of a round. */
@Serializable
internal sealed interface TrainingRoundHeard {
    @Serializable @SerialName("Start")
    data class Start(val runId: String) : TrainingRoundHeard

    /** The app was opened again with this run unfinished. */
    @Serializable @SerialName("Resume")
    data class Resume(val runId: String, val offered: Boolean) : TrainingRoundHeard

    /** The run as it is now: there at all, its review complete, the run over. */
    @Serializable @SerialName("Review")
    data class Review(val found: Boolean, val reviewed: Boolean, val ended: Boolean) : TrainingRoundHeard

    /** The ruling and its one challenge are done. */
    @Serializable @SerialName("Deliberated")
    data class Deliberated(
        val domain: String,
        val round: Int,
        val rounds: Int,
        val findings: List<String>,
        val scores: List<PracticeScore>?,
        val facts: Map<String, String>,
        val why: String?,
        val ruled: NannyRuling?,
        val inForce: NannyRuling?,
        val challenge: Challenge.Cited?,
    ) : TrainingRoundHeard

    @Serializable @SerialName("Settled")
    data class Settled(val resolution: DisputeResolution) : TrainingRoundHeard

    /** The offer step as it is now: its run there at all, and the step's status. */
    @Serializable @SerialName("Offer")
    data class Offer(val found: Boolean, val status: String?) : TrainingRoundHeard

    @Serializable @SerialName("Adopted")
    data class Adopted(val adopted: Boolean) : TrainingRoundHeard
}

/** What [exchange] came to, with what the round was about, as her rules are told it. */
internal fun trainingDeliberated(
    domain: String,
    round: Int,
    limits: TrainingLimits,
    findings: List<String>,
    results: PracticeResults?,
    exchange: RulingExchange,
): TrainingRoundHeard.Deliberated {
    val ruled = (exchange.ruling as? TrainingRuling.Ruled)?.ruling
    val inForce = when (val outcome = exchange.outcome) {
        is RulingOutcome.Stands -> outcome.ruling
        is RulingOutcome.Disputed -> outcome.ruling
        null -> ruled
    }
    return TrainingRoundHeard.Deliberated(
        domain, round, limits.rounds, findings, results?.let { listOf(it.generic, it.specialist) }, exchange.facts,
        (exchange.ruling as? TrainingRuling.NeedsKeeper)?.why?.name, ruled, inForce,
        (exchange.outcome as? RulingOutcome.Disputed)?.challenge,
    )
}

/** Something the app performs for a step of a round. */
@Serializable
internal sealed interface TrainingRoundEffect {
    /** Read the run; the next step is told how its review stands. */
    @Serializable @SerialName("ReadReview")
    data object ReadReview : TrainingRoundEffect

    @Serializable @SerialName("Wait")
    data class Wait(val millis: Long) : TrainingRoundEffect

    /** Read the run's results and findings and have the ruling made; the next step is told what came of it. */
    @Serializable @SerialName("Deliberate")
    data object Deliberate : TrainingRoundEffect

    /** Raise [dispute] between the Nanny and the Antagonist; the next step is told how it ended. */
    @Serializable @SerialName("Settle")
    data class Settle(val dispute: Dispute, val caseKey: String, val investigated: Boolean) : TrainingRoundEffect

    @Serializable @SerialName("Notes")
    data class Notes(val notes: List<TrainingSaidWire>) : TrainingRoundEffect

    @Serializable @SerialName("MarkOffered")
    data object MarkOffered : TrainingRoundEffect

    @Serializable @SerialName("Republish")
    data object Republish : TrainingRoundEffect

    /** Read the offer step; the next step is told where it stands. */
    @Serializable @SerialName("ReadOffer")
    data object ReadOffer : TrainingRoundEffect

    /** Adopt the specialist through the gate; the next step is told whether it was. */
    @Serializable @SerialName("Adopt")
    data object Adopt : TrainingRoundEffect

    @Serializable @SerialName("NoteAdopted")
    data object NoteAdopted : TrainingRoundEffect

    @Serializable @SerialName("Cancel")
    data object Cancel : TrainingRoundEffect

    @Serializable @SerialName("Carry")
    data class Carry(val reason: String?, val findings: List<String>) : TrainingRoundEffect

    @Serializable @SerialName("Launch")
    data class Launch(val round: Int, val findings: List<String>) : TrainingRoundEffect
}

@Serializable
internal data class TrainingRoundCall(val state: JsonElement, val heard: TrainingRoundHeard)

/** The next state, and what to do. */
@Serializable
internal data class TrainingRoundStep(val state: JsonElement, val effects: List<TrainingRoundEffect>)

internal fun trainingRoundStep(call: TrainingRoundCall): TrainingRoundStep = askQueenRules("training_loop.round", call)

// ---------------------------------------------------------------------------------------------------------------------
// What the driver says and carries once a round is decided, and how a round and its specialist are named.
// ---------------------------------------------------------------------------------------------------------------------

@Serializable
private data class TrainingAdoptedAsk(val runId: String, val domain: String)

@Serializable
private data class TrainingAdoptedWire(val id: String, val voice: String, val args: List<String>)

/** Her note when the keeper approved and she adopted the specialist for [domain]. */
internal fun trainingAdoptedNote(runId: String, domain: String): QueenNote {
    val said = askQueenRules<TrainingAdoptedAsk, TrainingAdoptedWire>("training_loop.adoptedNote", TrainingAdoptedAsk(runId, domain))
    return QueenNote(said.id, QueenVoice.valueOf(said.voice), said.args, link = QueenLink.Roster)
}

@Serializable
private data class TrainingCarryAsk(
    val runId: String,
    val domain: String,
    val rulingReason: String?,
    val findings: List<String>,
    val existing: List<String>,
)

@Serializable
private data class TrainingCarriedWire(val id: String, val target: String, val summary: String, val evidence: String)

/**
 * What a training round found, as rows of the one improvement ledger (source Nanny: she works for the next swarm), the place the
 * next swarm's planning reads: the ruling's reason and the reviewer's findings. The Nanny's own report findings are carried
 * by [nannyCarryForward]. Each row is carried once (the same run and finding give the same id). Pure. For a round that has ended.
 */
fun trainingCarryForward(
    runId: String,
    definitionId: String,
    domain: String,
    rulingReason: String?,
    findings: List<String>,
    existing: List<ImprovementProposal>,
    now: Long,
): List<ImprovementProposal> {
    val asked = TrainingCarryAsk(runId, domain, rulingReason, findings, existing.map { it.id })
    return askQueenRules<TrainingCarryAsk, List<TrainingCarriedWire>>("training_loop.carryForward", asked).map { row ->
        ImprovementProposal(
            id = row.id,
            cycleRunId = runId,
            kind = ImprovementKind.Other,
            target = row.target,
            summary = row.summary,
            newText = "",
            expectedEffect = "",
            undo = "",
            meta = false,
            createdAtEpochMillis = now,
            source = ImprovementSource.Nanny,
            sourceRef = definitionId,
            evidence = row.evidence,
        )
    }
}

@Serializable
private data class TrainingLaunchAsk(val parentName: String, val domain: String, val round: Int)

/** What a round's run is for, and whether it is put on show. */
@Serializable
internal data class TrainingLaunchWords(val objective: String, val show: Boolean)

internal fun trainingLaunchWords(parentName: String, domain: String, round: Int): TrainingLaunchWords =
    askQueenRules("training_loop.launch", TrainingLaunchAsk(parentName, domain, round))

@Serializable
private data class TrainingVariantAsk(val parentName: String, val domain: String)

/** What an adopted specialist is called. */
internal fun trainingVariantName(parentName: String, domain: String): String =
    askQueenRules("training_loop.variantName", TrainingVariantAsk(parentName, domain))

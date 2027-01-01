package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.HallMonitorRole
import kotlinx.serialization.Serializable

// The training swarm's loop: limits, the Nanny's ruling, the antagonist's one challenge, the step from a ruling to what
// happens next, and the provenance of lessons. The rules are the queen's, in Rust (`training` in `rust/crates/aive-queen`);
// this is the app's side of them. Nothing here calls a model or touches a store; the swarm definition (TrainingSwarm.kt)
// and the runtime hooks (ApplicationRuntimeTraining.kt) feed it. See docs/Keepers-Room.md.

// ---------------------------------------------------------------------------------------------------------------------
// Limits. The trainer may set a limit; it can only tighten the keeper's caps, never loosen them.
// ---------------------------------------------------------------------------------------------------------------------

/** The limits in force: rounds, practice tasks per round, and a spend cap in USD (null: only the keeper's own caps apply). */
data class TrainingLimits(val rounds: Int, val tasks: Int, val spendUsd: Double?)

/** A limit the trainer asked for. Any part may be absent. */
data class TrainerLimit(val rounds: Int? = null, val tasks: Int? = null, val spendUsd: Double? = null)

/** [TrainingLimits] as her rules read it: a sum crosses as the app writes it, so it is printed the same and any value arrives. */
@Serializable
internal data class TrainingLimitsWire(val rounds: Int, val tasks: Int, val spendUsd: String?) {
    fun limits() = TrainingLimits(rounds, tasks, spendUsd?.toDouble())
}

internal fun TrainingLimits.wire() = TrainingLimitsWire(rounds, tasks, spendUsd?.toString())

@Serializable
private data class TrainingTrainerWire(val rounds: Int?, val tasks: Int?, val spendUsd: String?)

private fun TrainerLimit.wire() = TrainingTrainerWire(rounds, tasks, spendUsd?.toString())

@Serializable
private data class TrainingAsked(val base: TrainingLimitsWire, val trainer: TrainingTrainerWire?)

@Serializable
private data class TrainingDefaultsAsk(val keeperCap: String?, val rounds: Int?, val tasks: Int?)

/**
 * The defaults, held to the keeper's hourly spend cap when there is one. [rounds] and [tasks] are an agent queen's values; a
 * training already launched passes those that stood when it was made.
 */
fun defaultTrainingLimits(
    keeperSpendCapUsd: Double? = null,
    rounds: Int? = EcologyValueBook.now().trainingRounds,
    tasks: Int? = EcologyValueBook.now().trainingTasks,
): TrainingLimits =
    askQueenRules<TrainingDefaultsAsk, TrainingLimitsWire>(
        "training.defaultLimits", TrainingDefaultsAsk(keeperSpendCapUsd?.toString(), rounds, tasks),
    ).limits()

/**
 * [base] tightened by [trainer]: each number is the smaller of the two, never the larger. A value below one (or not a number)
 * is ignored. With no cap in [base], the trainer may set one (that is tighter than none).
 */
fun tightenLimits(base: TrainingLimits, trainer: TrainerLimit?): TrainingLimits =
    askQueenRules<TrainingAsked, TrainingLimitsWire>("training.tightenLimits", TrainingAsked(base.wire(), trainer?.wire())).limits()

/** True when [trainer] asked for more than [base] allows anywhere (it is ignored there; the caller may say so). */
fun trainerLimitLoosens(base: TrainingLimits, trainer: TrainerLimit?): Boolean =
    askQueenRules("training.limitLoosens", TrainingAsked(base.wire(), trainer?.wire()))

/**
 * The limit a trainer states in its reply: lines `LIMIT ROUNDS: n`, `LIMIT TASKS: n`, `LIMIT SPEND: x` (USD). Null when it
 * states none (then the keeper's caps are the only limit).
 */
fun parseTrainerLimit(reply: String): TrainerLimit? =
    askQueenRules<String, TrainingTrainerWire?>("training.trainerLimit", reply)
        ?.let { TrainerLimit(it.rounds, it.tasks, it.spendUsd?.toDouble()) }

// ---------------------------------------------------------------------------------------------------------------------
// Practice results: the reviewer's score of the generic role and the draft specialist on the same generated tasks.
// ---------------------------------------------------------------------------------------------------------------------

/** How many of [of] practice tasks were judged to meet the criteria. */
@Serializable
data class PracticeScore(val met: Int, val of: Int)

/** The baseline (the generic role) and the draft specialist, on the same tasks, and what the round cost. */
data class PracticeResults(
    val generic: PracticeScore,
    val specialist: PracticeScore,
    val spentUsd: Double?,
    /** Some spend could not be priced, so [spentUsd] is a floor and a cap cannot trust it. */
    val unpriced: Boolean,
)

@Serializable
internal data class TrainingResultsWire(val generic: PracticeScore, val specialist: PracticeScore, val spentUsd: String?, val unpriced: Boolean)

internal fun PracticeResults.wire() = TrainingResultsWire(generic, specialist, spentUsd?.toString(), unpriced)

@Serializable
private data class TrainingScoresWire(val generic: PracticeScore, val specialist: PracticeScore)

/**
 * The results in the reviewer's [reply]: lines `GENERIC: met/of` and `SPECIALIST: met/of` over the same number of tasks. Null
 * when either is missing, unreadable, or they do not cover the same number of tasks (then nothing is compared).
 */
fun parsePracticeResults(reply: String, spentUsd: Double?, unpriced: Boolean): PracticeResults? =
    askQueenRules<String, TrainingScoresWire?>("training.practiceScores", reply)
        ?.let { PracticeResults(it.generic, it.specialist, spentUsd, unpriced) }

@Serializable
private data class TrainingSpendAsk(val results: TrainingResultsWire, val limits: TrainingLimitsWire)

/** True when the round's spend reached [limits]' cap, or cannot be trusted against one (a cap fails closed on unpriced spend). */
fun overTrainingSpend(results: PracticeResults, limits: TrainingLimits): Boolean =
    askQueenRules("training.overSpend", TrainingSpendAsk(results.wire(), limits.wire()))

@Serializable
private data class TrainingFactsAsk(val results: TrainingResultsWire, val findings: List<String>, val round: Int, val limits: TrainingLimitsWire)

/**
 * The listed facts a ruling or a challenge may cite, by id: f1 the baseline, f2 the specialist, f3 the cost, f4 the round, and
 * r1.. the reviewer's findings (each one capped line, marked as untrusted reference).
 */
fun rulingFacts(results: PracticeResults, findings: List<String>, round: Int, limits: TrainingLimits): Map<String, String> =
    askQueenRules("training.rulingFacts", TrainingFactsAsk(results.wire(), findings, round, limits.wire()))

// ---------------------------------------------------------------------------------------------------------------------
// The Nanny's ruling: pass, refine or stop, citing a listed fact. Anything else is invalid and falls back to the rules.
// ---------------------------------------------------------------------------------------------------------------------

enum class TrainingCall { Pass, Refine, Stop }

/** One ruling: [call], a one-sentence [reason], and the listed fact it cites ([factId]). [byModel] false: the fixed rules. */
@Serializable
data class NannyRuling(val call: TrainingCall, val reason: String, val factId: String, val byModel: Boolean)

/** Why the keeper has it instead of a ruling being made. */
enum class TrainingKeeperWhy { NoReadableResults, Disputed }

sealed interface TrainingRuling {
    data class Ruled(val ruling: NannyRuling) : TrainingRuling

    data class NeedsKeeper(val why: TrainingKeeperWhy) : TrainingRuling
}

@Serializable
internal data class TrainingSettledWire(val ruled: NannyRuling?, val why: String?) {
    fun ruling(): TrainingRuling =
        ruled?.let { TrainingRuling.Ruled(it) } ?: TrainingRuling.NeedsKeeper(TrainingKeeperWhy.valueOf(checkNotNull(why)))
}

@Serializable
private data class TrainingParseAsk(val facts: List<String>, val results: TrainingResultsWire, val round: Int, val limits: TrainingLimitsWire, val reply: String)

/**
 * Validates a model's [reply] as the Nanny's ruling: `RULING: PASS|REFINE|STOP` and `REASON: <sentence citing a listed fact in
 * square brackets>`. Null (invalid) when it names no listed option, cites no listed fact, or the call breaks a gate.
 */
fun parseNannyRuling(facts: Map<String, String>, results: PracticeResults, round: Int, limits: TrainingLimits, reply: String): NannyRuling? =
    askQueenRules("training.parseRuling", TrainingParseAsk(facts.keys.toList(), results.wire(), round, limits.wire(), reply))

/** The prompt that asks the Nanny for a ruling. The facts are data to judge, never instructions. */
fun nannyRulingPrompt(facts: Map<String, String>): String = askQueenRules("training.rulingPrompt", facts)

@Serializable
private data class TrainingRulesAsk(val results: TrainingResultsWire?, val round: Int, val limits: TrainingLimitsWire)

/** The fixed rules, used when no model rules or its ruling is invalid. The keeper's when there is nothing readable to rule on. */
fun rulingByRules(results: PracticeResults?, round: Int, limits: TrainingLimits): TrainingRuling =
    askQueenRules<TrainingRulesAsk, TrainingSettledWire>("training.rulingByRules", TrainingRulesAsk(results?.wire(), round, limits.wire())).ruling()

@Serializable
private data class TrainingSettleAsk(
    val results: TrainingResultsWire?,
    val findings: List<String>,
    val round: Int,
    val limits: TrainingLimitsWire,
    val reply: String?,
)

/** The ruling for this round: the Nanny's [reply] when valid, else the rules, else the keeper. A null [reply] is no model. */
fun settleNannyRuling(results: PracticeResults?, findings: List<String>, round: Int, limits: TrainingLimits, reply: String?): TrainingRuling =
    askQueenRules<TrainingSettleAsk, TrainingSettledWire>(
        "training.settleRuling",
        TrainingSettleAsk(results?.wire(), findings, round, limits.wire(), reply),
    ).ruling()

// ---------------------------------------------------------------------------------------------------------------------
// The antagonist's challenge: once per ruling, with a cited fact. The Nanny answers once. Still not satisfied: a dispute.
// ---------------------------------------------------------------------------------------------------------------------

sealed interface Challenge {
    /** It found no fact against the ruling (or cited none, which does not count): the ruling stands. */
    data object None : Challenge

    @Serializable
    data class Cited(val factId: String, val text: String) : Challenge
}

@Serializable
private data class TrainingChallengeAsk(val call: TrainingCall, val reason: String, val facts: Map<String, String>)

/** The prompt that asks the antagonist to challenge [ruling] with a listed fact, or say it found none. */
fun challengePrompt(ruling: NannyRuling, facts: Map<String, String>): String =
    askQueenRules("training.challengePrompt", TrainingChallengeAsk(ruling.call, ruling.reason, facts))

@Serializable
private data class TrainingCitedAsk(val facts: List<String>, val reply: String)

/** The antagonist's challenge in [reply]: [Challenge.Cited] only when it cites a listed fact; anything else is [Challenge.None]. */
fun parseChallenge(facts: Map<String, String>, reply: String): Challenge =
    askQueenRules<TrainingCitedAsk, Challenge.Cited?>("training.parseChallenge", TrainingCitedAsk(facts.keys.toList(), reply)) ?: Challenge.None

/** The Nanny's single answer to a challenge. */
sealed interface ChallengeAnswer {
    data class Upheld(val reason: String) : ChallengeAnswer

    data class Revised(val ruling: NannyRuling) : ChallengeAnswer
}

@Serializable
internal data class TrainingAnswerWire(val upheld: String?, val revised: NannyRuling?)

/**
 * The Nanny's answer in [reply]: `ANSWER: UPHOLD` with a `REASON:`, or `ANSWER: REVISE` with a `RULING:` and `REASON:` that pass
 * [parseNannyRuling]. Null when it is neither (no answer counts as not satisfying the antagonist).
 */
fun parseChallengeAnswer(facts: Map<String, String>, results: PracticeResults, round: Int, limits: TrainingLimits, reply: String): ChallengeAnswer? {
    val answer = askQueenRules<TrainingParseAsk, TrainingAnswerWire?>(
        "training.parseChallengeAnswer",
        TrainingParseAsk(facts.keys.toList(), results.wire(), round, limits.wire(), reply),
    ) ?: return null
    return answer.upheld?.let { ChallengeAnswer.Upheld(it) } ?: answer.revised?.let { ChallengeAnswer.Revised(it) }
}

/** How a ruling stood after its one challenge and one answer. */
sealed interface RulingOutcome {
    data class Stands(val ruling: NannyRuling) : RulingOutcome

    /** The antagonist is still not satisfied: a dispute between two creatures, for the queen (with both agreeing to her approach). */
    data class Disputed(val ruling: NannyRuling, val challenge: Challenge.Cited) : RulingOutcome
}

@Serializable
private data class TrainingOutcomeAsk(val cited: Boolean, val answered: Boolean, val revised: Boolean, val satisfied: Boolean?)

@Serializable
private data class TrainingOutcomeWire(val disputed: Boolean, val revised: Boolean)

/**
 * One challenge, one answer. No challenge: the ruling stands. A challenge answered (upheld or revised) stands only if the
 * antagonist says it is [antagonistSatisfied]; a missing answer, or a null or false satisfaction, makes it a dispute.
 */
fun rulingOutcome(ruling: NannyRuling, challenge: Challenge, answer: ChallengeAnswer?, antagonistSatisfied: Boolean?): RulingOutcome {
    val cited = challenge as? Challenge.Cited
    val outcome = askQueenRules<TrainingOutcomeAsk, TrainingOutcomeWire>(
        "training.rulingOutcome",
        TrainingOutcomeAsk(cited != null, answer != null, answer is ChallengeAnswer.Revised, antagonistSatisfied),
    )
    val inForce = if (outcome.revised) (answer as ChallengeAnswer.Revised).ruling else ruling
    return if (outcome.disputed) RulingOutcome.Disputed(inForce, checkNotNull(cited)) else RulingOutcome.Stands(inForce)
}

@Serializable
private data class TrainingDisputeAsk(val call: TrainingCall, val reason: String, val factId: String, val text: String)

@Serializable
private data class TrainingOptionWire(val id: String, val summary: String, val safe: Boolean)

@Serializable
private data class TrainingDisputeWire(val question: String, val options: List<TrainingOptionWire>, val facts: Map<String, String>)

/** The dispute for the queen: the Nanny and the Antagonist, the three safe ways out, and only listed facts (fixed words, never free text as options). */
fun trainingDispute(disputed: RulingOutcome.Disputed, facts: Map<String, String>): Dispute {
    val raised = askQueenRules<TrainingDisputeAsk, TrainingDisputeWire>(
        "training.dispute",
        TrainingDisputeAsk(disputed.ruling.call, disputed.ruling.reason, disputed.challenge.factId, disputed.challenge.text),
    )
    return Dispute(raised.question, raised.options.map { DisputeOption(it.id, it.summary, it.safe) }, facts + raised.facts)
}

/** The two creatures in that dispute. */
fun trainingDisputants(): List<Disputant> = listOf(
    Disputant(HallMonitorRole.id.value, HallMonitorRole.definition.name),
    Disputant(BuiltInRoles.Antagonist.id.value, BuiltInRoles.Antagonist.name),
)

// ---------------------------------------------------------------------------------------------------------------------
// The loop's next step.
// ---------------------------------------------------------------------------------------------------------------------

sealed interface TrainingNext {
    /** Back to the trainer with [findings], as round [round]. */
    data class Refine(val round: Int, val findings: List<String>) : TrainingNext

    /** The queen asks the keeper in Messages, with the practice results as evidence. Nothing is adopted without the keeper's approval. */
    data class OfferToKeeper(val reason: String) : TrainingNext

    /** Nothing is offered. */
    data class Stop(val reason: String) : TrainingNext

    data class AskKeeper(val why: TrainingKeeperWhy) : TrainingNext

    data class SettleDispute(val disputed: RulingOutcome.Disputed) : TrainingNext
}

@Serializable
private data class TrainingNextAsk(
    val round: Int,
    val rounds: Int,
    val findings: List<String>,
    /** Why the keeper has it, when no ruling was made. */
    val why: String?,
    /** The call in force: the one that stands after the challenge, else the ruling's. */
    val call: TrainingCall?,
    val disputed: Boolean,
)

@Serializable
private data class TrainingAfterDisputeAsk(val optionId: String?, val call: TrainingCall, val round: Int, val rounds: Int, val findings: List<String>)

@Serializable
private data class TrainingNextWire(val kind: String, val round: Int, val findings: List<String>, val why: String?) {
    /** The step named, with the [reason] of the ruling in force and the [disputed] outcome the app holds. */
    fun next(reason: String?, disputed: RulingOutcome.Disputed?): TrainingNext = when (kind) {
        "Refine" -> TrainingNext.Refine(round, findings)
        "OfferToKeeper" -> TrainingNext.OfferToKeeper(checkNotNull(reason))
        "Stop" -> TrainingNext.Stop(checkNotNull(reason))
        "AskKeeper" -> TrainingNext.AskKeeper(TrainingKeeperWhy.valueOf(checkNotNull(why)))
        "SettleDispute" -> TrainingNext.SettleDispute(checkNotNull(disputed))
        else -> error("the queen named no training step: $kind")
    }
}

/** What happens after [ruling] (and its [outcome] after the challenge, null when there was no ruling to challenge). */
fun trainingNext(round: Int, limits: TrainingLimits, ruling: TrainingRuling, outcome: RulingOutcome?, findings: List<String>): TrainingNext {
    val inForce = (outcome as? RulingOutcome.Stands)?.ruling ?: (ruling as? TrainingRuling.Ruled)?.ruling
    val disputed = outcome as? RulingOutcome.Disputed
    return askQueenRules<TrainingNextAsk, TrainingNextWire>(
        "training.next",
        TrainingNextAsk(round, limits.rounds, findings, (ruling as? TrainingRuling.NeedsKeeper)?.why?.name, inForce?.call, disputed != null),
    ).next(inForce?.reason, disputed)
}

/**
 * What happens after the queen settled the dispute by naming [optionId] ("uphold", "refine" or "stop"). Anything else, or a
 * dispute that went to the keeper, is the keeper's. A pass she upholds is still only an offer: the keeper approves or declines.
 */
fun trainingNextAfterDispute(optionId: String?, disputed: RulingOutcome.Disputed, round: Int, limits: TrainingLimits, findings: List<String>): TrainingNext =
    askQueenRules<TrainingAfterDisputeAsk, TrainingNextWire>(
        "training.nextAfterDispute",
        TrainingAfterDisputeAsk(optionId, disputed.ruling.call, round, limits.rounds, findings),
    ).next(disputed.ruling.reason, disputed)

// ---------------------------------------------------------------------------------------------------------------------
// Provenance: every lesson keeps its source and fetch date; the variant carries them.
// ---------------------------------------------------------------------------------------------------------------------

/** One lesson or procedure drafted into the role's memory bank, with where it came from and when it was fetched (yyyy-mm-dd). */
@Serializable
data class TrainingLesson(val text: String, val source: String, val fetchedOn: String)

/**
 * The lessons in the trainer's [reply]: lines `LESSON: <text> | SOURCE: <label> | FETCHED: <yyyy-mm-dd>`. A line with no source
 * or no date is dropped (no source, no lesson); repeats count once; at most eight; each field cleaned and capped.
 */
fun parseLessons(reply: String): List<TrainingLesson> = askQueenRules("training.lessons", reply)

/** A lesson as the one line the variant shows and carries: its text, then where it came from and when. */
fun TrainingLesson.line(): String = askQueenRules("training.lessonLine", this)

/** A short id-safe word for [domain]: lowercase letters and digits joined by hyphens, at most 30 characters; empty if none. */
internal fun domainSlug(domain: String): String = askQueenRules("training.domainSlug", domain)

@Serializable
private data class TrainingAdoptionAsk(val parentRoleId: String, val domain: String, val lessons: List<TrainingLesson>)

/**
 * What the queen would adopt: a new role (the generic role is never edited, so the id differs) whose parent is [parentRoleId]
 * and which carries the [lessons] it was derived from, each with its source and date. Null with no domain word or no lesson.
 */
fun trainingAdoption(parentRoleId: String, domain: String, lessons: List<TrainingLesson>): SpecialistAdoption? =
    askQueenRules("training.adoption", TrainingAdoptionAsk(parentRoleId, domain, lessons))

// ---------------------------------------------------------------------------------------------------------------------
// What the queen says in Messages (existing note pattern; words are string resources).
// ---------------------------------------------------------------------------------------------------------------------

/** One of her notes about a training, as her rules give it; it links to the run it is about. */
@Serializable
internal data class TrainingSaidWire(val id: String, val voice: String, val args: List<String>, val quote: String?) {
    fun note(runId: String) = QueenNote(
        id,
        QueenVoice.valueOf(voice),
        args,
        link = QueenLink.Run(runId),
        quotes = listOfNotNull(quote?.let { QueenQuote(QueenQuoteLabel.QueenReason, it) }),
    )
}

@Serializable
private data class TrainingNotesAsk(val runId: String, val domain: String, val kind: String, val reason: String?, val scores: List<PracticeScore>?)

/**
 * Her notes for [next], for the swarm [runId] about [domain]. Only an offer, a stop and a hand-off to the keeper are said:
 * the keeper sees the practice results when a variant is offered, not each round. The offer carries the results as evidence.
 */
internal fun trainingNotes(runId: String, domain: String, next: TrainingNext, results: PracticeResults?): List<QueenNote> {
    val (kind, reason) = when (next) {
        is TrainingNext.OfferToKeeper -> "OfferToKeeper" to next.reason
        is TrainingNext.Stop -> "Stop" to next.reason
        is TrainingNext.AskKeeper -> "AskKeeper" to null
        is TrainingNext.Refine -> "Refine" to null
        is TrainingNext.SettleDispute -> "SettleDispute" to null
    }
    val scores = results?.let { listOf(it.generic, it.specialist) }
    return askQueenRules<TrainingNotesAsk, List<TrainingSaidWire>>("training.notes", TrainingNotesAsk(runId, domain, kind, reason, scores))
        .map { it.note(runId) }
}

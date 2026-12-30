package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch
import com.hereliesaz.geministrator.memory.MemoryBankRequest
import com.hereliesaz.geministrator.memory.MemoryBankScope
import com.hereliesaz.geministrator.memory.MemoryPromptContextProvider
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.orchestration.ModelReply
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** Default Keeper-editable wall-clock allowance, not an inference quota. */
internal const val DEFAULT_DELIBERATION_MILLIS = 5 * 60_000L
internal const val MAX_COLLECTIVE_HISTORY_TURNS = 16

/** Why further examination stopped; none of these establishes truth or consensus. */
@Serializable
internal enum class DeliberationStop {
    NoFurtherReviewRequested, RepeatedObjection, ReviewUnavailable, TimeBudget, NoInitialAssessment,
}

/**
 * Actual participant utterance. [respondsTo] identifies the host-selected addressee's utterance.
 * [persuadedBy] records only the speaker's explicit report of having changed their mind after
 * seeing another utterance, not a score, verified fact, inferred agreement or permanent belief.
 * Both references are one-based within this turn.
 */
@Serializable
internal data class CollectiveAssessment(val role: String, val text: String,
    val sourceId: String? = null, val modelId: String? = null,
    val specialistId: String? = null, val crossExamination: Boolean = false,
    val respondsTo: Int? = null, val persuadedBy: Int? = null,
    /** Host-selected evidence references included in the prompt of this returned reply. */
    val observationIds: List<String> = emptyList())

/** One answer and the independently obtained advice that the Keeper may inspect. */
@Serializable
internal data class CollectiveAnswer(
    val answer: String?,
    val assessments: List<CollectiveAssessment>,
    val unavailable: List<String>,
    /** A specialist explicitly requested another examination; absence of a reply is not resolution. */
    val reviewRequested: Boolean = false,
    /** Null when the turn recorded no stop reason. */
    val stop: DeliberationStop? = null,
    /** Requests without a returned examination, by their one-based argument indices. */
    val unexaminedRequests: List<Int> = emptyList(),
    /** Previously involved exact instances that did not return an observation-bearing reply. */
    val observationRecipientsMissing: List<String> = emptyList(),
    /** Automatic topic matches included in the turn; not Keeper assertions of relevance. */
    val automaticEvidenceIds: List<String> = emptyList(),
)

internal data class CollectiveVoice(val role: String, val model: QueenModel,
    val specialistId: String? = null)

/** How a joined program's question is labelled in memory, so it is never taken for the Keeper's own words. */
internal const val PROGRAM_QUESTION_LABEL = "Question from a joined program"

/**
 * Captures actual, redacted contributions in the existing crash journal before the next model
 * call. Deposits into recallable memory wait until the turn exits, preserving independence.
 * The host supplies the conversation identity; neither model text nor the selected Memory screen
 * can choose the bank. Configured routing metadata is attribution, not proof of actual model
 * ancestry or verified claims. No injected cues, internal prompts or recalled passages are copied.
 */
internal class CollectiveMemoryCapture(
    private val conversationId: String,
    private val question: String,
    private val now: () -> Long,
    private val provider: MemoryPromptContextProvider = MemoryRuntimeBridge.promptContextProvider,
    /** A host wake has no new Keeper utterance to capture. */
    private val keeperAuthoredQuestion: Boolean = true,
    /** Set when a joined program asked: its question is kept, as that program's message. */
    private val askedByProgram: Boolean = false,
) {
    private val turn = Random.nextLong().toString()
    private val contributions = mutableListOf<MemoryBankRequest>()
    /** The question as it is deposited ahead of the first reply; her rules word it with each reply. */
    private var asked: CollectiveRuleDeposit? = null

    /** One returned reply, or what a reply had said when it was cut off, durably staged with its host-selected participant. */
    suspend fun record(voice: CollectiveVoice, reply: String, cutOff: Boolean = false) {
        val source = voice.model.uses.singleOrNull()
        val kept = askQueenRules<CollectiveRuleContribution, CollectiveRuleContributed?>("collective.contribution",
            CollectiveRuleContribution(conversationId, turn, contributions.size, question, askedByProgram,
                PROGRAM_QUESTION_LABEL, voice.role, voice.specialistId, source?.sourceId, source?.modelId, reply, cutOff),
        ) ?: return
        val time = now()
        asked = kept.question
        val request = kept.reply.request(MemoryBankScope(workflowRunId = conversationId, roleId = voice.role), time)
        val first = contributions.isEmpty()
        contributions += request
        // A completed response must not be lost merely because a later call is cancelled.
        withContext(NonCancellable) {
            provider.stageCollectiveContributions(conversationId,
                if (first && keeperAuthoredQuestion) listOf(keeperQuestion(time), request) else listOf(request))
        }
    }

    private fun keeperQuestion(time: Long): MemoryBankRequest =
        requireNotNull(asked).request(MemoryBankScope(workflowRunId = conversationId), time)

    /** Release only already staged contributions; recovery uses the same identities. */
    suspend fun flush() {
        if (contributions.isEmpty()) return
        val batch = if (keeperAuthoredQuestion)
            listOf(keeperQuestion(contributions.first().bankedAtEpochMillis)) + contributions
        else contributions.toList()
        contributions.clear()
        provider.bankCollectiveContributions(conversationId, batch)
    }
}

/** Actual invocation outcome; absence or denial is not a model failure or a quality judgment. */
internal enum class SpecialistCallOutcome { Answered, Empty, Failed, TimedOut }

/**
 * Rhetoracratic conversation begins with independent positions, then gives opening participants
 * an opportunity to hear and respond to one another. Persuasion is reported by the persuaded
 * participant, never assigned by a judge. No logical or evidential test qualifies a contribution.
 * Participants may request further conversation with eligible peers until they stop requesting
 * it or the Keeper's resource limits intervene. A synthesis interval is reserved within
 * [timeBudgetMillis]. The facilitator reports actual positions without selecting a winner.
 * No agreement is proof of reality or authority. All returned utterance excerpts remain
 * in the transcript; the evidence record retains the actual replies. No tool or effect is available.
 * [admit] is checked immediately before every attempted model call.
 *
 * Who is asked, in what words, what is read from a reply and when the asking ends are the queen's, in Rust (`aive-queen`,
 * `collective`): one step at a time, a state and what was heard give the next state and whom to ask. The calls, their
 * timeouts and their cancellation are made here.
 */
internal suspend fun answerCollectively(
    question: String,
    history: String,
    specialists: List<CollectiveVoice>,
    facilitator: CollectiveVoice,
    unavailableRoles: List<String> = emptyList(),
    admitRole: suspend (CollectiveVoice) -> Boolean = { true },
    observeCall: suspend (CollectiveVoice, SpecialistCallOutcome) -> Unit = { _, _ -> },
    recordContribution: suspend (CollectiveVoice, String) -> Unit = { _, _ -> },
    /** What a participant had said when its reply was cut off: kept for memory, and never a contribution to the conversation. */
    recordCutOff: suspend (CollectiveVoice, String) -> Unit = { _, _ -> },
    directory: List<CollectiveExpertiseMatch> = emptyList(),
    timeBudgetMillis: Long = DEFAULT_DELIBERATION_MILLIS,
    observations: LinkedConversationObservations = LinkedConversationObservations(),
    automaticReconsideration: Boolean = false,
    /** Hears the facilitator's answer so far while it is written: each value is a prefix of the returned answer. */
    onAnswerSoFar: (suspend (String) -> Unit)? = null,
    admit: suspend (QueenModel, Int) -> Boolean,
): CollectiveAnswer {
    require(question.isNotBlank() && question.length <= 1500)
    require(timeBudgetMillis in 1L..(120 * 60_000L))
    var calls = 0
    suspend fun ask(voice: CollectiveVoice, prompt: String, callMillis: Long): String? {
        if (!admitRole(voice) || !admit(voice.model, calls)) return null
        calls++
        val heard = ModelReply()
        val tally = currentCoroutineContext()[AnswerTokenTally]
        val reportsBefore = tally?.reports
        val (answer, outcome) = try {
            val reply = withTimeoutOrNull(callMillis) { withContext(heard) { voice.model.answer(prompt) } }
            // An answered or cut-off call was probably billed: without a report the turn's total is not known.
            if (tally != null && (reply == null || tally.reports == reportsBefore)) tally.unknown()
            if (reply == null) null to SpecialistCallOutcome.TimedOut
            else {
                val text = ControlRedaction.scrub(reply).trim()
                if (text.isBlank()) null to SpecialistCallOutcome.Empty
                else text to SpecialistCallOutcome.Answered
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null to SpecialistCallOutcome.Failed
        }
        heard.replies.filter { it.cutOff }.forEach { recordCutOff(voice, ControlRedaction.scrub(it.text)) }
        if (answer != null) recordContribution(voice, answer)
        observeCall(voice, outcome)
        return answer
    }

    val started = askQueenRules<CollectiveRuleOpening, CollectiveRuleStarted>("collective.open", CollectiveRuleOpening(
        ControlRedaction.scrub(question), ControlRedaction.scrub(history), automaticReconsideration,
        observations.text, observations.participantIds.toList(), observations.evidenceIds, observations.automaticEvidenceIds,
        directory.map { CollectiveRulePointer(it.roleId, it.specialistId, it.matchedEpisodes) },
        specialists.map { CollectiveRuleMember(it.role, it.specialistId) },
        CollectiveRuleMember(facilitator.role, facilitator.specialistId),
        unavailableRoles, timeBudgetMillis,
    ))
    var state = started.state
    val explored = withTimeoutOrNull(started.explorationMillis) {
        var next = started.ask
        while (next != null) {
            val voice = specialists[next.voice]
            val reply = ask(voice, next.prompt, started.callMillis)
            val source = if (reply == null) null else voice.model.uses.singleOrNull()
            val step = askQueenRules<CollectiveRuleHeard, CollectiveRuleStep>("collective.heard",
                CollectiveRuleHeard(state, reply, source?.sourceId, source?.modelId))
            state = step.state
            next = step.ask
        }
        true
    }
    val closed = askQueenRules<CollectiveRuleClosing, CollectiveRuleClosed>("collective.close",
        CollectiveRuleClosing(state, timedOut = explored == null))
    val prompt = closed.prompt ?: return requireNotNull(closed.result)
    val soFar = AnswerSoFar(closed.answerChars)
    val finalContext = onAnswerSoFar?.let { hear -> AnswerTextSink { piece -> soFar.accept(piece)?.let { hear(it) } } } ?: EmptyCoroutineContext
    val final = withTimeoutOrNull(started.synthesisMillis) { withContext(finalContext) {
        ask(facilitator, prompt, started.callMillis)
    } }
    return askQueenRules("collective.conclude", CollectiveRuleConclusion(requireNotNull(closed.state), final))
}

@Serializable
private data class CollectiveRuleMember(val role: String, val specialistId: String?)

@Serializable
private data class CollectiveRulePointer(val roleId: String, val specialistId: String, val matchedEpisodes: Int)

@Serializable
private data class CollectiveRuleOpening(
    val question: String, val history: String, val automaticReconsideration: Boolean,
    val observationText: String, val participantIds: List<String>, val evidenceIds: List<String>,
    val automaticEvidenceIds: List<String>, val directory: List<CollectiveRulePointer>,
    val specialists: List<CollectiveRuleMember>, val facilitator: CollectiveRuleMember,
    val unavailableRoles: List<String>, val timeBudgetMillis: Long,
)

/** Whom she asks next: a place in the offered voices, and what to ask. */
@Serializable
private data class CollectiveRuleAsk(val voice: Int, val prompt: String)

/** [state] is hers: held between steps and handed back unread. */
@Serializable
private data class CollectiveRuleStarted(
    val state: JsonElement, val ask: CollectiveRuleAsk?,
    val explorationMillis: Long, val synthesisMillis: Long, val callMillis: Long,
)

@Serializable
private data class CollectiveRuleHeard(val state: JsonElement, val reply: String?, val sourceId: String?, val modelId: String?)

@Serializable
private data class CollectiveRuleStep(val state: JsonElement, val ask: CollectiveRuleAsk?)

@Serializable
private data class CollectiveRuleClosing(val state: JsonElement, val timedOut: Boolean)

/** The facilitator's [prompt], or the [result] when there is nothing to synthesize. */
@Serializable
private data class CollectiveRuleClosed(
    val state: JsonElement?, val prompt: String?, val answerChars: Int, val result: CollectiveAnswer?,
)

@Serializable
private data class CollectiveRuleConclusion(val state: JsonElement, val reply: String?)

@Serializable
private data class CollectiveRuleContribution(
    val conversationId: String, val turn: String, val ordinal: Int, val question: String,
    val askedByProgram: Boolean, val programLabel: String, val role: String, val specialistId: String?,
    val sourceId: String?, val modelId: String?, val reply: String, val cutOff: Boolean,
)

/** One deposit as her rules word it; the scope and the time are the app's. */
@Serializable
private data class CollectiveRuleDeposit(
    val sourceSessionId: String, val text: String, val label: String, val sourceKind: MemorySourceKind,
) {
    fun request(scope: MemoryBankScope, time: Long): MemoryBankRequest = MemoryBankRequest(
        sourceSessionId = sourceSessionId,
        text = text,
        label = label,
        sourceKind = sourceKind,
        scope = scope,
        bankedAtEpochMillis = time,
        occurredAtEpochMillis = time,
    )
}

@Serializable
private data class CollectiveRuleContributed(val reply: CollectiveRuleDeposit, val question: CollectiveRuleDeposit)

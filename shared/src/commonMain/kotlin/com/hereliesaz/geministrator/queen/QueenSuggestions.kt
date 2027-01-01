package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.SUGGEST_COOLDOWN_MINUTES
import com.hereliesaz.geministrator.SUGGEST_DISMISSED_DAYS
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.isUntrusted
import com.hereliesaz.geministrator.domain.isUntrustedContext
import com.hereliesaz.geministrator.workflow.SpendCaps
import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import com.hereliesaz.geministrator.workflow.improvement.ProposalStatus
import com.hereliesaz.geministrator.workflow.taintInputs
import kotlinx.serialization.Serializable

/**
 * What the queen can suggest while a swarm runs: a closed menu. Some she applies herself when the keeper
 * taps (they change only the running swarm, with calls the keeper already has); the rest lead to the place where
 * the keeper changes the thing, because a running swarm cannot take it (roles and Sources are fixed per run).
 * Never on the menu: removing or loosening an approval, moving work to a Source that can write to the repository,
 * skipping a step, touching the Nanny.
 */
enum class QueenAction {
    /** Give a step that has not started a new job. Applied by her on the keeper's tap. */
    RewordStep,

    /** Run a finished step and what follows it again. Applied by her on the keeper's tap, after asking. */
    RedoFromStep,

    /** A step moved to another Source: the keeper changes it on the creature's Mind, from the next run. */
    SwapSource,

    /** A role is close to its token budget: the keeper raises it on the creature's Mind. */
    RaiseBudget,

    /** The run is close to its allowance: the keeper changes it in the Keeper's room. */
    RaiseAllowance,

    /** Rest the swarm (the keeper's own pause): what is running finishes, nothing new starts. */
    Rest,

    // A change to the swarm's shape. Never applied to a running swarm and never loosening an approval: the keeper can only
    // keep it for next time, where it is an ordinary note in the Improvement flow.
    /** A check between two steps, after work failed late and was costly. */
    AddCheck,

    /** A step that keeps failing or timing out is too big: split it. */
    SplitStep,

    /** Steps blocked for the same reason: the order may be wrong. */
    ReorderSteps,

    /** A step that can change something and kept failing: put an approval in front of it (only ever adds one). */
    AddApproval,

    /** A generic role has been used repeatedly in one domain: the keeper starts training a specialist from its swarm library entry. Only leads there. */
    TrainSpecialist,
    /**
     * The Nanny's mid-run finding about a step or role template, passed on now instead of at the end of the swarm. On the
     * keeper's tap the queen puts the change in the Improvement list, where the keeper adopts it; nothing running is changed.
     */
    TemplateChange,
    ;

    /** Whether the queen applies it herself on the keeper's tap; the others only lead somewhere. */
    val appliesHere: Boolean get() = askQueenRules("signals.appliesHere", name)

    /** Whether the keeper's tap only keeps it for next time (a shape change, never applied live). */
    val keepsForNextTime: Boolean get() = askQueenRules("signals.keepsForNextTime", name)

    companion object {
        fun parse(raw: String?): QueenAction? = entries.firstOrNull { it.name == raw }
    }
}

/** The ledger row a suggestion note stands for, and whether accepting it asks first. */
data class QueenSuggestionRef(val proposalId: String, val action: QueenAction, val confirm: Boolean)

/** How often the queen suggests unless an agent queen sets other times. The keeper's Quiet and Helpful levels set only how many may wait at once. */
object QueenPacing {
    /** Between one new suggestion and the next, in a run. */
    const val COOLDOWN_MILLIS: Long = SUGGEST_COOLDOWN_MINUTES * 60_000L

    /** A suggestion the keeper dismissed is not offered again, for the same step and action, for this long (any run). */
    const val DISMISSED_MEMORY_MILLIS: Long = SUGGEST_DISMISSED_DAYS * 86_400_000L
}

/** The subject a run-wide suggestion (the allowance, resting) is filed under. */
internal const val QUEEN_RUN_SUBJECT: String = "swarm"

/** One thing she could suggest right now, before the pacing rules decide whether she says it. */
@Serializable
internal data class QueenCandidate(
    val action: QueenAction,
    /** The step it is about, or [QUEEN_RUN_SUBJECT]. */
    val subject: String,
    val voice: QueenVoice,
    val args: List<String>,
    val outside: Boolean,
    val newText: String = "",
)

internal fun stepNumber(definition: WorkflowDefinition, taskId: String) = definition.tasks.indexOfFirst { it.id.value == taskId } + 1

internal fun outsideFor(definition: WorkflowDefinition, run: WorkflowRun, taskId: String): Boolean {
    val task = definition.tasks.firstOrNull { it.id.value == taskId } ?: return run.objectiveProvenance.isUntrusted()
    return definition.taintInputs(run, task).any { it.isUntrustedContext() }
}

@Serializable
private data class SignalsOffering(
    val swarm: SignalsSwarm,
    val signals: List<SignalsSignal>,
    val runSubject: String,
    val runCap: SignalsCap?,
    val scene: NannyScene,
    val training: List<QueenCandidate>,
    val nanny: List<QueenCandidate>,
    val templates: List<QueenCandidate>,
)

/**
 * What the queen could suggest from [signals] and the run's cost, most serious first. Pure: the same state gives the
 * same candidates. The queen makes her own judgement of whether the swarm is working (a step that keeps failing, a
 * Source that gave out, a budget running low), with or without a Nanny. The Nanny's job is different: making sure it
 * works as well as possible. Her findings are relayed alongside (see [nannyRelay]), and the queen offers a rest while
 * the Nanny's report is still being checked.
 */
internal fun queenCandidates(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    signals: List<QueenSignal>,
    caps: SpendCaps,
    /** For the shape changes: a step that can change something is told apart by its role. */
    roles: Collection<RoleDefinition> = emptyList(),
    /** Finished uses of roles in earlier runs, for the training suggestion (empty: none is made). */
    usage: List<RoleUse> = emptyList(),
): List<QueenCandidate> = askQueenRules(
    "signals.candidates",
    SignalsOffering(
        swarm = signalsSwarm(definition, run, roles, signalsCandidateSteps(definition, run, roles)),
        signals = signals.map { it.signalsWire() },
        runSubject = QUEEN_RUN_SUBJECT,
        runCap = signalsCap(caps),
        scene = nannyScene(definition, run),
        training = trainingCandidates(usage, roles),
        nanny = nannyCandidates(definition, run),
        templates = nannyTemplateCandidates(definition, run, roles),
    ),
)

@Serializable
private data class SignalsShaping(val swarm: SignalsSwarm, val signals: List<SignalsSignal>)

/**
 * Shape changes she can keep for next time, from the signals alone: no model. None of them removes or relaxes an approval.
 * AddCheck: a step failed three times after work before it finished. SplitStep: a step timed out twice or
 * failed three times. AddApproval: a step that can change something, with no approval, failed twice.
 * ReorderSteps: the same block holds two or more steps.
 */
internal fun shapeCandidates(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    signals: List<QueenSignal>,
    roles: Collection<RoleDefinition> = emptyList(),
): List<QueenCandidate> = askQueenRules(
    "signals.shapes",
    SignalsShaping(
        signalsSwarm(definition, run, roles, signalsCandidateSteps(definition, run, roles)),
        signals.map { it.signalsWire() },
    ),
)

/** A row of the ledger as her rules read it. [voice] is null unless it names a sentence of hers. */
@Serializable
private data class SignalsRow(
    val id: String,
    val source: String,
    val cycleRunId: String,
    val status: String,
    val createdAt: Long,
    val decidedAt: Long?,
    val action: String?,
    val target: String,
    val sourceRef: String?,
    val voice: String?,
    val args: List<String>,
    val newText: String,
    val outside: Boolean,
)

private fun signalsRow(proposal: ImprovementProposal): SignalsRow = SignalsRow(
    id = proposal.id,
    source = proposal.source.name,
    cycleRunId = proposal.cycleRunId,
    status = proposal.status.name,
    createdAt = proposal.createdAtEpochMillis,
    decidedAt = proposal.decidedAtEpochMillis,
    action = proposal.action,
    target = proposal.target,
    sourceRef = proposal.sourceRef,
    voice = proposal.voice?.takeIf { name -> QueenVoice.entries.any { it.name == name } },
    args = proposal.args,
    newText = proposal.newText,
    outside = proposal.outside,
)

@Serializable
private data class SignalsRows(val rows: List<SignalsRow>, val runId: String)

/** The queen's rows for [runId] still waiting on the keeper. */
fun openQueenProposals(proposals: List<ImprovementProposal>, runId: String): List<ImprovementProposal> =
    askQueenRules<SignalsRows, List<Int>>("signals.openRows", SignalsRows(proposals.map(::signalsRow), runId))
        .map { proposals[it] }

@Serializable
private data class SignalsPacing(
    val runId: String,
    val definitionId: String,
    val candidates: List<QueenCandidate>,
    val rows: List<SignalsRow>,
    val level: String,
    val now: Long,
    val cooldownMillis: Long,
    val dismissedMemoryMillis: Long,
)

@Serializable
private data class SignalsProposed(val index: Int, val id: String, val hiveStep: Boolean, val summary: String)

/**
 * The suggestion she makes now, if the pacing rules allow one: at most one open at Quiet (two at Helpful), fifteen
 * minutes between new ones, five a run, none already made for the same step and action, and none the keeper
 * dismissed in the last fourteen days for the same step and action. Pure: [now] is passed in.
 */
internal fun queenNewProposals(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    candidates: List<QueenCandidate>,
    existing: List<ImprovementProposal>,
    level: QueenLevel,
    now: Long,
): List<ImprovementProposal> {
    val values = EcologyValueBook.at(run.createdAtEpochMillis)
    val made = askQueenRules<SignalsPacing, SignalsProposed?>(
        "signals.newProposal",
        SignalsPacing(
            runId = run.id.value,
            definitionId = definition.id.value,
            candidates = candidates,
            rows = existing.map(::signalsRow),
            level = level.name,
            now = now,
            cooldownMillis = values.suggestCooldownMinutes * 60_000L,
            dismissedMemoryMillis = values.suggestDismissedDays * 86_400_000L,
        ),
    ) ?: return emptyList()
    val candidate = candidates[made.index]
    return listOf(
        ImprovementProposal(
            id = made.id,
            cycleRunId = run.id.value,
            kind = if (made.hiveStep) ImprovementKind.HiveStep else ImprovementKind.Other,
            target = candidate.subject,
            summary = made.summary,
            newText = candidate.newText,
            expectedEffect = "",
            undo = "",
            meta = false,
            createdAtEpochMillis = now,
            source = ImprovementSource.Queen,
            sourceRef = definition.id.value,
            action = candidate.action.name,
            voice = candidate.voice.name,
            args = candidate.args,
            outside = candidate.outside,
        ),
    )
}

/** A suggestion's action and step. */
@Serializable
private data class SignalsKey(val action: String, val subject: String)

private fun signalsKeys(candidates: List<QueenCandidate>): List<SignalsKey> =
    candidates.map { SignalsKey(it.action.name, it.subject) }

@Serializable
private data class SignalsLooking(val row: SignalsRow, val run: SignalsRun, val candidates: List<SignalsKey>)

/**
 * Whether an open suggestion no longer stands: the run is over, or its precondition is gone (the step started, the
 * signal passed, the swarm already rests). Such a row becomes Superseded; it is not asked of the keeper.
 */
internal fun queenIsMoot(
    proposal: ImprovementProposal,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    candidates: List<QueenCandidate>,
): Boolean = askQueenRules(
    "signals.moot",
    SignalsLooking(signalsRow(proposal), signalsRun(definition, run), signalsKeys(candidates)),
)

@Serializable
private data class SignalsSettling(
    val rows: List<SignalsRow>,
    val going: List<String>,
    val run: SignalsRun,
    val candidates: List<SignalsKey>,
)

/**
 * The open rows of [rows] to settle: those left over from a run not among [going], and those of [run] that are moot
 * (see [queenIsMoot]).
 */
internal fun queenSettledRows(
    rows: List<ImprovementProposal>,
    going: Collection<String>,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    candidates: List<QueenCandidate>,
): List<ImprovementProposal> = askQueenRules<SignalsSettling, List<Int>>(
    "signals.settled",
    SignalsSettling(rows.map(::signalsRow), going.toList(), signalsRun(definition, run), signalsKeys(candidates)),
).map { rows[it] }

@Serializable
private data class SignalsAccepting(val swarm: SignalsSwarm, val row: SignalsRow, val candidates: List<SignalsKey>?)

/**
 * What accepting a row needs, checked again at the moment of the tap. True when she must not apply it. With
 * [candidates] (recomputed from the run now), a redo or a rest is also refused once the signal that prompted it is
 * gone (the step recovered, the Nanny's review finished), so a stale tap never rewinds or pauses on old grounds.
 */
internal fun queenAcceptRefused(
    proposal: ImprovementProposal,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
    candidates: List<QueenCandidate>? = null,
): Boolean = askQueenRules(
    "signals.acceptRefused",
    SignalsAccepting(
        signalsSwarm(definition, run, roles, signalsGatedSteps(definition, roles)),
        signalsRow(proposal),
        candidates?.let(::signalsKeys),
    ),
)

@Serializable
private data class SignalsKept(val id: String, val evidence: String)

/**
 * The ordinary note a kept suggestion becomes in the Improvement flow (never applied; the keeper changes the swarm by hand,
 * or the next plan reads it). The id is derived from the queen's row, so keeping it twice makes one note.
 */
internal fun keptForNextTime(proposal: ImprovementProposal, now: Long): ImprovementProposal {
    val kept = askQueenRules<SignalsRow, SignalsKept>("signals.kept", signalsRow(proposal))
    return proposal.copy(
        id = kept.id,
        kind = ImprovementKind.Other,
        newText = "",
        status = ProposalStatus.Proposed,
        createdAtEpochMillis = now,
        decidedAtEpochMillis = null,
        note = null,
        source = ImprovementSource.QueenKept,
        evidence = kept.evidence,
    )
}

@Serializable
private data class SignalsGating(val step: SignalsStep, val steps: List<SignalsStep>)

/**
 * A step that can change something outside its own output (a repository, a script, a service) and does not sit
 * behind a human approval: its job steers a creature directly, so an agent-written wording is never applied to it live.
 */
internal fun mutatesWithoutApproval(definition: WorkflowDefinition, task: TaskDefinition, roles: Collection<RoleDefinition>): Boolean =
    askQueenRules(
        "signals.mutatesWithoutApproval",
        SignalsGating(signalsGatedStep(task, roles.associateBy { it.id }), signalsGatedSteps(definition, roles)),
    )

@Serializable
private data class SignalsConfirming(val action: String, val outside: Boolean)

/** Whether accepting [proposal] asks the keeper first: always when it redoes work; a rewording only when it rests on outside content. */
internal fun queenSuggestionConfirms(action: QueenAction, outside: Boolean): Boolean =
    askQueenRules("signals.confirms", SignalsConfirming(action.name, outside))

@Serializable
private data class SignalsRowNote(
    val index: Int,
    val args: List<String>,
    val link: SignalsLink?,
    val quote: String?,
    val confirm: Boolean,
)

/** The notes for the rows of the queen's still waiting on the keeper, in the order they were made. */
fun queenSuggestionNotes(proposals: List<ImprovementProposal>, run: WorkflowRun): List<QueenNote> =
    askQueenRules<SignalsRows, List<SignalsRowNote>>(
        "signals.suggestionNotes",
        SignalsRows(proposals.map(::signalsRow), run.id.value),
    ).map { said ->
        val proposal = proposals[said.index]
        val action = QueenAction.valueOf(requireNotNull(proposal.action))
        QueenNote(
            id = proposal.id,
            voice = QueenVoice.valueOf(requireNotNull(proposal.voice)),
            args = said.args,
            link = said.link?.link(),
            quotes = listOfNotNull(said.quote?.let { QueenQuote(QueenQuoteLabel.QueenWording, it) }),
            suggestion = QueenSuggestionRef(proposal.id, action, said.confirm),
            outside = proposal.outside,
        )
    }

@Serializable
private data class SignalsSaid(val id: String, val suggestion: Boolean, val takeover: Boolean)

/**
 * The notes that are suggestions, each as the one message it is: in order, one per stable id, with its action ref on that note only.
 * A note that is not a suggestion (or is the Antagonist's takeover plea) is not among them.
 */
fun suggestionMessages(notes: List<QueenNote>): List<QueenNote> =
    askQueenRules<List<SignalsSaid>, List<Int>>(
        "signals.messages",
        notes.map { SignalsSaid(it.id, it.suggestion != null, it.takeover != null) },
    ).map { notes[it] }

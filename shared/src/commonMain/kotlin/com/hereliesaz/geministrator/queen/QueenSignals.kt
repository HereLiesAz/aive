package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.STALL_MINUTES
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.workflow.SpendCaps
import kotlinx.serialization.Serializable

/** Something the queen can count in the run, with no model: the basis of her "I noticed". */
sealed interface QueenSignal {
    val taskId: String

    /** A step failed [failedAttempts] times and is not done. */
    data class RepeatedFailure(override val taskId: String, val failedAttempts: Int) : QueenSignal

    /** A step moved to another Source after its own failed, and is not done. */
    data class FailedOver(override val taskId: String) : QueenSignal

    /** A role used [percent] percent of its token budget and has steps left. */
    data class BudgetBurn(override val taskId: String, val roleName: String, val percent: Int) : QueenSignal

    /** Nothing in the swarm has moved for [minutes], nothing waits on the keeper, and no creature is working. [taskId] is the first open step. */
    data class Stalled(override val taskId: String, val minutes: Int) : QueenSignal

    /** [steps] steps are blocked for the same reason [code]; [taskId] is the first of them. */
    data class RepeatedBlock(override val taskId: String, val code: String, val steps: Int) : QueenSignal

    /** The run's known cost is [percent] percent of its allowance of [capUsd] (formatted) while many steps are still to do. [taskId] is empty: it is about the whole run. */
    data class CostPace(override val taskId: String, val percent: Int, val capUsd: String) : QueenSignal

    /** The Nanny's report is written and waits on its review before anything is frozen. [taskId] is the Nanny's step. Maps to the offer to rest the swarm; her relay already says it in words. */
    data class NannyPending(override val taskId: String) : QueenSignal
}

/** What the queen saw of a run's progress, and when she first saw it: kept in the ledger so a restart does not reset the clock. */
@Serializable
data class QueenSighting(val runId: String, val fingerprint: String, val firstSeenAtEpochMillis: Long)

/**
 * Idle this long, with nothing to wait on, is a stall, unless an agent queen sets another time. Generous: a creature's own
 * allowance has its own note.
 */
const val STALL_MILLIS: Long = STALL_MINUTES * 60_000L

/** The run's progress as a short id: each step's status and attempt. The same progress gives the same id. */
fun progressFingerprint(definition: WorkflowDefinition, run: WorkflowRun): String =
    askQueenRules("signals.fingerprint", signalsSwarm(definition, run))

@Serializable
private data class SignalsObserving(val sightings: List<QueenSighting>, val swarm: SignalsSwarm)

@Serializable
private data class SignalsObserved(val keep: List<Int>, val fingerprint: String)

/** [sightings] with this run's progress noted: a new first-seen time when the progress changed, else unchanged. Keeps one per run. */
fun observeProgress(sightings: List<QueenSighting>, definition: WorkflowDefinition, run: WorkflowRun, now: Long): List<QueenSighting> {
    val seen = askQueenRules<SignalsObserving, SignalsObserved?>(
        "signals.observe",
        SignalsObserving(sightings, signalsSwarm(definition, run)),
    ) ?: return sightings
    return seen.keep.map { sightings[it] } + QueenSighting(run.id.value, seen.fingerprint, now)
}

@Serializable
private data class SignalsStalling(val sightings: List<QueenSighting>, val swarm: SignalsSwarm, val now: Long, val stallMillis: Long)

/**
 * Whole minutes the run has been unchanged, or null when it is not stalled: under way, not rested or frozen or stopped,
 * nothing waits on the keeper, no creature is working, and it has been the same since the queen first saw it for [STALL_MILLIS].
 */
fun stalledMinutes(definition: WorkflowDefinition, run: WorkflowRun, sightings: List<QueenSighting>, now: Long): Int? =
    askQueenRules(
        "signals.stalled",
        SignalsStalling(
            sightings, signalsSwarm(definition, run), now,
            EcologyValueBook.at(run.createdAtEpochMillis).stallMinutes * 60_000L,
        ),
    )

/**
 * For each of [taskRuns], in order, the attempts that failed: those that were not a failover or a spend hold, less the one
 * still under way.
 */
internal fun failedAttempts(taskRuns: List<TaskRun>): List<Int> =
    askQueenRules("signals.failedAttempts", taskRuns.map { signalsTaskRun(it.taskDefinitionId.value, it) })

@Serializable
private data class SignalsCounting(
    val swarm: SignalsSwarm,
    val stalledForMinutes: Int?,
    val runCap: SignalsCap?,
    val scene: NannyScene,
)

/**
 * The signals in [run], in plan order. Pure: the same state gives the same signals. A step that
 * already waits on the keeper (it has its own row) raises none, and held attempts are not failures.
 */
fun queenSignals(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
    /** From [stalledMinutes], when the caller keeps sightings. */
    stalledForMinutes: Int? = null,
    /** The run's allowances, for [QueenSignal.CostPace]; null raises none. */
    caps: SpendCaps? = null,
): List<QueenSignal> = askQueenRules<SignalsCounting, List<SignalsSignal>>(
    "signals.signals",
    SignalsCounting(signalsSwarm(definition, run, roles), stalledForMinutes, signalsCap(caps), nannyScene(definition, run)),
).map { it.signal() }

/**
 * One note per step that was stopped because it used its whole token allowance (a step made from a template): what it used,
 * what it was allowed, and that it was not tried again. Said at every level, since it explains why a step did not finish.
 */
internal fun stepAllowanceNotes(definition: WorkflowDefinition, run: WorkflowRun): List<QueenNote> =
    askQueenRules<SignalsSwarm, List<SignalsNote>>("signals.stepAllowance", signalsSwarm(definition, run)).map { it.note() }

@Serializable
private data class SignalsWatching(val swarm: SignalsSwarm, val signals: List<SignalsSignal>)

/**
 * The queen's own "I noticed": at most one note, the most serious signal first. Said only for a
 * swarm with no Nanny; with one, the Nanny's relay speaks and the queen does not claim her findings.
 */
internal fun watchRelay(definition: WorkflowDefinition, run: WorkflowRun, signals: List<QueenSignal>): QueenNote? =
    askQueenRules<SignalsWatching, SignalsNote?>(
        "signals.watch",
        SignalsWatching(signalsSwarm(definition, run), signals.map { it.signalsWire() }),
    )?.note()

package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.workflow.improvement.habitChoiceKey
import com.hereliesaz.geministrator.workflow.improvement.procedureChoiceKey
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/*
 * Habit replay (docs/architecture/PROCEDURAL_MEMORY.md, section 11). Text habits (read-only repeats) replay as a
 * deterministic provider output with no model call, and need no keeper approval: the technical checks below are
 * what make a replay correct. Habits with effects become ordinary workflow steps, each behind a human-approval
 * task until the keeper has approved that habit's continued use (the first such approval); after it, later reruns
 * of that habit are added without a fresh approval task, until the keeper revokes. Nothing is ever erased.
 */

/**
 * [Revoked] is the keeper's own act and the only way a text habit stops replaying for good: the keeper switched it off,
 * and only the keeper switching it on again reverses it.
 */
@Serializable
enum class ReplayStatus { Active, Revoked }

@Serializable
data class ReplayHabit(
    val template: ReplayTemplate,
    val version: Int = 1,
    val status: ReplayStatus = ReplayStatus.Active,
    /** Why it was last declined, or switched off: a fact in the keeper's list, not a ruling. */
    val reason: String? = null,
    /** When a replayed result was last turned back or failed a check. Accepted source runs after it must reach the formation minimum again before it replays. Null when none. */
    val lastDeclineAtEpochMillis: Long? = null,
    /** How many times a replayed result was turned back: history, never reset. */
    val declines: Int = 0,
    val replays: Int = 0,
    val tokensAvoided: Long = 0,
    /** Times an agent invoked this habit when the matcher had not fired it. */
    val matcherMisses: Int = 0,
    /** Accepted runs of its class since the last decline: what a declined habit needs to replay again. */
    val acceptedSinceDecline: Int = 0,
    /** Null until the Keeper bounds it. Bounds can only narrow ([ReplayPermissions.narrowedBy]). */
    val permissions: ReplayPermissions? = null,
) {
    val id: String get() = template.id
    val ref: String get() = "proc:$id@$version"
}

/**
 * What a decision reads of the ledger. The accepted runs, the earlier versions of a template ([HabitReplayLedger.versions]) and the task runs
 * already read are rows of the ledger's file: all kept, none held here.
 */
@Serializable
data class ReplayLedgerState(
    val habits: List<ReplayHabit> = emptyList(),
    /** Operations (any version) whose continued use the keeper approved: their reruns are added without a fresh approval task. */
    val continuedUseOperations: List<String> = emptyList(),
    val operationMatcherMisses: Int = 0,
    /** Keeper bounds on executor habits by operation. They only narrow ([HabitReplayLedger.boundOperation]). */
    val operationBounds: Map<String, ReplayPermissions> = emptyMap(),
) {
    fun continuedUseApproved(operation: String): Boolean =
        operation in continuedUseOperations
    val tokensAvoided: Long get() = habits.sumOf { it.tokensAvoided }
    val replays: Int get() = habits.sumOf { it.replays }
}

/**
 * Keeps the replay state in the SQLite file at [path], owned by the native core (`aive_memory::habits::ledger`): an edit writes the rows it
 * changed. With no path it lives in memory, as tests have it. The keeper's edits here and the workflow observers
 * ([NativeHabitObserver]) share the one open ledger, so neither can write over the other.
 *
 * It fails closed: a file that cannot be read is left as it is, [readable] is null and nothing replays. [problem] says why, as it does for an
 * edit that could not be written. A missing or mismatched library throws [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no
 * fallback.
 */
class HabitReplayLedger(
    path: String? = null,
    /** The keeper's formation settings, read each time a source run is added. */
    private val formation: () -> HabitFormationSettings = { HabitFormationSettings() },
) {
    private val mutableProblem = MutableStateFlow<String?>(null)

    /** Why the ledger could not be read, or its last edit not written; null while it works. */
    val problem: StateFlow<String?> = mutableProblem.asStateFlow()

    /** The open ledger, or null when its file could not be read. */
    internal val native: NativeReplayLedgerHandle? = reaching { openReplayLedgerNatively(path) }
    private val mutable = MutableStateFlow(ReplayLedgerState())

    /** What the keeper's screens show; empty when the ledger could not be read ([problem]). */
    val state: StateFlow<ReplayLedgerState> = mutable.asStateFlow()

    @Volatile
    private var wasRead = false

    /** The state to decide replay by, or null when the ledger could not be read: nothing may be replayed or proposed then. */
    val readable: ReplayLedgerState? get() = if (wasRead) state.value else null

    init {
        refresh()
    }

    private fun <T> reaching(block: () -> T): T? = try {
        block()
    } catch (failure: ReplayLedgerFailure) {
        failed(failure.message)
        null
    }

    private fun failed(why: String?) {
        mutableProblem.value = why ?: "The replay ledger failed."
    }

    /** The workflow observers read an event into the open ledger; [error] is why they could not, when they could not. */
    internal fun observed(error: String?) {
        if (error == null) mutableProblem.value = null
        refresh()
        if (error != null) failed(error)
    }

    /** Shows what the ledger holds now. Two edits can finish in the reverse of their order, so it looks again until what it shows is what is held. */
    private fun refresh() {
        val ledger = native ?: return
        wasRead = reaching {
            do {
                val held = ledger.state()
                mutable.value = held
            } while (ledger.state() != held)
            true
        } == true
    }

    /** Applies [op]. False when it changed nothing: refused bounds or rollback, nothing by that name, or an edit that could not be written. */
    private fun perform(op: NativeLedgerOp): Boolean {
        val ledger = native ?: return false
        val changed = reaching { ledger.apply(op, formation()) } ?: return false
        mutableProblem.value = null
        refresh()
        return changed
    }

    internal fun decide(query: ReplayQuery, allowed: Boolean): ReplayDecision {
        val ledger = native ?: return ReplayDecision.NotApplicable(UNREADABLE)
        return reaching { ledger.decide(query, allowed, formation()) } ?: ReplayDecision.NotApplicable(UNREADABLE)
    }

    /** Every earlier version of the text habit [id], oldest first. A regenerated template never overwrites one. */
    fun versions(id: String): List<ReplayVersionRecord> = native?.let { ledger -> reaching { ledger.versions(id) } }.orEmpty()

    /**
     * Adds an accepted run and regenerates its class. Every source run is kept; the keeper's setting
     * ([HabitFormationSettings.runsPerClass]) only chooses how many of the newest runs of a class the template is built from.
     * Never revives a revoked habit.
     */
    fun recordSource(run: ReplaySourceRun) { perform(NativeLedgerOp.RecordSource(run)) }

    /** The keeper switches a text habit off. It stays, with its history; only [reinstate] turns it back on. */
    fun revoke(id: String) { perform(NativeLedgerOp.Revoke(id)) }

    /** The keeper switches a text habit back on. Its declines stay in its history. */
    fun reinstate(id: String) { perform(NativeLedgerOp.Reinstate(id)) }

    /**
     * Restores an earlier version's template as a NEW version: the current one joins [versions] and the version number only grows. A text
     * habit asks no approval, so the restored template replays as the current one did. Returns false if there is no version [toVersion].
     */
    fun rollback(id: String, toVersion: Int, atEpochMillis: Long): Boolean =
        perform(NativeLedgerOp.Rollback(id, toVersion, atEpochMillis))

    /**
     * A replayed result was turned back or failed a check. This restarts the count: the habit replays again only after
     * the formation minimum of accepted source runs has been read after [atEpochMillis]. It never disqualifies for good,
     * and nothing is erased: the sources, versions and this decline stay in the ledger.
     */
    fun decline(id: String, reason: String, atEpochMillis: Long) { perform(NativeLedgerOp.Decline(id, reason, atEpochMillis)) }

    /** Applies bounds that may only narrow the existing ones. Returns false (and changes nothing) if they would widen. */
    fun bound(id: String, bounds: ReplayPermissions): Boolean = perform(NativeLedgerOp.Bound(id, bounds))

    fun recordReplay(id: String, tokensAvoided: Long) { perform(NativeLedgerOp.RecordReplay(id, tokensAvoided)) }

    fun recordMiss(ref: String) { perform(NativeLedgerOp.RecordMiss(ref)) }

    /** The keeper approves [operation]'s continued use (the first time it reruns a procedure that needed approval). */
    fun approveContinuedUse(operation: String) { perform(NativeLedgerOp.ApproveContinuedUse(operation)) }

    /** Back to asking each time. Nothing is deleted: the habit, its uses and its other state stay. */
    fun revokeContinuedUse(operation: String) { perform(NativeLedgerOp.RevokeContinuedUse(operation)) }

    /** Narrow-only bounds on an executor habit's operation. False (nothing changed) if they would widen. */
    fun boundOperation(operation: String, bounds: ReplayPermissions): Boolean =
        perform(NativeLedgerOp.BoundOperation(operation, bounds))

    fun formationSettings(): HabitFormationSettings = formation()

    fun isContinuedUseApproved(operation: String): Boolean = readable?.continuedUseApproved(operation) == true

    private companion object {
        const val UNREADABLE = "The replay ledger cannot be read, so nothing replays."
    }
}

/** What the planner needs to know about one task about to start. */
data class ReplayQuery(
    val roleId: String,
    val inputs: ReplayInputs,
    val requiredArtifactKinds: Set<String>,
    /** The task names a provider by constraint: a replay never overrides that. */
    val constrained: Boolean,
)

sealed interface ReplayDecision {
    data class Replay(val habit: ReplayHabit, val text: String) : ReplayDecision {
        val tokensAvoided: Long get() = habit.template.tokensAvoided
        val provenance: String get() = "Replayed from ${habit.template.sourceRuns} earlier runs (habit ${habit.id}@${habit.version})"
    }

    data class NotApplicable(val reason: String) : ReplayDecision
}

/**
 * The one place that decides whether a task may be answered by replay. Pure given the ledger. Only technical checks
 * remain: learning on, no named provider, a matching active habit, an unchanged digest, the same output kind, every
 * slot bound, the content guards and the acceptance criteria. It asks for no approval, trust or capability.
 */
class HabitReplayPlanner(
    val ledger: HabitReplayLedger,
    /** False while memory or habit learning is off: nothing replays then. */
    private val allowed: () -> Boolean = { true },
) {
    /** The decision the native core makes over the ledger. A ledger that cannot be read replays nothing. */
    fun decide(query: ReplayQuery): ReplayDecision = ledger.decide(query, allowed())
}

/** Turns an approved executor habit or sequence into ordinary tasks. Adds no permission of its own. */
object HabitStepReplay {
    const val MIN_VERIFIED_USES = 3

    /** Whether the ledger [state] lets a task propose [habit] as a step (the native core's rule, [habitValuesEligibleNatively]). */
    fun eligible(habit: FormedHabit, state: ReplayLedgerState): Boolean =
        habitValuesEligibleNatively(listOf(habit), state).single()

    /**
     * The one task for the habit [ref] an agent chose (`proc:<operation>@<version>`), or why not. It applies the
     * same eligibility as [plan]: verified enough times since the last decline. The task is
     * the ordinary [HabitInvocation] proposal; adding it behind its own human-approval task is the caller's act.
     */
    fun planFor(
        habits: List<FormedHabit>,
        ref: String,
        state: ReplayLedgerState,
        idPrefix: String,
    ): HabitInvocation.Result = planFor(habits, ref, { eligible(it, state) }, idPrefix)

    /** [planFor] with eligibility decided by the caller (the app asks the native core, [eligibleHabitRefsNatively]). */
    fun planFor(
        habits: List<FormedHabit>,
        ref: String,
        isEligible: (FormedHabit) -> Boolean,
        idPrefix: String,
    ): HabitInvocation.Result {
        if (ref.substringAfterLast('@').toIntOrNull() == null) return HabitInvocation.Result.Refused("That is not a habit reference.")
        val habit = habits.firstOrNull { it.ref == ref }
            ?: return HabitInvocation.Result.Refused("No habit by that name and version has formed.")
        if (!isEligible(habit)) {
            return HabitInvocation.Result.Refused("That habit has not been approved enough times since its last decline.")
        }
        return HabitInvocation.propose(habit, TaskDefinitionId("$idPrefix-1"))
    }

    /**
     * The tasks for the task text [objective], or empty. They are the same [HabitInvocation] proposals the
     * keeper can add by hand: each carries a human-approval policy and, once added through
     * [com.hereliesaz.geministrator.workflow.WorkflowCompositionService.addProposedTasks], its own human-approval
     * task when the habit asks ([com.hereliesaz.geministrator.workflow.HabitApproval]). Delegation never approves those tasks.
     */
    fun plan(
        habits: List<FormedHabit>,
        sequences: List<FormedSequence>,
        objective: String,
        state: ReplayLedgerState,
        idPrefix: String = "habit",
        choose: (List<String>) -> String? = { null },
    ): List<TaskDefinition> = plan(habits, sequences, objective, { eligible(it, state) }, idPrefix, choose)

    /**
     * [plan] with eligibility decided by the caller (the app asks the native core, [eligibleHabitRefsNatively]). [choose] is given the keys
     * ([procedureChoiceKey], [habitChoiceKey]) of those that answer the task equally well, the usual one first, and picks by the app's own
     * record; null leaves the usual one. A habit that shares fewer of the task's words is no answer to it, however well it has done.
     */
    fun plan(
        habits: List<FormedHabit>,
        sequences: List<FormedSequence>,
        objective: String,
        isEligible: (FormedHabit) -> Boolean,
        idPrefix: String = "habit",
        choose: (List<String>) -> String? = { null },
    ): List<TaskDefinition> {
        val usable = habits.filter(isEligible)
        if (usable.isEmpty()) return emptyList()
        val ready = HabitOffers.selectSequences(sequences, objective)
            .filter { sequence -> sequence.operations.all { op -> usable.any { it.operation == op } } }
        val procedure = choose(ready.map { procedureChoiceKey(it.operations) })
        (ready.firstOrNull { procedureChoiceKey(it.operations) == procedure } ?: ready.firstOrNull())
            ?.let { sequence ->
                val result = HabitInvocation.proposeSequence(sequence, usable, idPrefix)
                if (result is HabitInvocation.SequenceResult.Proposed) return result.tasks
            }
        val offers = HabitOffers.select(usable, objective)
        val best = offers.filter { it.matchedCues.size == offers.first().matchedCues.size }
        val chosen = choose(best.map { habitChoiceKey(it.habit.operation) })
        val top = best.firstOrNull { habitChoiceKey(it.habit.operation) == chosen } ?: best.firstOrNull() ?: return emptyList()
        return when (val result = HabitInvocation.propose(top.habit, TaskDefinitionId("$idPrefix-1"))) {
            is HabitInvocation.Result.Proposed -> listOf(result.task)
            is HabitInvocation.Result.Refused -> emptyList()
        }
    }
}

/**
 * What the keeper can change about how a text habit forms. The defaults are the long-standing rules: at least 3 accepted
 * runs of one class, a skeleton of at least 40% of the average output, and a template built from the newest 8 runs of a
 * class. The window only chooses which runs the template is built from; every run stays in the ledger.
 */
@Serializable
data class HabitFormationSettings(
    val minRuns: Int = DEFAULT_MIN_RUNS,
    val minSkeletonShare: Double = DEFAULT_MIN_SKELETON_SHARE,
    val runsPerClass: Int = DEFAULT_RUNS_PER_CLASS,
) {
    init {
        require(minRuns >= 2) { "A template needs at least 2 runs" }
        require(minSkeletonShare in 0.05..1.0) { "The skeleton share is between 5% and 100%" }
        require(runsPerClass >= minRuns) { "The window cannot be smaller than the minimum of runs" }
    }

    companion object {
        const val DEFAULT_MIN_RUNS = 3
        const val DEFAULT_MIN_SKELETON_SHARE = 0.40
        const val DEFAULT_RUNS_PER_CLASS = 8
    }
}

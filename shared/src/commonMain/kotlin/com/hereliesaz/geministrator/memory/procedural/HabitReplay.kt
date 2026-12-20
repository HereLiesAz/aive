package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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
    /** Earlier versions, newest last. A regenerated template pushes the old one here; nothing is overwritten. */
    val history: List<ReplayVersionRecord> = emptyList(),
    /** Null until the Keeper bounds it. Bounds can only narrow ([ReplayPermissions.narrowedBy]). */
    val permissions: ReplayPermissions? = null,
) {
    val id: String get() = template.id
    val ref: String get() = "proc:$id@$version"
}

@Serializable
data class ReplayLedgerState(
    val sources: List<ReplaySourceRun> = emptyList(),
    val habits: List<ReplayHabit> = emptyList(),
    /** Operations (any version) whose continued use the keeper approved: their reruns are added without a fresh approval task. */
    val continuedUseOperations: List<String> = emptyList(),
    val operationMatcherMisses: Int = 0,
    /** Keeper bounds on executor habits by operation. They only narrow ([HabitReplayLedger.boundOperation]). */
    val operationBounds: Map<String, ReplayPermissions> = emptyMap(),
    /** Task runs already read, so a restart does not count one twice (bounded). */
    val seen: List<String> = emptyList(),
) {
    fun continuedUseApproved(operation: String): Boolean =
        operation in continuedUseOperations
    val tokensAvoided: Long get() = habits.sumOf { it.tokensAvoided }
    val replays: Int get() = habits.sumOf { it.replays }
}

/**
 * Keeps the replay state. [load] and [save] are the durable store; a failed save never fails the caller. Every edit is worked out by the
 * native core over the stored text (`replay_ledger_apply`, docs/RUST-MEMORY-SWITCHOVER.md, slice 6): the text goes in, the new text
 * comes out, and persisting it stays here. A missing or mismatched library throws [com.hereliesaz.geministrator.NativeCoreUnavailable];
 * there is no fallback. [HabitReplayLedgerInKotlin] is the oracle.
 */
open class HabitReplayLedger(
    load: () -> String?,
    internal val save: (String) -> Unit,
    /** Where the raw text of a ledger that cannot be read is kept (once), so a later write never destroys it. */
    internal val keepUnreadable: (String) -> Unit = {},
    /** The keeper's formation settings, read each time a source run is added. */
    private val formation: () -> HabitFormationSettings = { HabitFormationSettings() },
) {
    /** The stored text, the one source of truth the native core edits. */
    internal val text = MutableStateFlow(load())
    internal val mutable = MutableStateFlow(decode(text.value, keepUnreadable))
    val state: StateFlow<ReplayLedgerState> = mutable.asStateFlow()

    /** Applies [op] through the native core and persists the new text. False only for a rollback or bounds the ledger refuses (nothing changed). */
    internal open fun perform(op: NativeLedgerOp): Boolean {
        while (true) {
            val before = text.value
            val update = applyReplayLedgerNatively(before, op, formation())
            update.unreadable?.let { runCatching { keepUnreadable(it) } }
            val after = update.ledger ?: before
            // Another edit may have landed while the core worked: the answer was for a text that is no longer the ledger, so it is made again.
            if (!text.compareAndSet(before, after)) continue
            if (update.ledger != null) {
                // Read back from the stored text, so two edits that land together leave the state of the later text.
                text.value?.let { mutable.value = json.decodeFromString(ReplayLedgerState.serializer(), it) }
                runCatching { save(update.ledger) }
            }
            return update.accepted
        }
    }

    /** The ledger as stored: what the native planner and eligibility calls read. Null when nothing has been stored. */
    internal fun storedText(): String? = text.value

    fun hasSeen(key: String): Boolean = key in mutable.value.seen

    /** Nothing is dropped: every task run read stays in the ledger. */
    fun markSeen(key: String) { perform(NativeLedgerOp.MarkSeen(key)) }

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
     * Restores an earlier version's template as a NEW version: the current one goes to history, the
     * version number only grows, and the restored template needs a fresh Keeper approval. Returns false
     * if [toVersion] is not in history.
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

    /** Takes [newText], the ledger the native observers wrote, as the ledger: shown to every reader of [state] and saved. */
    internal fun adopt(newText: String) {
        text.value = newText
        runCatching { mutable.value = json.decodeFromString(ReplayLedgerState.serializer(), newText) }
        runCatching { save(newText) }
    }

    fun isContinuedUseApproved(operation: String): Boolean = mutable.value.continuedUseApproved(operation)

    companion object {
        internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /**
         * An unreadable ledger is not treated as empty and then overwritten: its raw text is handed to [keepUnreadable]
         * first.
         */
        private fun decode(encoded: String?, keepUnreadable: (String) -> Unit): ReplayLedgerState {
            if (encoded == null) return ReplayLedgerState()
            return runCatching { json.decodeFromString(ReplayLedgerState.serializer(), encoded) }.getOrNull()
                ?: ReplayLedgerState().also { runCatching { keepUnreadable(encoded) } }
        }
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
    /** The decision the native core makes over the ledger's stored text (`replay_decide`); [decideInKotlin] is the oracle. */
    fun decide(query: ReplayQuery): ReplayDecision =
        decideReplayNatively(ledger.storedText(), query, allowed(), ledger.formationSettings())

    internal fun decideInKotlin(query: ReplayQuery): ReplayDecision {
        fun no(reason: String) = ReplayDecision.NotApplicable(reason)
        if (!allowed()) return no("habit learning is off")
        if (query.constrained) return no("the task names its provider")
        val habit = ledger.state.value.habits.firstOrNull { it.id == ReplayShape.classId(query.roleId, query.inputs) }
            ?: return no("no habit matches")
        if (habit.status != ReplayStatus.Active) return no("the keeper switched the habit off")
        habit.lastDeclineAtEpochMillis?.let { declinedAt ->
            val since = ledger.state.value.sources.count { it.classId == habit.id && it.atEpochMillis > declinedAt }
            val needed = ledger.formationSettings().minRuns
            if (since < needed) return no("a replayed result was turned back; $since of $needed accepted runs since")
        }
        if (habit.template.digestNow() != habit.template.digest) return no("the version digest does not match")
        if (query.requiredArtifactKinds.any { it != habit.template.artifactKind }) return no("the task wants another kind of output")
        val text = habit.template.render(query.inputs) ?: return no("a slot did not bind")
        val named = buildString {
            append(query.inputs.objective).append('\n')
            query.inputs.criteria.forEach { append(it).append('\n') }
            query.inputs.context.forEach { append(it.text).append('\n') }
        }
        ReplayGuards.violation(text, named)?.let { return no("the text has ${it.second}") }
        ReplayCriteria.check(query.inputs.criteria, text).let { if (!it.passed) return no("it fails: " + it.failures.joinToString("; ")) }
        return ReplayDecision.Replay(habit, text)
    }
}

/** `/habit proc:<ref>` on a line of its own: how a small model that has no tool channel chooses an offered habit. The native core reads it (`replay_invoke_refs`); this is its oracle. */
object HabitInvokeCommand {
    private val line = Regex("(?m)^[ \\t]*/habit[ \\t]+(proc:[A-Za-z0-9._:/-]+@\\d+)[ \\t]*\\r?$")

    /** The distinct references written as the command, at most [MAX]. Anything that is not exactly the grammar is ignored. */
    fun refsIn(text: String): List<String> = line.findAll(text).map { it.groupValues[1] }.distinct().take(MAX).toList()

    const val MAX = 3
}

/** The compact catalogue of approved habits an agent is shown, with how to choose one. */
object HabitCatalogue {
    const val MAX_ENTRIES = 5

    fun render(state: ReplayLedgerState, executorHabits: List<FormedHabit>): String? {
        val text = state.habits.filter { it.status == ReplayStatus.Active }
            .map { "- ${it.ref}: text for tasks like \"${it.template.shape.take(80)}\", from ${it.template.sourceRuns} accepted runs, ${it.template.slots.size} inputs." }
        val steps = executorHabits.filter { HabitStepReplay.eligible(it, state) }
            .map { "- proc:${it.operation}@${it.version}: ${it.operation}, ${it.verifiedUses} reviewed and approved uses since the last decline." }
        val all = (text + steps).take(MAX_ENTRIES)
        if (all.isEmpty()) return null
        return "Habits that have formed. To use one, write a line of its own: /habit <ref>. It runs only if its checks pass; a step that has effects still asks a person first until the keeper has approved that habit's continued use.\n" +
            all.joinToString("\n")
    }
}

/** Turns an approved executor habit or sequence into ordinary tasks. Adds no permission of its own. */
object HabitStepReplay {
    const val MIN_VERIFIED_USES = 3

    fun eligible(habit: FormedHabit, state: ReplayLedgerState): Boolean =
        habit.offered &&
            // Counted since the last decline: a turned-back use or a declined approval restarts the count and never
            // disqualifies for good, so there is no standing "rejected" condition here.
            // An agent's own tool calls have no reviewing task to verify them: their completed uses since the last decline count.
            (if (ActionHabits.isAction(habit.operation)) habit.usesSinceDecline >= MIN_VERIFIED_USES else habit.verifiedUses >= MIN_VERIFIED_USES) &&
            habit.recentFailedUses == 0 &&
            habit.openContrasts.isEmpty() &&
            habit.activeOverride == null &&
            habit.executorKind != "Distributed" &&
            // An executor operation has outside effects, so it counts as Mutating against the Keeper's bounds.
            (state.operationBounds[habit.operation]?.permits(ProcedureSideEffect.Mutating, habit.executorKind) ?: true) 

    /**
     * The one task for the habit [ref] an agent chose (`proc:<operation>@<version>`), or why not. It applies the
     * same eligibility as [plan]: approved at that version and verified enough times since the last decline. The task is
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
        val body = ref.removePrefix("proc:")
        val version = body.substringAfterLast('@').toIntOrNull()
            ?: return HabitInvocation.Result.Refused("That is not a habit reference.")
        val operation = body.substringBeforeLast('@')
        val habit = habits.firstOrNull { it.operation == operation && it.version == version }
            ?: return HabitInvocation.Result.Refused("No habit by that name and version has formed.")
        if (!isEligible(habit)) {
            return HabitInvocation.Result.Refused("That habit has not been approved enough times since its last decline at this version.")
        }
        return HabitInvocation.propose(habit, TaskDefinitionId("$idPrefix-1"))
    }

    /**
     * The tasks for the task text [objective], or empty. They are the same [HabitInvocation] proposals the
     * keeper can add by hand: each carries a human-approval policy and, once added through
     * [com.hereliesaz.geministrator.workflow.WorkflowCompositionService.addProposedTasks], its own human-approval
     * task. Delegation never approves those tasks.
     */
    fun plan(
        habits: List<FormedHabit>,
        sequences: List<FormedSequence>,
        objective: String,
        state: ReplayLedgerState,
        idPrefix: String = "habit",
    ): List<TaskDefinition> = plan(habits, sequences, objective, { eligible(it, state) }, idPrefix)

    /** [plan] with eligibility decided by the caller (the app asks the native core, [eligibleHabitRefsNatively]). */
    fun plan(
        habits: List<FormedHabit>,
        sequences: List<FormedSequence>,
        objective: String,
        isEligible: (FormedHabit) -> Boolean,
        idPrefix: String = "habit",
    ): List<TaskDefinition> {
        val usable = habits.filter(isEligible)
        if (usable.isEmpty()) return emptyList()
        HabitOffers.selectSequences(sequences, objective)
            .firstOrNull { sequence -> sequence.operations.all { op -> usable.any { it.operation == op } } }
            ?.let { sequence ->
                val result = HabitInvocation.proposeSequence(sequence, usable, idPrefix)
                if (result is HabitInvocation.SequenceResult.Proposed) return result.tasks
            }
        val top = HabitOffers.select(usable, objective).firstOrNull() ?: return emptyList()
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

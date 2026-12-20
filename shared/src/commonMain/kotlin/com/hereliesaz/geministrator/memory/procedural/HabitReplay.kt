package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
 * and only the keeper switching it on again reverses it. [Quarantined] is legacy: it was once set when a replayed result
 * was turned back, and is read as [Active] with a decline recorded (see [HabitReplayLedger]); nothing sets it any more.
 */
@Serializable
enum class ReplayStatus { Active, Quarantined, Revoked }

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
    /** Legacy: `operation@version` of executor habits approved in the earlier panel toggle. Read as continued-use approvals of that operation. */
    val approvedOperations: List<String> = emptyList(),
    /** Operations (any version) whose continued use the keeper approved: their reruns are added without a fresh approval task. */
    val continuedUseOperations: List<String> = emptyList(),
    /** Legacy, read by nothing: operations were once quarantined for good after a rejection. A decline now restarts the verified-use count instead. */
    val quarantinedOperations: List<String> = emptyList(),
    val operationMatcherMisses: Int = 0,
    /** Keeper bounds on executor habits by operation. They only narrow ([HabitReplayLedger.boundOperation]). */
    val operationBounds: Map<String, ReplayPermissions> = emptyMap(),
    /** Task runs already read, so a restart does not count one twice (bounded). */
    val seen: List<String> = emptyList(),
) {
    fun continuedUseApproved(operation: String): Boolean =
        (operation in continuedUseOperations || approvedOperations.any { it.substringBeforeLast('@') == operation })
    val tokensAvoided: Long get() = habits.sumOf { it.tokensAvoided }
    val replays: Int get() = habits.sumOf { it.replays }
}

/** Keeps the replay state. [load] and [save] are the durable store; a failed save never fails the caller. */
class HabitReplayLedger(
    private val load: () -> String?,
    private val save: (String) -> Unit,
    /** Where the raw text of a ledger that cannot be read is kept (once), so a later write never destroys it. */
    private val keepUnreadable: (String) -> Unit = {},
    /** The keeper's formation settings, read each time a source run is added. */
    private val formation: () -> HabitFormationSettings = { HabitFormationSettings() },
) {
    private val mutable = MutableStateFlow(decode(load(), keepUnreadable))
    val state: StateFlow<ReplayLedgerState> = mutable.asStateFlow()

    private fun change(transform: (ReplayLedgerState) -> ReplayLedgerState) {
        val next = mutable.updateAndGetCompat(transform)
        runCatching { save(json.encodeToString(ReplayLedgerState.serializer(), next)) }
    }

    private fun MutableStateFlow<ReplayLedgerState>.updateAndGetCompat(transform: (ReplayLedgerState) -> ReplayLedgerState): ReplayLedgerState {
        update(transform)
        return value
    }

    fun hasSeen(key: String): Boolean = key in mutable.value.seen

    /** Nothing is dropped: every task run read stays in the ledger. */
    fun markSeen(key: String) = change { if (key in it.seen) it else it.copy(seen = it.seen + key) }

    /**
     * Adds an accepted run and regenerates its class. Every source run is kept; the keeper's setting
     * ([HabitFormationSettings.runsPerClass]) only chooses how many of the newest runs of a class the template is built from.
     * Never revives a revoked habit.
     */
    fun recordSource(run: ReplaySourceRun) = change { state ->
        if (state.sources.any { it.taskRunId == run.taskRunId && it.attempt == run.attempt }) return@change state
        val classId = run.classId
        val settings = formation()
        val allOfClass = state.sources.filter { it.classId == classId } + run
        val sameClass = allOfClass.takeLast(settings.runsPerClass)
        val sources = state.sources + run
        val made = ReplayGeneralizer.generalize(sameClass, settings.minRuns, settings.minSkeletonShare)
        val habits = if (made is ReplayGeneralization.Made) {
            val existing = state.habits.firstOrNull { it.id == classId }
            when {
                existing == null -> state.habits + ReplayHabit(made.template)
                existing.status == ReplayStatus.Revoked || existing.template.digest == made.template.digest -> state.habits
                else -> state.habits.map {
                    if (it.id != classId) it else {
                        val kept = ReplayVersionRecord(it.version, it.template, null, run.atEpochMillis, ReplayVersionCause.Regenerated)
                        it.copy(template = made.template, version = it.version + 1, history = it.history + kept)
                    }
                }
            }
        } else {
            state.habits
        }
        state.copy(sources = sources, habits = habits)
    }

    private fun edit(id: String, transform: (ReplayHabit) -> ReplayHabit) =
        change { s -> s.copy(habits = s.habits.map { if (it.id == id) transform(it) else it }) }

    /** The keeper switches a text habit off. It stays, with its history; only [reinstate] turns it back on. */
    fun revoke(id: String) = edit(id) { it.copy(status = ReplayStatus.Revoked, reason = "the keeper switched it off") }

    /** The keeper switches a text habit back on. Its declines stay in its history. */
    fun reinstate(id: String) = edit(id) { it.copy(status = ReplayStatus.Active, reason = null) }

    /**
     * Restores an earlier version's template as a NEW version: the current one goes to history, the
     * version number only grows, and the restored template needs a fresh Keeper approval. Returns false
     * if [toVersion] is not in history.
     */
    fun rollback(id: String, toVersion: Int, atEpochMillis: Long): Boolean {
        val habit = mutable.value.habits.firstOrNull { it.id == id } ?: return false
        val target = habit.history.firstOrNull { it.version == toVersion } ?: return false
        edit(id) {
            val kept = ReplayVersionRecord(it.version, it.template, null, atEpochMillis, ReplayVersionCause.RolledBack)
            it.copy(
                template = target.template, version = it.version + 1, history = it.history + kept,
            )
        }
        return true
    }

    /**
     * A replayed result was turned back or failed a check. This restarts the count: the habit replays again only after
     * the formation minimum of accepted source runs has been read after [atEpochMillis]. It never disqualifies for good,
     * and nothing is erased: the sources, versions and this decline stay in the ledger.
     */
    fun decline(id: String, reason: String, atEpochMillis: Long) = edit(id) {
        it.copy(
            lastDeclineAtEpochMillis = maxOf(atEpochMillis, it.lastDeclineAtEpochMillis ?: Long.MIN_VALUE),
            declines = it.declines + 1,
            reason = reason.take(200),
        )
    }

    /** Applies bounds that may only narrow the existing ones. Returns false (and changes nothing) if they would widen. */
    fun bound(id: String, bounds: ReplayPermissions): Boolean {
        val habit = mutable.value.habits.firstOrNull { it.id == id } ?: return false
        val narrowed = habit.permissions?.narrowedBy(bounds) ?: bounds
        if (habit.permissions != null && narrowed != bounds) return false
        edit(id) { it.copy(permissions = narrowed) }
        return true
    }

    fun recordReplay(id: String, tokensAvoided: Long) = edit(id) {
        it.copy(replays = it.replays + 1, tokensAvoided = it.tokensAvoided + tokensAvoided.coerceAtLeast(0))
    }

    fun recordMiss(ref: String) = change { s ->
        s.copy(
            habits = s.habits.map { if (it.ref == ref) it.copy(matcherMisses = it.matcherMisses + 1) else it },
            operationMatcherMisses = s.operationMatcherMisses + if (s.habits.none { it.ref == ref }) 1 else 0,
        )
    }

    /** The keeper approves [operation]'s continued use (the first time it reruns a procedure that needed approval). */
    fun approveContinuedUse(operation: String) = change {
        it.copy(continuedUseOperations = (it.continuedUseOperations + operation).distinct())
    }

    /** Back to asking each time. Nothing is deleted: the habit, its uses and its other state stay. */
    fun revokeContinuedUse(operation: String) = change {
        it.copy(
            continuedUseOperations = it.continuedUseOperations - operation,
            approvedOperations = it.approvedOperations.filterNot { entry -> entry.substringBeforeLast('@') == operation },
        )
    }

    /** Narrow-only bounds on an executor habit's operation. False (nothing changed) if they would widen. */
    fun boundOperation(operation: String, bounds: ReplayPermissions): Boolean {
        val current = mutable.value.operationBounds[operation]
        val narrowed = current?.narrowedBy(bounds) ?: bounds
        if (current != null && narrowed != bounds) return false
        change { it.copy(operationBounds = it.operationBounds + (operation to narrowed)) }
        return true
    }

    fun formationSettings(): HabitFormationSettings = formation()

    fun isContinuedUseApproved(operation: String): Boolean = mutable.value.continuedUseApproved(operation)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /**
         * An unreadable ledger is not treated as empty and then overwritten: its raw text is handed to [keepUnreadable]
         * first. Habits a legacy ledger had set aside as Quarantined are read as Active with a decline recorded at the
         * time of their newest source run, so they replay again only after the minimum of new accepted runs.
         */
        private fun decode(encoded: String?, keepUnreadable: (String) -> Unit): ReplayLedgerState {
            if (encoded == null) return ReplayLedgerState()
            val state = runCatching { json.decodeFromString(ReplayLedgerState.serializer(), encoded) }.getOrNull()
                ?: return ReplayLedgerState().also { runCatching { keepUnreadable(encoded) } }
            return state.copy(
                habits = state.habits.map { habit ->
                    if (habit.status != ReplayStatus.Quarantined) habit else {
                        val newest = state.sources.filter { it.classId == habit.id }.maxOfOrNull { it.atEpochMillis }
                        habit.copy(
                            status = ReplayStatus.Active,
                            lastDeclineAtEpochMillis = habit.lastDeclineAtEpochMillis ?: newest ?: 0L,
                            declines = maxOf(habit.declines, 1),
                        )
                    }
                },
            )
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
    fun decide(query: ReplayQuery): ReplayDecision {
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

/** `/habit proc:<ref>` on a line of its own: how a small model that has no tool channel chooses an offered habit. */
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
            habit.verifiedUses >= MIN_VERIFIED_USES &&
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
    ): HabitInvocation.Result {
        val body = ref.removePrefix("proc:")
        val version = body.substringAfterLast('@').toIntOrNull()
            ?: return HabitInvocation.Result.Refused("That is not a habit reference.")
        val operation = body.substringBeforeLast('@')
        val habit = habits.firstOrNull { it.operation == operation && it.version == version }
            ?: return HabitInvocation.Result.Refused("No habit by that name and version has formed.")
        if (!eligible(habit, state)) {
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
    ): List<TaskDefinition> {
        val usable = habits.filter { eligible(it, state) }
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

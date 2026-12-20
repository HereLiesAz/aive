package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.AgentCapability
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

@Serializable
enum class ReplayStatus { Active, Quarantined, Revoked }

@Serializable
data class ReplayHabit(
    val template: ReplayTemplate,
    val version: Int = 1,
    val status: ReplayStatus = ReplayStatus.Active,
    /** The template digest the keeper approved; null when none is. A new version has a new digest, so needs a new approval. */
    val approvedDigest: String? = null,
    val reason: String? = null,
    val replays: Int = 0,
    val tokensAvoided: Long = 0,
    /** Times an agent invoked this habit when the matcher had not fired it. */
    val matcherMisses: Int = 0,
    /** Earlier versions, newest last. A regenerated template pushes the old one here; nothing is overwritten. */
    val history: List<ReplayVersionRecord> = emptyList(),
    /** Where the habit stands on the promotion ladder. Only a Keeper act moves it up; a failure moves it to Deliberation. */
    val rung: PromotionRung = PromotionRung.Procedure,
    /** Null until the Keeper bounds it. Bounds can only narrow ([ReplayPermissions.narrowedBy]). */
    val permissions: ReplayPermissions? = null,
    val ladderLog: List<LadderEvent> = emptyList(),
) {
    val id: String get() = template.id
    val approved: Boolean get() = approvedDigest != null && approvedDigest == template.digest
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
    /** Operations (any version) quarantined after a rejection or a failed verification. */
    val quarantinedOperations: List<String> = emptyList(),
    val operationMatcherMisses: Int = 0,
    /** Keeper bounds on executor habits by operation. They only narrow ([HabitReplayLedger.boundOperation]). */
    val operationBounds: Map<String, ReplayPermissions> = emptyMap(),
    /** Task runs already read, so a restart does not count one twice (bounded). */
    val seen: List<String> = emptyList(),
) {
    fun continuedUseApproved(operation: String): Boolean =
        operation !in quarantinedOperations &&
            (operation in continuedUseOperations || approvedOperations.any { it.substringBeforeLast('@') == operation })
    val tokensAvoided: Long get() = habits.sumOf { it.tokensAvoided }
    val replays: Int get() = habits.sumOf { it.replays }
}

/** Keeps the replay state. [load] and [save] are the durable store; a failed save never fails the caller. */
class HabitReplayLedger(
    private val load: () -> String?,
    private val save: (String) -> Unit,
) {
    private val mutable = MutableStateFlow(decode(load()))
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

    fun markSeen(key: String) = change { it.copy(seen = (it.seen + key).takeLast(MAX_SEEN)) }

    /** Adds an accepted run and regenerates its class. Never revives a quarantined or revoked habit. */
    fun recordSource(run: ReplaySourceRun) = change { state ->
        if (state.sources.any { it.taskRunId == run.taskRunId && it.attempt == run.attempt }) return@change state
        val classId = run.classId
        val sameClass = (state.sources.filter { it.classId == classId } + run).takeLast(MAX_PER_CLASS)
        val others = state.sources.filter { it.classId != classId }
        val sources = (others + sameClass).takeLast(MAX_SOURCES)
        val made = ReplayGeneralizer.generalize(sameClass)
        val habits = if (made is ReplayGeneralization.Made) {
            val existing = state.habits.firstOrNull { it.id == classId }
            when {
                existing == null -> state.habits + ReplayHabit(made.template)
                existing.status != ReplayStatus.Active || existing.template.digest == made.template.digest -> state.habits
                else -> state.habits.map {
                    if (it.id != classId) it else {
                        val kept = ReplayVersionRecord(it.version, it.template, it.approvedDigest, run.atEpochMillis, ReplayVersionCause.Regenerated)
                        it.copy(template = made.template, version = it.version + 1, history = (it.history + kept).takeLast(MAX_HISTORY))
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

    /** The keeper approves this habit at its current digest; a quarantined or revoked one is reinstated by that act. */
    fun approve(id: String) = edit(id) {
        // Approving a procedure is the Keeper's habit gate; a demoted habit must be promoted rung by rung again.
        it.copy(
            status = ReplayStatus.Active, reason = null, approvedDigest = it.template.digest,
            rung = if (it.rung == PromotionRung.Procedure) PromotionRung.Habit else it.rung,
        )
    }

    fun revoke(id: String) = edit(id) { it.copy(approvedDigest = null) }

    /**
     * Restores an earlier version's template as a NEW version: the current one goes to history, the
     * version number only grows, and the restored template needs a fresh Keeper approval. Returns false
     * if [toVersion] is not in history.
     */
    fun rollback(id: String, toVersion: Int, atEpochMillis: Long): Boolean {
        val habit = mutable.value.habits.firstOrNull { it.id == id } ?: return false
        val target = habit.history.firstOrNull { it.version == toVersion } ?: return false
        edit(id) {
            val kept = ReplayVersionRecord(it.version, it.template, it.approvedDigest, atEpochMillis, ReplayVersionCause.RolledBack)
            it.copy(
                template = target.template, version = it.version + 1, approvedDigest = null,
                rung = it.rung.coerceAtMost(PromotionRung.Procedure),
                history = (it.history + kept).takeLast(MAX_HISTORY),
                ladderLog = it.ladderLog.plusBounded(LadderEvent(atEpochMillis, it.rung, PromotionRung.Procedure, "rolled back to v$toVersion")),
            )
        }
        return true
    }

    /**
     * One rung up, by a Keeper act. Habit and Reflex need the Keeper's approval of the current digest;
     * Reflex also needs permissions bounded to read-only. Returns the refusal, or null when it moved.
     */
    fun promote(id: String, atEpochMillis: Long): String? {
        val habit = mutable.value.habits.firstOrNull { it.id == id } ?: return "unknown habit"
        val next = PromotionLadder.next(habit) ?: return PromotionLadder.refusal(habit)
        edit(id) { it.copy(rung = next, ladderLog = it.ladderLog.plusBounded(LadderEvent(atEpochMillis, it.rung, next, "keeper promotion"))) }
        return null
    }

    /** A failing habit returns to deliberation: quarantined (so it cannot replay), unapproved, rung reset. */
    fun demote(id: String, reason: String, atEpochMillis: Long) = edit(id) {
        it.copy(
            rung = PromotionRung.Deliberation, approvedDigest = null,
            status = if (it.status == ReplayStatus.Active) ReplayStatus.Quarantined else it.status,
            reason = it.reason ?: reason.take(200),
            ladderLog = it.ladderLog.plusBounded(LadderEvent(atEpochMillis, it.rung, PromotionRung.Deliberation, reason.take(200))),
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

    /** Never auto-edited: a quarantined habit stays as it was until the keeper acts. */
    fun quarantine(id: String, reason: String) = edit(id) {
        if (it.status == ReplayStatus.Quarantined) it else it.copy(status = ReplayStatus.Quarantined, reason = reason.take(200))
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

    /** The keeper approves [operation]'s continued use (the first time it reruns a procedure that needed approval). Reinstates a quarantined operation. */
    fun approveContinuedUse(operation: String) = change {
        it.copy(
            continuedUseOperations = (it.continuedUseOperations + operation).distinct(),
            quarantinedOperations = it.quarantinedOperations - operation,
        )
    }

    /** Back to asking each time. Nothing is deleted: the habit, its uses and its other state stay. */
    fun revokeContinuedUse(operation: String) = change {
        it.copy(
            continuedUseOperations = it.continuedUseOperations - operation,
            approvedOperations = it.approvedOperations.filterNot { entry -> entry.substringBeforeLast('@') == operation },
        )
    }

    fun quarantineOperation(operation: String) =
        change { it.copy(quarantinedOperations = (it.quarantinedOperations + operation).distinct().takeLast(MAX_SEEN)) }

    /** Narrow-only bounds on an executor habit's operation. False (nothing changed) if they would widen. */
    fun boundOperation(operation: String, bounds: ReplayPermissions): Boolean {
        val current = mutable.value.operationBounds[operation]
        val narrowed = current?.narrowedBy(bounds) ?: bounds
        if (current != null && narrowed != bounds) return false
        change { it.copy(operationBounds = it.operationBounds + (operation to narrowed)) }
        return true
    }

    fun isContinuedUseApproved(operation: String): Boolean = mutable.value.continuedUseApproved(operation)

    companion object {
        const val MAX_PER_CLASS = 8
        const val MAX_SOURCES = 200
        const val MAX_SEEN = 2000
        const val MAX_HISTORY = 16
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        private fun decode(encoded: String?): ReplayLedgerState = encoded
            ?.let { runCatching { json.decodeFromString(ReplayLedgerState.serializer(), it) }.getOrNull() }
            ?: ReplayLedgerState()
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
 * slot bound, the content guards and the acceptance criteria. It asks for no approval, rung, trust or capability.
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
        if (habit.status != ReplayStatus.Active) return no("the habit is ${habit.status.name.lowercase()}")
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

    companion object {
        /** Capabilities with no effect outside the app. Only a task with these can teach a text habit (formation); a replay is not gated by it. */
        val TEXT_SAFE: Set<AgentCapability> = setOf(AgentCapability.Research, AgentCapability.PlanGeneration)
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
            .map { "- proc:${it.operation}@${it.version}: ${it.operation}, ${it.verifiedUses} reviewed and approved uses, none turned back." }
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
            habit.verifiedUses >= MIN_VERIFIED_USES &&
            habit.rejectedUses == 0 &&
            habit.recentFailedUses == 0 &&
            habit.openContrasts.isEmpty() &&
            habit.activeOverride == null &&
            habit.executorKind != "Distributed" &&
            // An executor operation has outside effects, so it counts as Mutating against the Keeper's bounds.
            (state.operationBounds[habit.operation]?.permits(ProcedureSideEffect.Mutating, habit.executorKind) ?: true) &&
            habit.operation !in state.quarantinedOperations

    /**
     * The one task for the habit [ref] an agent chose (`proc:<operation>@<version>`), or why not. It applies the
     * same eligibility as [plan]: approved at that version, not quarantined, verified and unturned. The task is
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
        if (operation in state.quarantinedOperations) {
            return HabitInvocation.Result.Refused("That habit is quarantined until the user approves it again.")
        }
        if (!eligible(habit, state)) {
            return HabitInvocation.Result.Refused("That habit is not verified and unturned at this version.")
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

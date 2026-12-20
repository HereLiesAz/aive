package com.hereliesaz.geministrator.memory.procedural

import kotlinx.coroutines.flow.update

/**
 * The replay ledger's edits in Kotlin: the parity oracle for the native edits [HabitReplayLedger] makes
 * (`NativeCoreParityTest`; docs/RUST-MEMORY-SWITCHOVER.md, slice 6). It keeps the same text, the same state and the same answers; only the
 * place the edit is worked out differs. The app never builds one.
 */
internal class HabitReplayLedgerInKotlin(
    load: () -> String?,
    save: (String) -> Unit,
    keepUnreadable: (String) -> Unit = {},
    formation: () -> HabitFormationSettings = { HabitFormationSettings() },
) : HabitReplayLedger(load, save, keepUnreadable, formation) {

    private fun change(transform: (ReplayLedgerState) -> ReplayLedgerState) {
        mutable.update(transform)
        val encoded = json.encodeToString(ReplayLedgerState.serializer(), mutable.value)
        text.value = encoded
        runCatching { save(encoded) }
    }

    private fun edit(id: String, transform: (ReplayHabit) -> ReplayHabit) =
        change { s -> s.copy(habits = s.habits.map { if (it.id == id) transform(it) else it }) }

    override fun perform(op: NativeLedgerOp): Boolean {
        when (op) {
            is NativeLedgerOp.MarkSeen -> change { if (op.key in it.seen) it else it.copy(seen = it.seen + op.key) }
            is NativeLedgerOp.RecordSource -> change { state -> recordSource(state, op.run) }
            is NativeLedgerOp.Revoke -> edit(op.id) { it.copy(status = ReplayStatus.Revoked, reason = "the keeper switched it off") }
            is NativeLedgerOp.Reinstate -> edit(op.id) { it.copy(status = ReplayStatus.Active, reason = null) }
            is NativeLedgerOp.Rollback -> {
                val habit = mutable.value.habits.firstOrNull { it.id == op.id } ?: return false
                val target = habit.history.firstOrNull { it.version == op.toVersion } ?: return false
                edit(op.id) {
                    val kept = ReplayVersionRecord(it.version, it.template, null, op.atEpochMillis, ReplayVersionCause.RolledBack)
                    it.copy(template = target.template, version = it.version + 1, history = it.history + kept)
                }
            }
            is NativeLedgerOp.Decline -> edit(op.id) {
                it.copy(
                    lastDeclineAtEpochMillis = maxOf(op.atEpochMillis, it.lastDeclineAtEpochMillis ?: Long.MIN_VALUE),
                    declines = it.declines + 1,
                    reason = op.reason.take(200),
                )
            }
            is NativeLedgerOp.Bound -> {
                val habit = mutable.value.habits.firstOrNull { it.id == op.id } ?: return false
                val narrowed = habit.permissions?.narrowedBy(op.bounds) ?: op.bounds
                if (habit.permissions != null && narrowed != op.bounds) return false
                edit(op.id) { it.copy(permissions = narrowed) }
            }
            is NativeLedgerOp.RecordReplay -> edit(op.id) {
                it.copy(replays = it.replays + 1, tokensAvoided = it.tokensAvoided + op.tokensAvoided.coerceAtLeast(0))
            }
            is NativeLedgerOp.RecordMiss -> change { s ->
                s.copy(
                    habits = s.habits.map { if (it.ref == op.reference) it.copy(matcherMisses = it.matcherMisses + 1) else it },
                    operationMatcherMisses = s.operationMatcherMisses + if (s.habits.none { it.ref == op.reference }) 1 else 0,
                )
            }
            is NativeLedgerOp.ApproveContinuedUse -> change {
                it.copy(continuedUseOperations = (it.continuedUseOperations + op.operation).distinct())
            }
            is NativeLedgerOp.RevokeContinuedUse -> change {
                it.copy(continuedUseOperations = it.continuedUseOperations - op.operation)
            }
            is NativeLedgerOp.BoundOperation -> {
                val current = mutable.value.operationBounds[op.operation]
                val narrowed = current?.narrowedBy(op.bounds) ?: op.bounds
                if (current != null && narrowed != op.bounds) return false
                change { it.copy(operationBounds = it.operationBounds + (op.operation to narrowed)) }
            }
        }
        return true
    }

    private fun recordSource(state: ReplayLedgerState, run: ReplaySourceRun): ReplayLedgerState {
        if (state.sources.any { it.taskRunId == run.taskRunId && it.attempt == run.attempt }) return state
        val classId = run.classId
        val settings = formationSettings()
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
        return state.copy(sources = sources, habits = habits)
    }
}

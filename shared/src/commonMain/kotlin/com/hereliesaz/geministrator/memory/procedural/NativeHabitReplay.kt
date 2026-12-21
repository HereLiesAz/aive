package com.hereliesaz.geministrator.memory.procedural

/*
 * Slice 6 of docs/RUST-MEMORY-SWITCHOVER.md, third step: replay templates, the replay ledger's edits, the planner's decision and
 * ledger-driven eligibility (rust/crates/aive-ffi/src/habits_replay.rs). Every call is pure: the ledger's stored text goes in and, when an
 * edit changes it, the new text comes out; persisting it stays [HabitReplayLedger]'s. On Android and the desktop a library that is missing or
 * from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback. [ReplayGeneralizer],
 * [HabitReplayLedger], [HabitReplayPlanner], [HabitStepReplay] and [HabitCatalogue] stay as the oracle (`NativeCoreParityTest`). The app calls these:
 * [HabitReplayLedger] edits through [applyReplayLedgerNatively], [HabitReplayPlanner.decide] is [decideReplayNatively], `MemoryLayerController` asks
 * [eligibleHabitRefsNatively] and [habitCatalogueNatively], and the native replay observer reads `/habit` lines with [habitInvokeRefsNatively]. [HabitStepReplay.plan] and [HabitStepReplay.planFor] build workflow tasks and stay Kotlin.
 *
 * A text habit replays with no approval; an effect habit needs the keeper's continued-use approval through the existing gates; a decline
 * restarts the count and never disqualifies for good; nothing is deleted.
 */

/** [ReplayGeneralizer.generalize] over [runs] (one class). */
internal expect fun generalizeReplayNatively(
    runs: List<ReplaySourceRun>,
    minRuns: Int = HabitFormationSettings.DEFAULT_MIN_RUNS,
    minSkeletonShare: Double = HabitFormationSettings.DEFAULT_MIN_SKELETON_SHARE,
): ReplayGeneralization

/** One edit of the replay ledger: the [HabitReplayLedger] method of the same name. */
internal sealed interface NativeLedgerOp {
    data class MarkSeen(val key: String) : NativeLedgerOp
    data class RecordSource(val run: ReplaySourceRun) : NativeLedgerOp
    data class Revoke(val id: String) : NativeLedgerOp
    data class Reinstate(val id: String) : NativeLedgerOp
    data class Rollback(val id: String, val toVersion: Int, val atEpochMillis: Long) : NativeLedgerOp
    data class Decline(val id: String, val reason: String, val atEpochMillis: Long) : NativeLedgerOp
    data class Bound(val id: String, val bounds: ReplayPermissions) : NativeLedgerOp
    data class RecordReplay(val id: String, val tokensAvoided: Long) : NativeLedgerOp
    data class RecordMiss(val reference: String) : NativeLedgerOp
    data class ApproveContinuedUse(val operation: String) : NativeLedgerOp
    data class RevokeContinuedUse(val operation: String) : NativeLedgerOp
    data class BoundOperation(val operation: String, val bounds: ReplayPermissions) : NativeLedgerOp
}

/** What an edit did: [ledger] is the new text when it changed, [unreadable] the text of a ledger that could not be read (kept, never overwritten unseen). */
internal data class NativeLedgerUpdate(val ledger: String?, val unreadable: String?, val accepted: Boolean)

/** Applies [op] to the ledger stored as [ledger] (null: none yet). */
internal expect fun applyReplayLedgerNatively(
    ledger: String?,
    op: NativeLedgerOp,
    formation: HabitFormationSettings = HabitFormationSettings(),
): NativeLedgerUpdate

/** [HabitReplayPlanner.decide] over the ledger stored as [ledger]. */
internal expect fun decideReplayNatively(
    ledger: String?,
    query: ReplayQuery,
    allowed: Boolean = true,
    formation: HabitFormationSettings = HabitFormationSettings(),
): ReplayDecision

/** The references (`proc:<operation>@<version>`) of the executor habits [traces] form that [HabitStepReplay.eligible] lets a task propose. */
internal expect fun eligibleHabitRefsNatively(
    traces: List<ProcedureTrace>,
    ledger: String?,
    settings: HabitSettings = HabitSettings(),
): List<String>

/** [HabitCatalogue.render] over the ledger and the habits [traces] form; null when there is nothing to show. */
internal expect fun habitCatalogueNatively(
    traces: List<ProcedureTrace>,
    ledger: String?,
    settings: HabitSettings = HabitSettings(),
): String?

/** [HabitInvokeCommand.refsIn]. */
internal expect fun habitInvokeRefsNatively(text: String): List<String>

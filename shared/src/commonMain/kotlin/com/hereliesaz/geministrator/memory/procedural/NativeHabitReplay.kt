package com.hereliesaz.geministrator.memory.procedural

/*
 * Slice 6 of docs/archive/RUST-MEMORY-SWITCHOVER.md, third step: replay templates, the replay ledger's edits, the planner's decision and
 * ledger-driven eligibility (rust/crates/aive-ffi/src/habits_replay.rs). The ledger is a SQLite file Rust owns ([openReplayLedgerNatively]);
 * the other calls are pure and read its [ReplayLedgerState]. On Android and the desktop a library that is missing or
 * from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback. The Kotlin ledger edits, generalizer, planner decision, catalogue and `/habit` reader were deleted with their oracle
 * (the Rust side keeps the frozen Java goldens, `scripts/gen-jvm-habits-fixture.java`). The app calls these:
 * [HabitReplayLedger] wraps the [NativeReplayLedgerHandle], `MemoryLayerController` asks
 * [eligibleHabitRefsNatively] and [habitCatalogueNatively], and the native replay observer reads `/habit` lines with [habitInvokeRefsNatively]. [HabitStepReplay.plan] and [HabitStepReplay.planFor] build workflow tasks and stay Kotlin.
 *
 * A text habit replays with no approval; an effect habit needs the keeper's continued-use approval through the existing gates; a decline
 * restarts the count and never disqualifies for good; nothing is deleted.
 */

/** The template [runs] (one class) generalize to, or why not. */
internal expect fun generalizeReplayNatively(
    runs: List<ReplaySourceRun>,
    minRuns: Int = HabitFormationSettings.DEFAULT_MIN_RUNS,
    minSkeletonShare: Double = HabitFormationSettings.DEFAULT_MIN_SKELETON_SHARE,
): ReplayGeneralization

/** One edit of the replay ledger: the [HabitReplayLedger] method of the same name. */
internal sealed interface NativeLedgerOp {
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

/** The ledger's file could not be read, or an edit not written. */
internal class ReplayLedgerFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The replay ledger Rust owns ([HabitReplayLedger] is its face). Every call may throw [ReplayLedgerFailure], and has then changed nothing. */
internal interface NativeReplayLedgerHandle {
    /** False when [op] changed nothing. [formation] is how a text habit forms. */
    fun apply(op: NativeLedgerOp, formation: HabitFormationSettings): Boolean

    fun state(): ReplayLedgerState

    /** The earlier versions of the habit [id], oldest first. */
    fun versions(id: String): List<ReplayVersionRecord>

    /** [HabitReplayPlanner.decide]. */
    fun decide(query: ReplayQuery, allowed: Boolean, formation: HabitFormationSettings): ReplayDecision
}

/** Opens (creating it if need be) the ledger in the file at [path], or one in memory when it is null. An unreadable file is a [ReplayLedgerFailure]. */
internal expect fun openReplayLedgerNatively(path: String?): NativeReplayLedgerHandle

/** The references (`proc:<operation>@<version>`) of the executor habits [traces] form that [HabitStepReplay.eligible] lets a task propose. */
internal expect fun eligibleHabitRefsNatively(
    traces: List<ProcedureTrace>,
    ledger: ReplayLedgerState,
    settings: HabitSettings = HabitSettings(),
): List<String>

/** The catalogue of habits an agent is shown, over the ledger and the habits [traces] form; null when there is nothing to show. */
internal expect fun habitCatalogueNatively(
    traces: List<ProcedureTrace>,
    ledger: ReplayLedgerState,
    settings: HabitSettings = HabitSettings(),
): String?

/** The distinct `/habit proc:<ref>@<version>` references written as a command on a line of their own. */
internal expect fun habitInvokeRefsNatively(text: String): List<String>

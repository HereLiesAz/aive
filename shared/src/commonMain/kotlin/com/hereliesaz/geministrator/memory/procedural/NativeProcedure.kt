package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun

/*
 * Slice 6 of docs/archive/RUST-MEMORY-SWITCHOVER.md: the native procedure store and one call per workflow observer event
 * (rust/crates/aive-ffi/src/habits.rs). On Android and the desktop a library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback. The Kotlin SQL store and the Kotlin verification, decision and
 * replay observers are gone; [InMemoryProcedureStore] is the store of tests with no file.
 */

/**
 * The procedure bank of [workflowId] in the SQLite file at [path], owned by Rust: the same schema, the same invariants on every write, the same
 * JSON bodies the Kotlin store wrote. The app's procedure catalogs
 * (`androidSqlProcedureCatalog`, `desktopSqlProcedureCatalog`) open every workflow's bank through it.
 */
internal expect fun openNativeProcedureStore(workflowId: String, path: String): ProcedureStore?

/** One `PolicyDecisionRecorded` the replay observer wants written to the run's story. */
internal data class NativePolicyNote(
    val workflowRunId: String,
    val taskDefinitionId: String,
    val allow: Boolean,
    val code: String,
    val subjectId: String,
    val resourceId: String,
    val reason: String,
    val occurredAtEpochMillis: Long,
)

/** An approved executor habit an agent chose, from a task that has finished (Kotlin `HabitChoice`, as plain ids). */
internal data class NativeHabitChoice(val runId: String, val taskId: String, val roleId: String, val reference: String)

/** What one workflow event made the four observers do. The receipts are for the host's opt-in sink; nothing was recorded. */
internal data class NativeHabitObservation(
    val verification: List<ProcedureTrace>,
    val decision: List<ProcedureTrace>,
    val flag: List<ProcedureTrace>,
    val replay: List<ProcedureTrace>,
    val notes: List<NativePolicyNote>,
    val choices: List<NativeHabitChoice>,
    /** Why the replay ledger could not be read or written, when it could not: the event is read again at the run's next one. */
    val ledgerError: String?,
)

/** The verification, decision, flag and replay observers behind one call per event; each outcome is read once per instance. */
internal interface NativeHabitObserver {
    /**
     * [ledger] is the replay ledger the observer reads and writes (null, or one that could not be opened, turns replay learning off) and [replayAllowed] the host's opt-in. [proposable] says
     * whether an effect-habit reference names a habit that can be proposed now (`MemoryRuntimeBridge.habitRefProposer`); it is asked while the ledger is
     * held, so it must not use the ledger. The model-backed
     * caution clerk of the flag observer is not asked.
     */
    fun observe(
        project: Project,
        definition: WorkflowDefinition,
        run: WorkflowRun,
        ledger: HabitReplayLedger?,
        replayAllowed: Boolean,
        /** How a text habit forms (the keeper's settings); the defaults when null. */
        formation: HabitFormationSettings? = null,
        proposable: (reference: String) -> Boolean,
    ): NativeHabitObservation
}

/** A fresh [NativeHabitObserver], or null when there is no native core to ask. The runtime reads every workflow event through it (`NativeWorkflowHabitObservers`). */
internal expect fun nativeHabitObserver(): NativeHabitObserver?

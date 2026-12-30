package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.HiveEpisode
import com.hereliesaz.geministrator.memory.WebHead

/*
 * What the spatial hive's light says, and what it is read from (docs/archive/hive-redesign.md, "Keeper ruling"). Every signal
 * here is a pure function of the run's own records, so light means something happened: a memory used, a delivery made,
 * a task finished. Presentation time (the clock the renderer passes in) only shapes how a real event looks; it never
 * creates one. Procedural morphology is still not evidence. The rules are Rust's (`aive_core::signals`): this file holds what they answer,
 * read whole once per change of the run ([runSignals]) and handed to the swarm's clocks every frame (SpatialLiveSwarm.kt, `aive_core::live`).
 */

/** A stored memory whose text a task's successful request carried (MemoryProvenance.kt), at the report's time. */
internal data class SporeUse(val task: TaskDefinitionId, val sporeId: String, val atEpochMillis: Long)

/** [from]'s output reached [to]'s successful request: a real delivery, directed toward whom it is said to. */
internal data class TransferPulse(val from: TaskDefinitionId, val to: TaskDefinitionId, val atEpochMillis: Long)

/** Where a finished task's context stands in the memory layer. */
internal enum class ContextParse {
    /** No episode of its own is banked: nothing of it is being parsed into memory (or none has been banked yet). */
    Unbanked,

    /** At least one of its episodes is still queued for consolidation: its context is not all parsed. */
    Parsing,

    /** Its episodes are banked and none is queued: all its context has been parsed into memory. */
    Parsed,
}

/** A task finished; [spores] are the web nodes made from its own work, for the tardigrades to collect. */
internal data class CompletionBurst(val task: TaskDefinitionId, val atEpochMillis: Long, val spores: Set<String>)

/** What the memory layer holds of a run: the [episodes] its tasks made and the notes [made] from those. */
internal class RunMemory(val episodes: List<HiveEpisode>, val made: List<WebHead>)

/**
 * Everything a run's records say to the light: the memories in [uses] and the deliveries ([pulses]), each in time order, the [bursts] of the
 * tasks that finished with all their context parsed, and, once the memory has been read, each task's [parses] and the web nodes [released]
 * by its own work.
 */
internal data class RunSignals(
    val uses: List<SporeUse>, val pulses: List<TransferPulse>, val bursts: List<CompletionBurst>,
    val parses: Map<TaskDefinitionId, ContextParse>, val released: Map<TaskDefinitionId, Set<String>>,
) {
    companion object {
        /** A run that has recorded nothing. */
        val None = RunSignals(emptyList(), emptyList(), emptyList(), emptyMap(), emptyMap())
    }
}

/**
 * [run]'s signals, from its usage [reports], its journal's [events] and its [memory] (null until that has been read: then no task has a parse,
 * a release or a burst). On Android and the desktop this is one call into Rust per change of the run (`aive_core::signals`, through
 * `read_run_signals` in rust/crates/aive-ffi), and if the native library cannot be loaded it throws [NativeCoreUnavailable] and does not fall back.
 */
internal expect fun runSignals(
    run: WorkflowRun, reports: List<ProviderUsageRecorded>, events: List<WorkflowEvent>, memory: RunMemory?,
): RunSignals

/** [runSignals] where the native core may be missing: the signals, or the [NativeCoreUnavailable] that stopped them, for the caller to report. */
internal fun runSignalsOrNativeFailure(
    run: WorkflowRun, reports: List<ProviderUsageRecorded>, events: List<WorkflowEvent>, memory: RunMemory?,
    read: (WorkflowRun, List<ProviderUsageRecorded>, List<WorkflowEvent>, RunMemory?) -> RunSignals = ::runSignals,
): Result<RunSignals> = try {
    Result.success(read(run, reports, events, memory))
} catch (unavailable: NativeCoreUnavailable) {
    Result.failure(unavailable)
}

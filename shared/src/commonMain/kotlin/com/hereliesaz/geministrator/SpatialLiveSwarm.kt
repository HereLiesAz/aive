package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/*
 * The live swarm's per-frame render state, as one whole (`aive_core::live::LiveState::step`, through `NativeLiveSwarm` in rust/crates/aive-ffi):
 * the beat clocks, the glow of a used memory, the motion phase and the lights. Rust keeps the clocks between frames and advances them in ONE
 * call per frame, never one per creature; this file only says what goes in (flat facts the run already holds) and what comes back. The
 * readers of the run's own records (SpatialSignals.kt: memory uses, deliveries, bursts, the context parse) stay here, since they take the
 * domain types and run once per change, not once per frame.
 */

/** What a task's status says about its light: planning, running, verifying and retrying work; completed is finished; the rest is idle. */
internal enum class SwarmPhase { Working, Completed, Idle }

/** One task as the light reads it: its status class, its own reported progress, and where its context stands in the memory layer. */
internal data class SwarmTaskFacts(val phase: SwarmPhase, val progress: Float?, val parse: ContextParse?)

/** The run as the queen's light reads it: whether the keeper has paused it, and whether it is Created or Running. */
internal data class SwarmRunFacts(val keeperPaused: Boolean, val live: Boolean)

/** [task] as the light reads it; null when there is no task. */
internal fun swarmTaskFacts(task: TaskRun?, parse: ContextParse?): SwarmTaskFacts? {
    val live = task ?: return null
    val phase = when (live.status) {
        TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying, TaskRunStatus.Retrying -> SwarmPhase.Working
        TaskRunStatus.Completed -> SwarmPhase.Completed
        else -> SwarmPhase.Idle
    }
    return SwarmTaskFacts(phase, live.progress, parse)
}

/** [run] as the queen's light reads it; null when there is no run. */
internal fun swarmRunFacts(run: WorkflowRun?): SwarmRunFacts? =
    run?.let { SwarmRunFacts(it.keeperPause != null, it.status == WorkflowRunStatus.Created || it.status == WorkflowRunStatus.Running) }

/**
 * What a frame's step is worked out from besides the time: the run's facts, each task's by its id (the id of its body), the frame and the
 * scene's tethers, and the run's uses, deliveries and bursts. [settingUp] is the hive being made (the queen beats before the run is under
 * way); [editingCopy] draws no beat; [motionScale] is the keeper's motion range.
 */
internal class SwarmWorld(
    val run: SwarmRunFacts?, val tasks: Map<String, SwarmTaskFacts>, val queenId: String,
    val frame: SpatialRenderFrame, val connections: List<SpatialConnection>,
    val uses: List<SporeUse>, val pulses: List<TransferPulse>, val bursts: List<CompletionBurst>,
    val settingUp: Boolean, val editingCopy: Boolean, val motionScale: Float,
)

/**
 * One frame of the swarm's render state. [rates] and [phases] are each beating creature's rate and beat phase by body id (the queen last),
 * [pulseRates] the rate each sender's pulses leave at, [blue] the mix of every spore a use has lit (the caller keeps the ones it holds;
 * the clerks' blue beads are placed by the network, which the frame may not draw), and [lights] the frame's lights, strongest first.
 */
internal data class SwarmSnapshot(
    val motionPhase: Float, val rates: Map<String, Float>, val phases: Map<String, Float>, val pulseRates: Map<String, Float>,
    val blue: Map<String, Float>, val lights: List<SpatialLight>,
) {
    companion object {
        /** Before the first step: nothing beats, nothing glows, the clocks at 0. */
        val Rest = SwarmSnapshot(0f, emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList())
    }
}

/**
 * The swarm's clocks, held where the native core holds them. On Android and the desktop this is `NativeLiveSwarm`
 * (`aive_core::live`): [step] is one call into Rust per frame, and if the native library cannot be loaded it throws [NativeCoreUnavailable]
 * and does not fall back. [close] releases the native handle.
 */
internal interface LiveSwarm {
    /** Advances every clock by [seconds] and returns the frame's whole render state. */
    fun step(nowEpochMillis: Long, seconds: Float, reduced: Boolean, world: SwarmWorld): SwarmSnapshot

    /** Releases the native handle. */
    fun close()
}

/** A swarm at rest. The native library is loaded at the first [LiveSwarm.step], so a missing one is reported there, once a frame, never while composing. */
internal expect fun openLiveSwarm(): LiveSwarm

/**
 * [LiveSwarm.step] where the native core may be missing: the snapshot, or the [NativeCoreUnavailable] that stopped it. The caller catches here, once
 * a frame, and reports it like a world that could not be built; there is no light worked out some other way.
 */
internal fun LiveSwarm.stepOrNativeFailure(nowEpochMillis: Long, seconds: Float, reduced: Boolean, world: SwarmWorld): Result<SwarmSnapshot> = try {
    Result.success(step(nowEpochMillis, seconds, reduced, world))
} catch (unavailable: NativeCoreUnavailable) {
    Result.failure(unavailable)
}

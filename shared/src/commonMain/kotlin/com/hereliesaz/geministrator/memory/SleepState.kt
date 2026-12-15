package com.hereliesaz.geministrator.memory

/**
 * How asleep the memory layer may be (docs/architecture/SLEEP.md), from what the app and the swarm are doing.
 *
 * - [Awake]: the app is open and the swarm is performing a run. Short-term work only.
 * - [Sleeping]: the app is open and the swarm is not performing a run.
 * - [Napping]: the app is open and the swarm is paused (a run waits on the keeper).
 * - [DeepRem]: the app is not running and a notification service is; the layer works with nothing on screen.
 */
enum class SleepState {
    Awake, Sleeping, Napping, DeepRem;

    /** Whole-bank consolidation (condensation, pair summaries, the associators) may run. */
    val allowsHeavy: Boolean get() = this != Awake

    /** The second embedding stage (MiniLM re-embedding and the links made from it) may run. */
    val allowsSecondStage: Boolean get() = this == Napping || this == DeepRem

    /** Passes that open the long-term banks across the lineage may run. */
    val allowsLongTerm: Boolean get() = this == DeepRem

    companion object {
        fun of(appRunning: Boolean, swarmRunning: Boolean, swarmPaused: Boolean): SleepState = when {
            !appRunning -> DeepRem
            swarmPaused -> Napping
            swarmRunning -> Awake
            else -> Sleeping
        }
    }
}

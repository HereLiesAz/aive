package com.hereliesaz.geministrator.memory

/**
 * How asleep the memory layer is (docs/architecture/SLEEP.md), from what the app and the swarm are doing and whether processing is left to do.
 *
 * - [Awake]: the app is open and the swarm is performing a run. Only the keeper's own banked memories are worked.
 * - [Napping]: the app is open, the swarm is not working (idle or paused), and a backlog of queued processes is left: it catches up.
 * - [Sleeping]: the app is open, the swarm is not working and the backlog is done. Heavy work is allowed, the short kind first; the long kind only
 *   once no short heavy work is left.
 * - [DeepRem]: the app is not running; a scheduled background process finishes whatever processing was left.
 */
enum class SleepState {
    Awake, Napping, Sleeping, DeepRem;

    /** The queued backlog (consolidation packets) may be worked. */
    val allowsBacklog: Boolean get() = this != Awake

    /** Heavy but short work (upkeep passes expected to take under [HEAVY_SHORT_MILLIS]) may run. */
    val allowsHeavyShort: Boolean get() = this == Sleeping || this == DeepRem

    /** Heavy and long work (long upkeep, the second embedding stage) may run, once no short heavy work is left; the caller checks that. */
    val allowsHeavyLong: Boolean get() = allowsHeavyShort

    /** Passes that open the long-term banks across the lineage may run. */
    val allowsLongTerm: Boolean get() = this == DeepRem

    companion object {
        /** Work expected to take longer than this is heavy and long. */
        const val HEAVY_SHORT_MILLIS: Long = 30_000L

        fun of(appRunning: Boolean, swarmWorking: Boolean, backlogPending: Boolean): SleepState = when {
            !appRunning -> DeepRem
            swarmWorking -> Awake
            backlogPending -> Napping
            else -> Sleeping
        }
    }
}

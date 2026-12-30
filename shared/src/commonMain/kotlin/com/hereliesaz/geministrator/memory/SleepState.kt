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

    /** Heavy and long work (long upkeep, the second embedding stage, the mycelial layout) may run, once no short heavy work is left; the caller checks that. */
    val allowsHeavyLong: Boolean get() = allowsHeavyShort

    /** Passes that open the long-term banks across the lineage, and merge what overlaps between them, may run. */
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

/** What processing is left when the app is about to close or has closed: the input to deep REM's scheduled background process. */
data class PendingSleepWork(
    /** Queued consolidation packets (chat and context not yet made into short-term memories' final form). */
    val backlogPackets: Int,
    /** Banks waiting for upkeep that is expected to be short / long. */
    val heavyShortBanks: Int,
    val heavyLongBanks: Int,
    /** Memories the second embedding stage has not yet vectored (0 when there is no second stage). */
    val secondStageMemories: Int = 0,
    /** Banks with memories but no saved mycelial layout (the network's model, made in sleep). */
    val banksWithoutLayout: Int = 0,
    /** Workflows whose lineage's banks have changed since deep REM last consolidated across them. */
    val lineagesToConsolidate: Int = 0,
) {
    val any: Boolean
        get() = backlogPackets > 0 || heavyShortBanks > 0 || heavyLongBanks > 0 || secondStageMemories > 0 || banksWithoutLayout > 0 ||
            lineagesToConsolidate > 0

    /**
     * Whether a background process should be scheduled to finish this work: any is left. Backlog and short heavy work are asked for soon; long
     * heavy work waits for the device to be charging and idle, since it is the part that costs the battery.
     */
    fun schedule(): DeepRemSchedule? = when {
        backlogPackets > 0 || heavyShortBanks > 0 -> DeepRemSchedule(requiresChargingAndIdle = false)
        any -> DeepRemSchedule(requiresChargingAndIdle = true)
        else -> null
    }
}

/** When the background process may run. */
data class DeepRemSchedule(val requiresChargingAndIdle: Boolean)

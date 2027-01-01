package com.hereliesaz.geministrator.memory

import kotlin.math.roundToInt

/*
 * The keeper's memory settings that an agent queen may set (docs/architecture/REWARD_LEARNING.md, "Her authority as built").
 * Their names and bounds are in `aive-queen/src/authority.rs`. She writes the settings themselves, so what she sets shows
 * where the keeper sets it, and the later of the two stands. The switch that lets creatures sort memory spends tokens, and
 * which engine does a stage is a model choice: neither is here.
 */

internal const val MEMORY_LIKENESS_VALUE = "memory.likenessPercent"
internal const val MEMORY_PACKET_ITEMS_VALUE = "memory.packetItems"
internal const val MEMORY_PACKET_CHARS_VALUE = "memory.packetChars"
internal const val MEMORY_ATTEMPTS_VALUE = "memory.attempts"
internal const val MEMORY_ATTENTION_VALUE = "memory.attentionPercent"
internal const val MEMORY_HABIT_RUNS_VALUE = "memory.habitRuns"
internal const val MEMORY_HABIT_SHARE_VALUE = "memory.habitSharePercent"
internal const val MEMORY_HABIT_WINDOW_VALUE = "memory.habitWindow"

private fun percent(of: Double): Int = (of * 100).roundToInt()

/** Each of these settings as it stands, by name. */
internal fun MemoryLayerSettings.memoryValues(): Map<String, Int> = mapOf(
    MEMORY_LIKENESS_VALUE to percent(policy.likenessThreshold.toDouble()),
    MEMORY_PACKET_ITEMS_VALUE to policy.maxPacketItems,
    MEMORY_PACKET_CHARS_VALUE to policy.maxPacketChars,
    MEMORY_ATTEMPTS_VALUE to policy.maxAttempts,
    MEMORY_ATTENTION_VALUE to percent(attentionLevel.toDouble()),
    MEMORY_HABIT_RUNS_VALUE to habitFormation.minRuns,
    MEMORY_HABIT_SHARE_VALUE to percent(habitFormation.minSkeletonShare),
    MEMORY_HABIT_WINDOW_VALUE to habitFormation.runsPerClass,
)

/** These settings with [name] at [number]. Throws for a name that is none of them. */
internal fun MemoryLayerSettings.withMemoryValue(name: String, number: Int): MemoryLayerSettings = when (name) {
    MEMORY_LIKENESS_VALUE -> copy(policy = policy.copy(likenessThreshold = number / 100f))
    MEMORY_PACKET_ITEMS_VALUE -> copy(policy = policy.copy(maxPacketItems = number))
    MEMORY_PACKET_CHARS_VALUE -> copy(policy = policy.copy(maxPacketChars = number))
    MEMORY_ATTEMPTS_VALUE -> copy(policy = policy.copy(maxAttempts = number))
    MEMORY_ATTENTION_VALUE -> copy(attentionLevel = number / 100f)
    MEMORY_HABIT_RUNS_VALUE -> copy(habitFormation = habitFormation.copy(minRuns = number))
    MEMORY_HABIT_SHARE_VALUE -> copy(habitFormation = habitFormation.copy(minSkeletonShare = number / 100.0))
    MEMORY_HABIT_WINDOW_VALUE -> copy(habitFormation = habitFormation.copy(runsPerClass = number))
    else -> throw IllegalArgumentException("There is no such memory value.")
}

/** The memory settings as the queen reaches them. */
internal interface MemoryValuePort {
    fun named(): Map<String, Int>

    /** Sets one and has it take hold. */
    suspend fun set(name: String, number: Int)
}

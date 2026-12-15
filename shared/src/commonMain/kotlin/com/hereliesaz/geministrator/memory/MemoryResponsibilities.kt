package com.hereliesaz.geministrator.memory

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Ongoing responsibilities for idle consolidation: what to review, how often, and the most work a
 * single run may do. Pure data plus a decision; nothing here runs the review. A responsibility never
 * becomes due while the memory layer is [SleepState.Awake], and heavy ones wait for the sleep states
 * that allow heavy work, so they sit behind the same rules as the rest of the drain
 * (docs/architecture/SLEEP.md). A review reads and proposes; it must not merge or discard banked
 * memories or resolve contradictions (those rules are unchanged).
 */
@Serializable
data class MemoryResponsibility(
    val id: String,
    /** What is reviewed, in words a Keeper reads, e.g. "habits with open contrasts". */
    val description: String,
    val intervalMillis: Long,
    /** The most work units (items examined) one run may spend. */
    val budgetUnits: Int,
    val heavy: Boolean = false,
    val lastRunAtEpochMillis: Long? = null,
    val lastUnitsSpent: Int = 0,
) {
    init {
        require(id.matches(Regex("[a-z][a-z0-9.-]{0,63}")))
        require(description.isNotBlank() && description.length <= 200)
        require(intervalMillis >= MIN_INTERVAL_MILLIS) { "interval below the minimum" }
        require(budgetUnits in 1..MAX_BUDGET_UNITS)
    }

    companion object {
        const val MIN_INTERVAL_MILLIS = 60_000L
        const val MAX_BUDGET_UNITS = 10_000
    }
}

sealed interface ResponsibilityDecision {
    data class Run(val responsibility: MemoryResponsibility, val budgetUnits: Int) : ResponsibilityDecision
    data class Wait(val reason: String) : ResponsibilityDecision
}

object MemoryResponsibilityScheduler {
    /**
     * The most overdue responsibility that may run now, with its budget capped by [unitsAvailable]
     * (the caller's remaining idle budget). Never during Awake; heavy ones need [SleepState.allowsHeavyShort].
     */
    fun decide(
        all: List<MemoryResponsibility>,
        sleep: SleepState,
        now: Long,
        unitsAvailable: Int,
    ): ResponsibilityDecision {
        if (sleep == SleepState.Awake) return ResponsibilityDecision.Wait("awake: the swarm is working")
        if (unitsAvailable <= 0) return ResponsibilityDecision.Wait("no idle budget left")
        val due = all.filter { r ->
            (!r.heavy || sleep.allowsHeavyShort) &&
                (r.lastRunAtEpochMillis?.let { now - it >= r.intervalMillis } ?: true)
        }
        // Never-run first, then the longest overdue; id breaks ties.
        val pick = due.sortedWith(
            compareBy<MemoryResponsibility> { it.lastRunAtEpochMillis != null }
                .thenBy { it.lastRunAtEpochMillis?.let { last -> last + it.intervalMillis } ?: 0L }
                .thenBy { it.id },
        ).firstOrNull() ?: return ResponsibilityDecision.Wait("nothing is due")
        return ResponsibilityDecision.Run(pick, minOf(pick.budgetUnits, unitsAvailable))
    }
}

@Serializable
private data class ResponsibilityState(val responsibilities: List<MemoryResponsibility> = emptyList())

/** Bounded persisted set of responsibilities. A failed save never fails the caller; unreadable state loads empty. */
class MemoryResponsibilityLedger(
    private val load: () -> String?,
    private val save: (String) -> Unit,
) {
    private var items: List<MemoryResponsibility> = load()
        ?.let { runCatching { json.decodeFromString(ResponsibilityState.serializer(), it).responsibilities }.getOrNull() }
        .orEmpty().take(MAX)

    val all: List<MemoryResponsibility> get() = items

    /** Adds or replaces by id (keeping the last-run record of an existing one). False if the ledger is full. */
    fun define(r: MemoryResponsibility): Boolean {
        val existing = items.firstOrNull { it.id == r.id }
        if (existing == null && items.size >= MAX) return false
        val next = existing?.let { r.copy(lastRunAtEpochMillis = it.lastRunAtEpochMillis, lastUnitsSpent = it.lastUnitsSpent) } ?: r
        items = items.filter { it.id != r.id } + next
        persist()
        return true
    }

    fun recordRun(id: String, atEpochMillis: Long, unitsSpent: Int) {
        if (items.none { it.id == id }) return
        items = items.map { if (it.id == id) it.copy(lastRunAtEpochMillis = atEpochMillis, lastUnitsSpent = unitsSpent.coerceAtLeast(0)) else it }
        persist()
    }

    private fun persist() {
        runCatching { save(json.encodeToString(ResponsibilityState.serializer(), ResponsibilityState(items))) }
    }

    companion object {
        const val MAX = 32
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}

package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.memory.procedural.ReplayLedgerState
import com.hereliesaz.geministrator.memory.procedural.ReplayStatus
import com.hereliesaz.geministrator.runCatchingCancellable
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
    private val erase: () -> Unit = {},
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

    /** Erases every responsibility and its stored record; the caller defines the defaults again. */
    fun clear() {
        items = emptyList()
        runCatching { erase() }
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

/**
 * Runs the one responsibility that is due. [actions] maps a responsibility id to its work, which is given
 * the unit budget and returns the units it spent. A ledger id with no action is skipped (never picked), and
 * an action that throws is marked as run, so a failing review cannot loop. Cancellation propagates.
 */
class MemoryResponsibilityRunner(
    private val ledger: MemoryResponsibilityLedger,
    private val actions: Map<String, suspend (budgetUnits: Int) -> Int>,
    private val nowEpochMillis: () -> Long,
    private val onFailure: (id: String, failure: Throwable) -> Unit = { _, _ -> },
) {
    /** True when a responsibility ran (even if it failed). */
    suspend fun runOne(sleep: SleepState, unitsAvailable: Int): Boolean {
        val known = ledger.all.filter { it.id in actions }
        val decision = MemoryResponsibilityScheduler.decide(known, sleep, nowEpochMillis(), unitsAvailable)
        val run = decision as? ResponsibilityDecision.Run ?: return false
        val id = run.responsibility.id
        val spent = runCatchingCancellable { actions.getValue(id)(run.budgetUnits) }
            .onFailure { f -> onFailure(id, f) }
            .getOrDefault(0)
        ledger.recordRun(id, nowEpochMillis(), spent.coerceIn(0, run.budgetUnits))
        return true
    }
}

object MemoryResponsibilityDefaults {
    const val HABIT_REVIEW = "habit-review"
    const val RECOLLECTION_LINK = "memory-recollection-link"
    const val MEMORY_SORT = "memory-sort"
    const val PROCEDURE_REVIEW = "procedure-review"
    const val SEMANTIC_ASSOCIATOR = "semantic-associator"

    val all: List<MemoryResponsibility> = listOf(
        MemoryResponsibility(HABIT_REVIEW, "replay habits the keeper switched off, or whose count restarted after a decline", intervalMillis = 3_600_000L, budgetUnits = 200),
        MemoryResponsibility(RECOLLECTION_LINK, "link memories recalled together in consolidated sessions", intervalMillis = 1_800_000L, budgetUnits = 500),
        MemoryResponsibility(MEMORY_SORT, "idle creatures weigh a few notes by how relevant their own role finds them (only when the keeper switched it on)", intervalMillis = 1_800_000L, budgetUnits = MemorySortPlanner.MAX_PER_PASS),
        MemoryResponsibility(PROCEDURE_REVIEW, "habits checked against their own receipts: open contrasts, failed or turned-back uses, uses nobody reviewed (stated as facts in the journal)", intervalMillis = 3_600_000L, budgetUnits = 200),
        MemoryResponsibility(SEMANTIC_ASSOCIATOR, "link memories whose meaning is close, when the better embedding model is installed (skipped otherwise)", intervalMillis = 3_600_000L, budgetUnits = 200, heavy = true),
    )

    /** Defines any default that is missing; an existing one (and its last-run record) is left alone. */
    fun ensure(ledger: MemoryResponsibilityLedger) {
        all.filter { d -> ledger.all.none { it.id == d.id } }.forEach(ledger::define)
    }
}

/** Reads the replay ledger and says what the Keeper should look at. It changes nothing. */
object HabitReview {
    /** The text habits the keeper switched off, and those whose count restarted after a decline and has not yet reached the minimum again; facts to look at, not rulings. */
    fun flagged(state: ReplayLedgerState): List<String> =
        state.habits.filter { it.status != ReplayStatus.Active || it.lastDeclineAtEpochMillis != null }
            .map { "${it.ref} (${if (it.status == ReplayStatus.Revoked) "switched off by the keeper" else "${it.declines} declined"}${it.reason?.let { r -> ": $r" } ?: ""})" }

    fun note(flagged: List<String>): String? =
        flagged.takeIf { it.isNotEmpty() }?.let { "Habits awaiting the Keeper: ${it.size}. " + it.take(5).joinToString("; ") }?.take(500)
}

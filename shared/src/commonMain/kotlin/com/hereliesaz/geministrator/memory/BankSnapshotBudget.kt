package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One budget for the decoded copies of banks the Kotlin readers hold (docs/architecture/BOUNDED_MEMORY.md). It holds the latest snapshot read of
 * each physical bank ([bankSnapshot]): the one decoded copy of a bank that the consolidators' reads and the screen share, advanced by the rows
 * added since ([MemoryStore.readSince]); a store holds no copy of its own. A held snapshot is a derived cache, not memory: dropping one deletes
 * nothing, the next read decodes the bank again. Past [maxMemories] the least recently used snapshots are dropped, never the one just read.
 *
 * Recall holds nothing here: it is Rust's, over the banks' files, with its own process-wide index budget.
 */
class BankSnapshotBudget(
    /** How many memories the held snapshots may cover in all; [Long.MAX_VALUE] holds everything. */
    val maxMemories: Long = DEFAULT_MAX_MEMORIES,
) {
    init { require(maxMemories > 0) { "A bank snapshot budget must allow at least one memory" } }

    private val mutex = Mutex()

    /** The latest snapshot read of each physical bank, least recently used first; each is counted once. */
    private val snapshots = LinkedHashMap<Any, MemorySnapshot>()

    /** One gate per bank, so two reads of one bank are one decode and reads of different banks go on together. */
    private val gates = HashMap<Any, Mutex>()

    /** How many times a snapshot was dropped to stay within the budget (diagnostics and tests). */
    var evictions: Int = 0
        private set

    /**
     * [identity]'s bank as it is now: [load] is given the snapshot held from the last read of it (null when none) and returns the current one, so
     * it reads only what was added since ([MemoryStore.readSince]). The result is held, counted once under the budget, until the budget needs the
     * room. Reads of one bank are one at a time; reads of different banks are not.
     */
    internal suspend fun bankSnapshot(identity: Any, load: suspend (previous: MemorySnapshot?) -> MemorySnapshot): MemorySnapshot {
        val gate = mutex.withLock { gates.getOrPut(identity) { Mutex() } }
        return gate.withLock {
            val previous = mutex.withLock { snapshots[identity] }
            val current = load(previous)
            mutex.withLock {
                snapshots.remove(identity)
                snapshots[identity] = current
                trimSnapshots(identity)
            }
            current
        }
    }

    /** Drops the least recently used bank snapshots until they fit; never [keep]'s. */
    private fun trimSnapshots(keep: Any?) {
        var total = snapshots.values.sumOf { it.nodes.size.toLong() }
        val iterator = snapshots.entries.iterator()
        while (total > maxMemories && iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key == keep) continue
            total -= entry.value.nodes.size
            iterator.remove()
            evictions++
        }
    }

    /** Drops every held snapshot (a settings change rebuilds the layers): the budget must not keep them alive. */
    internal suspend fun dropAll() {
        mutex.withLock { snapshots.clear() }
    }

    /** How many memories the held bank snapshots cover in all, each bank once (tests and diagnostics). */
    suspend fun heldSnapshotMemories(): Long = mutex.withLock { snapshots.values.sumOf { it.nodes.size.toLong() } }

    /** How many banks have a snapshot held (tests and diagnostics). */
    suspend fun heldSnapshotCount(): Int = mutex.withLock { snapshots.size }

    companion object {
        /**
         * The default: roughly forty banks of 1,500 memories. Large enough that an ordinary fan-out never rebuilds, small enough to bound the heap.
         * The app can raise it, or pass [Long.MAX_VALUE] for none.
         */
        const val DEFAULT_MAX_MEMORIES: Long = 60_000L
    }
}

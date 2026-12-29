package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One budget for the decoded copies of banks the Kotlin readers hold (docs/architecture/BOUNDED_MEMORY.md). It holds the latest snapshot read of
 * each physical bank ([bankSnapshot]): the one decoded copy of a bank that the consolidators' reads and the screen share, advanced by the rows
 * added since ([MemoryStore.readSince]); a store holds no copy of its own. A held snapshot is a derived cache, not memory: dropping one deletes
 * nothing, the next read decodes the bank again. Past [maxSize] the least recently used snapshots are dropped, never the one just read.
 *
 * Recall holds nothing here: it is Rust's, over the banks' files, with its own process-wide index budget.
 */
class BankSnapshotBudget(
    /** How much the held snapshots may come to in all ([snapshotSize]); [Long.MAX_VALUE] holds everything. */
    val maxSize: Long = DEFAULT_MAX_SIZE,
) {
    init { require(maxSize > 0) { "A bank snapshot budget must allow something to be held" } }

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
        val sizes = snapshots.mapValues { (_, snapshot) -> snapshotSize(snapshot) }
        var total = sizes.values.sum()
        val iterator = snapshots.entries.iterator()
        while (total > maxSize && iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key == keep) continue
            total -= sizes.getValue(entry.key)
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
        /** The default: several of the longest chats and their links. The app can raise it, or pass [Long.MAX_VALUE] for none. */
        const val DEFAULT_MAX_SIZE: Long = 16L * 1024 * 1024

        /** What a record costs besides its text (its ids and links). */
        private const val RECORD_SIZE = 256L

        /** About what [snapshot] comes to: the characters of every episode, section and memory, and a fixed cost for each record. */
        internal fun snapshotSize(snapshot: MemorySnapshot): Long =
            snapshot.episodes.sumOf { e -> e.userPrompt.length.toLong() + e.chunks.sumOf { it.text.length.toLong() } } +
                snapshot.sections.sumOf { it.text.length.toLong() } +
                snapshot.nodes.sumOf { it.text.length.toLong() } +
                snapshot.tagged.sumOf { tag -> RECORD_SIZE + tag.memories.keys.sumOf { it.length.toLong() } } +
                RECORD_SIZE * (snapshot.episodes.size + snapshot.sections.size + snapshot.nodes.size + snapshot.edges.size)
    }
}

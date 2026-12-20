package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One budget for every recall index the app holds (docs/architecture/BOUNDED_MEMORY.md). A recall index is a derived cache, not memory:
 * dropping one deletes nothing and changes no recall result, the next recall of that bank builds it again. The budget counts the memories
 * the held indexes cover, each PHYSICAL bank once however many lineage views and read-only readers share its index, and past [maxMemories]
 * drops the least recently used tool's view whole, never the one being used; a bank's index is freed when no held view reads it.
 *
 * This replaces "at most four read-only tools", which bounded the number of banks and not their size, left every workflow layer's lineage
 * index unbounded, and thrashed (rebuilt every index on each recall) once a recall reached more than four banks.
 *
 * The same budget holds the latest snapshot read of each physical bank ([bankSnapshot]): the one decoded copy of a bank that recall's index, the
 * consolidators' reads and the screen share, advanced by the rows added since ([MemoryStore.readSince]) and never kept past the budget; a store
 * holds no copy of its own.
 *
 * It only ever drops what the tools hold; it is not a limit on what recall reads. Every retained bank still takes part in recall.
 * The "generations reach" setting ([GraphMemoryTool]'s `generationsReach`) bounds what a tool holds here to its nearest banks; the rest are read for the call
 * and let go ([letGo]), and recall reads every bank all the same.
 */
class RecallIndexBudget(
    /** How many memories the held recall indexes may cover in all; [Long.MAX_VALUE] holds everything. */
    val maxMemories: Long = DEFAULT_MAX_MEMORIES,
) {
    init { require(maxMemories > 0) { "A recall index budget must allow at least one memory" } }

    private val mutex = Mutex()
    /** Tools holding a view, least recently used first, with the bank indexes it reads. Identity keys: a tool has no equality of its own. */
    private val held = LinkedHashMap<GraphMemoryTool, List<BankRecall>>()

    /** Serializes find-or-build of a bank's index, so two tools that need the same bank at once build it once. */
    private val buildMutex = Mutex()
    /** Banks built and not yet part of a held view (the building tool has not finished): another tool needing the bank finds it here. Cleared at the next [touch]. */
    private val fresh = ArrayList<BankRecall>()

    /** The latest snapshot read of each physical bank, least recently used first; each is counted once, and a bank a held view reads is not counted again. */
    private val snapshots = LinkedHashMap<Any, MemorySnapshot>()
    /** One gate per bank, so two reads of one bank are one decode and reads of different banks go on together. */
    private val gates = HashMap<Any, Mutex>()

    /** How many times a tool's indexes were dropped to stay within the budget (diagnostics and tests). */
    var evictions: Int = 0
        private set

    /** The distinct banks the held views read, each once: what is alive, and what the budget counts. */
    private fun distinctBanks(): Set<BankRecall> {
        val all = HashSet<BankRecall>()
        held.values.forEach { all += it }
        return all
    }

    private fun total(): Long = distinctBanks().sumOf { it.snapshot.nodes.size.toLong() }

    /**
     * The index of the bank [identity] at [revision]: the one a held view (or a tool still building) already has, else [build]'s. Never two builds of
     * one bank at once; a bank another tool is using is not indexed again.
     */
    internal suspend fun sharedBank(identity: Any, revision: Long, build: suspend () -> BankRecall): BankRecall = buildMutex.withLock {
        heldBank(identity, revision) ?: build().also { built -> mutex.withLock { fresh += built } }
    }

    /** The index of the bank [identity] at [revision] that a held view (or a tool still building) already has, or null; nothing is built. */
    internal suspend fun heldBank(identity: Any, revision: Long): BankRecall? = mutex.withLock {
        fresh.firstOrNull { it.identity == identity && it.revision == revision }
            ?: held.values.asSequence().flatten().firstOrNull { it.identity == identity && it.revision == revision }
    }

    /** The newest index of the bank [identity] that a held view (or a tool still building) has, at any revision, or null: what a changed bank is advanced from ([BankRecall.advanced]). */
    internal suspend fun latestBank(identity: Any): BankRecall? = mutex.withLock {
        (fresh.asSequence() + held.values.asSequence().flatten()).filter { it.identity == identity }.maxByOrNull { it.revision }
    }

    /**
     * Records that [tool] holds a view over [parts] and returns the tools whose views must now be dropped (never [tool]). The caller
     * drops them outside this call and outside any lock of its own, so two tools can never wait on each other.
     */
    internal suspend fun touch(tool: GraphMemoryTool, parts: List<BankRecall>): List<GraphMemoryTool> = mutex.withLock {
        held.remove(tool)
        held[tool] = parts
        fresh.clear()
        val victims = ArrayList<GraphMemoryTool>()
        val iterator = held.entries.iterator()
        while (total() > maxMemories && iterator.hasNext()) {
            val (candidate, _) = iterator.next()
            if (candidate === tool) break
            iterator.remove()
            victims += candidate
            evictions++
        }
        trimSnapshots(null)
        victims
    }

    /**
     * [identity]'s bank as it is now: [load] is given the snapshot held from the last read of it (null when none) and returns the current one, so
     * it reads only what was added since ([MemoryStore.readSince]). The result is held, counted once under the budget, until the budget needs the
     * room; a held view's index shares it. Reads of one bank are one at a time; reads of different banks are not.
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

    /** Drops the least recently used bank snapshots that no held view reads until the held views and the snapshots fit; never [keep]'s. */
    private fun trimSnapshots(keep: Any?) {
        val read = HashSet<Any>()
        var total = 0L
        distinctBanks().forEach { bank -> read += bank.identity; total += bank.snapshot.nodes.size }
        snapshots.forEach { (identity, snapshot) -> if (identity !in read) total += snapshot.nodes.size }
        val iterator = snapshots.entries.iterator()
        while (total > maxMemories && iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key == keep || entry.key in read) continue
            total -= entry.value.nodes.size
            iterator.remove()
        }
    }

    /** Lets go of the held snapshots of [identities] that no held view reads (banks beyond a generations reach, read for one call); a snapshot a held view reads stays. */
    internal suspend fun letGo(identities: Collection<Any>) {
        mutex.withLock {
            val read = distinctBanks().mapTo(HashSet()) { it.identity }
            identities.forEach { if (it !in read) snapshots.remove(it) }
        }
    }

    /** [tool] holds no index any more (it was dropped, or the tool itself was discarded). */
    internal suspend fun release(tool: GraphMemoryTool) { mutex.withLock { held.remove(tool); trimSnapshots(null) } }

    /** Drops every held index, for tools that are being discarded (a settings change rebuilds the layers): the budget must not keep them alive. */
    internal suspend fun dropAll() {
        val tools = mutex.withLock { held.keys.toList().also { held.clear(); fresh.clear(); trimSnapshots(null) } }
        tools.forEach { it.dropIndexes() }
    }

    /** The bank snapshots the held views read, one per distinct bank: what is alive now. Tests and diagnostics. */
    internal suspend fun heldSnapshots(): List<MemorySnapshot> = mutex.withLock { distinctBanks().map { it.snapshot } }

    /** How many memories the held indexes cover in all, each bank once. */
    suspend fun heldMemories(): Long = mutex.withLock { total() }

    /** How many memories the held bank snapshots cover in all, each bank once, whether or not a held index reads it (tests and diagnostics). */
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

/**
 * Test and measurement hook: told of every physical bank's recall index that is built (the bank's snapshot it covers and the index itself). Null (the default) costs one read of a field.
 * Counts are deterministic, unlike time.
 */
internal object MemoryIndexProbe {
    @kotlin.concurrent.Volatile
    var onBuild: ((snapshot: MemorySnapshot, index: Any) -> Unit)? = null
}

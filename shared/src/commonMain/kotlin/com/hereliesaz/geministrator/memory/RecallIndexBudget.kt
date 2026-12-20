package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One budget for every recall index the app holds (docs/architecture/BOUNDED_MEMORY.md). A recall index is a derived cache, not memory:
 * dropping one deletes nothing and changes no recall result, the next recall of that bank builds it again. The budget counts the memories
 * the held indexes cover, and past [maxMemories] drops the least recently used tool's indexes whole, never the one being used.
 *
 * This replaces "at most four read-only tools", which bounded the number of banks and not their size, left every workflow layer's lineage
 * index unbounded, and thrashed (rebuilt every index on each recall) once a recall reached more than four banks.
 *
 * It only ever drops what the tools hold; it is not a limit on what recall reads. Every retained bank still takes part in recall.
 * A later "generations reach" setting would lower [maxMemories]'s pressure by reading fewer banks; it needs nothing from this class.
 */
class RecallIndexBudget(
    /** How many memories the held recall indexes may cover in all; [Long.MAX_VALUE] holds everything. */
    val maxMemories: Long = DEFAULT_MAX_MEMORIES,
) {
    init { require(maxMemories > 0) { "A recall index budget must allow at least one memory" } }

    private class Held(val memories: Int, val snapshot: MemorySnapshot)

    private val mutex = Mutex()
    /** Tools holding an index, least recently used first. Identity keys: a tool has no equality of its own. */
    private val held = LinkedHashMap<GraphMemoryTool, Held>()

    /** How many times a tool's indexes were dropped to stay within the budget (diagnostics and tests). */
    var evictions: Int = 0
        private set

    /**
     * Records that [tool] holds an index over [snapshot] and returns the tools whose indexes must now be dropped (never [tool]). The caller
     * drops them outside this call and outside any lock of its own, so two tools can never wait on each other.
     */
    internal suspend fun touch(tool: GraphMemoryTool, snapshot: MemorySnapshot, memories: Int): List<GraphMemoryTool> = mutex.withLock {
        held.remove(tool)
        held[tool] = Held(memories, snapshot)
        var total = held.values.sumOf { it.memories.toLong() }
        val victims = ArrayList<GraphMemoryTool>()
        val iterator = held.entries.iterator()
        while (total > maxMemories && iterator.hasNext()) {
            val (candidate, entry) = iterator.next()
            if (candidate === tool) break
            total -= entry.memories
            iterator.remove()
            victims += candidate
            evictions++
        }
        victims
    }

    /** [tool] holds no index any more (it was dropped, or the tool itself was discarded). */
    internal suspend fun release(tool: GraphMemoryTool) { mutex.withLock { held.remove(tool) } }

    /** Drops every held index, for tools that are being discarded (a settings change rebuilds the layers): the budget must not keep them alive. */
    internal suspend fun dropAll() {
        val tools = mutex.withLock { held.keys.toList().also { held.clear() } }
        tools.forEach { it.dropIndexes() }
    }

    /** The snapshots the held indexes cover, one per tool: what is alive now. Tests and diagnostics. */
    internal suspend fun heldSnapshots(): List<MemorySnapshot> = mutex.withLock { held.values.map { it.snapshot } }

    /** How many memories the held indexes cover in all. */
    suspend fun heldMemories(): Long = mutex.withLock { held.values.sumOf { it.memories.toLong() } }

    companion object {
        /**
         * The default: roughly forty banks of 1,500 memories. Large enough that an ordinary fan-out never rebuilds, small enough to bound the heap.
         * The app can raise it, or pass [Long.MAX_VALUE] for none.
         */
        const val DEFAULT_MAX_MEMORIES: Long = 60_000L
    }
}

/**
 * Test and measurement hook: told of every whole-snapshot recall index that is built (the snapshot it covers and the index itself). Null (the default) costs one read of a field.
 * Counts are deterministic, unlike time.
 */
internal object MemoryIndexProbe {
    @kotlin.concurrent.Volatile
    var onBuild: ((snapshot: MemorySnapshot, index: Any) -> Unit)? = null
}

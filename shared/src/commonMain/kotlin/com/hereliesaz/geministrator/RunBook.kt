package com.hereliesaz.geministrator

/**
 * What the runtime keeps in memory per run (the queen's research, what she found missing, the hive's signs, its blockers, her dispute notes):
 * the newest [keep] runs, oldest dropped first. Every read and write holds one lock, because these were plain maps written from several
 * coroutines on `Dispatchers.Default` outside the runtime's mutex, and two writers could corrupt one and make a note vanish without a trace.
 * Values are replaced whole, never edited, so a value read here is safe to use after the lock is let go.
 */
internal class RunBook<V>(private val keep: Int = 32) {
    private val map = LinkedHashMap<String, V>()

    operator fun get(runId: String): V? = withPlatformLock(this) { map[runId] }

    operator fun contains(runId: String): Boolean = withPlatformLock(this) { runId in map }

    /** Keeps [value] for [runId], and drops the oldest runs past the limit. */
    fun remember(runId: String, value: V) {
        withPlatformLock(this) {
            map[runId] = value
            while (map.size > keep) map.remove(map.keys.first())
        }
    }

    /** Keeps [value] only if nothing is kept for [runId] yet. */
    fun rememberIfAbsent(runId: String, value: V) {
        withPlatformLock(this) {
            if (runId !in map) remember(runId, value)
        }
    }

    /** Replaces what is kept for [runId] with [change] of it, in one step no other writer can interleave. */
    fun update(runId: String, change: (V?) -> V) {
        withPlatformLock(this) { remember(runId, change(map[runId])) }
    }

    /** A copy of everything kept, for writing out. */
    fun snapshot(): Map<String, V> = withPlatformLock(this) { LinkedHashMap(map) }
}

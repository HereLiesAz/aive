package com.hereliesaz.geministrator.memory

/**
 * A map that keeps at most [max] entries and drops the least recently used one past that. It holds derived caches only (nothing in it
 * is the memory itself), so a dropped entry is rebuilt on demand and no result changes. Not thread-safe: callers hold their own lock.
 */
internal class RecentlyUsedMap<K, V>(private val max: Int) {
    private val map = LinkedHashMap<K, V>()

    init {
        require(max >= 1) { "A cache keeps at least one entry" }
    }

    val size: Int get() = map.size

    operator fun get(key: K): V? {
        val value = map.remove(key) ?: return null
        map[key] = value
        return value
    }

    operator fun set(key: K, value: V) {
        map.remove(key)
        map[key] = value
        while (map.size > max) map.remove(map.keys.first())
    }

    inline fun getOrPut(key: K, make: () -> V): V {
        get(key)?.let { return it }
        val made = make()
        set(key, made)
        return made
    }

    fun remove(key: K): V? = map.remove(key)

    fun clear() = map.clear()
}

package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecentlyUsedMapTest {
    @Test
    fun dropsTheLeastRecentlyUsedPastTheBoundAndKeepsWhatWasRead() {
        val map = RecentlyUsedMap<String, Int>(2)
        map["a"] = 1
        map["b"] = 2
        assertEquals(1, map["a"]) // a is now the newest
        map["c"] = 3
        assertNull(map["b"])
        assertEquals(1, map["a"])
        assertEquals(3, map["c"])
        assertEquals(2, map.size)
        assertEquals(9, map.getOrPut("d") { 9 })
        assertEquals(2, map.size)
        map.clear()
        assertEquals(0, map.size)
    }
}

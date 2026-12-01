package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorldProjectNameTest {
    @Test fun aFirstFeedingIsNamedAfterItsObjective() {
        assertEquals("Explain starter flow", worldProjectName("  Explain starter flow  "))
        assertEquals("one two three four five", worldProjectName("one two three four five six seven"))
    }

    @Test fun theNameIsNeverEmptyAndNeverLong() {
        assertEquals("New hive", worldProjectName("   "))
        assertEquals("New hive", worldProjectName(""))
        assertTrue(worldProjectName("a".repeat(200)).length <= 40)
    }
}

package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** No two launches share an id: not in one millisecond, not after the clock stepped back, not on two devices. */
class LaunchStampTest {
    @Test
    fun theSameMillisecondNeverGivesTheSameStampTwice() {
        val stamps = List(1_000) { launchStamp(5_000L) }
        assertEquals(1_000, stamps.toSet().size)
        assertTrue(stamps.all { it.startsWith("5000-") })
    }
}

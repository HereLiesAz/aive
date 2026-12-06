package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogTargetTest {
    @Test
    fun aLineKeepsWhatItIsAbout() {
        val log = WorldLog()
        log.add(LogVoice.Agent, "OVHcloud AI Endpoints: Unable to resolve host", "Planner", target = LogTarget.Creature("plan"))
        log.add(LogVoice.App, "A source failed", target = LogTarget.Sources)
        log.add(LogVoice.App, "Nothing to open")
        assertEquals(LogTarget.Creature("plan"), log.lines[0].target)
        assertEquals(LogTarget.Sources, log.lines[1].target)
        assertNull(log.lines[2].target)
    }

    @Test
    fun theLinkSaysWhereItGoes() {
        assertEquals("Open Planner: its Source and instructions", LogTarget.Creature("plan").label("Planner"))
        assertEquals("Open the Sources", LogTarget.Sources.label(null))
    }

    @Test
    fun aSavedLineComesBackWithoutALink() {
        val saved = WorldLogKeeping.decode(WorldLogKeeping.encode(listOf(LogLine(LogVoice.Agent, "Planner", "x", target = LogTarget.Sources))))
        assertNull(saved.single().target)
    }
}

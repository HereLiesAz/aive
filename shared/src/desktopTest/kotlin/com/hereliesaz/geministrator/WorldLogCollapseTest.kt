package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorldLogCollapseTest {
    private fun log(): WorldLog = WorldLog().also { var t = 100L; it.clock = { t++ } }

    @Test
    fun theSameLineSaidAgainRightAfterItselfBecomesOneLineWithACount() {
        val log = log()
        log.add(LogVoice.App, "Installing Claude Code")
        log.add(LogVoice.App, "Installing Claude Code")
        log.add(LogVoice.App, "Installing Claude Code")
        val line = log.lines.single()
        assertEquals(3, line.count)
        assertEquals(102L, line.atEpochMillis, "the latest stamp is kept")
    }

    @Test
    fun aDifferentLineBetweenKeepsTheRepeatsApartUnlessItIsSaidOnce() {
        val log = log()
        log.add(LogVoice.App, "A")
        log.add(LogVoice.App, "B")
        log.add(LogVoice.App, "A")
        assertEquals(listOf("A", "B", "A"), log.lines.map { it.text })
        val once = log()
        once.add(LogVoice.App, "A", once = true)
        once.add(LogVoice.App, "B", once = true)
        once.add(LogVoice.App, "A", once = true)
        assertEquals(listOf("A", "B"), once.lines.map { it.text })
        assertEquals(2, once.lines.first().count)
    }

    @Test
    fun distinctLinesAreNeverMerged() {
        val log = log()
        log.add(LogVoice.App, "Failed: a")
        log.add(LogVoice.App, "Failed: b")
        log.add(LogVoice.Agent, "Failed: b", "Scout")
        assertEquals(3, log.lines.size)
        assertTrue(log.lines.all { it.count == 1 })
    }

    @Test
    fun aLivingLineStillTakesThePlaceOfTheLastAndACountSurvivesKeeping() {
        val log = log()
        log.add(LogVoice.App, "Retry 2", living = "retry")
        log.add(LogVoice.App, "Retry 3", living = "retry")
        assertEquals(listOf("Retry 3"), log.lines.map { it.text })
        val repeated = LogLine(LogVoice.App, null, "x", count = 4, atEpochMillis = 9L)
        val back = WorldLogKeeping.decode(WorldLogKeeping.encode(listOf(repeated)))
        assertEquals(repeated.copy(committed = false), back.single())
    }
}

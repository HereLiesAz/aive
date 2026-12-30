package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorldLogRetireTest {
    private fun log(): WorldLog = WorldLog().also { var t = 100L; it.clock = { t++ } }
    private fun WorldLog.update(id: String) {
        queenHeard.add(id)
        add(LogVoice.Queen, "Update $id", "Queen", kind = PLATFORM_UPDATE_KIND, kindId = id)
    }

    @Test
    fun aNewerOfferTakesTheEarlierUpdateMessagesOutAndKeepsTheCurrentOne() {
        val log = log()
        log.add(LogVoice.App, "Something else")
        log.update("update-github-1.0")
        log.update("update-github-1.1")
        assertTrue(log.retire(PLATFORM_UPDATE_KIND, "update-github-1.1"))
        assertEquals(listOf("Something else", "Update update-github-1.1"), log.lines.map { it.text })
        assertFalse("update-github-1.0" in log.queenHeard)
        assertTrue("update-github-1.1" in log.queenHeard)
        assertFalse(log.retire(PLATFORM_UPDATE_KIND, "update-github-1.1"), "nothing more to take out")
    }

    @Test
    fun noCurrentNoteTakesEveryUpdateMessageOut() {
        val log = log()
        log.add(LogVoice.App, "Keep me")
        log.update("update-play")
        log.update("update-failed")
        log.retire(PLATFORM_UPDATE_KIND, null)
        assertEquals(listOf("Keep me"), log.lines.map { it.text })
        assertTrue(log.queenHeard.isEmpty())
    }

    @Test
    fun otherKindsAndPlainLinesAreNeverRetired() {
        val log = log()
        log.add(LogVoice.Queen, "Other", kind = "other", kindId = "x")
        log.add(LogVoice.App, "Plain")
        log.retire(PLATFORM_UPDATE_KIND, null)
        assertEquals(2, log.lines.size)
    }

    @Test
    fun theKindSurvivesTheSavedLogSoARestoredOldUpdateCanBeRetiredAndTheCurrentOneIsNotSaidTwice() {
        val before = log()
        before.update("update-play")
        before.update("update-github-2.0")
        val back = WorldLogKeeping.decode(WorldLogKeeping.encode(before.lines.toList()))
        assertEquals(listOf("update-play", "update-github-2.0"), back.map { it.kindId })
        assertTrue(back.all { it.kind == PLATFORM_UPDATE_KIND })

        val after = log()
        after.restore(back)
        assertTrue(after.holds(PLATFORM_UPDATE_KIND, "update-github-2.0"))
        after.retire(PLATFORM_UPDATE_KIND, "update-github-2.0")
        assertEquals(listOf("Update update-github-2.0"), after.lines.map { it.text })
        after.retire(PLATFORM_UPDATE_KIND, null)
        assertTrue(after.lines.isEmpty())
    }

    @Test
    fun aRestoredUpdateLineGetsItsWayInBack() {
        val before = log()
        before.update("update-desktop-2.0")
        val after = log()
        after.restore(WorldLogKeeping.decode(WorldLogKeeping.encode(before.lines.toList())))
        assertEquals(null, after.lines.single().target)
        after.relink(PLATFORM_UPDATE_KIND, "update-desktop-2.0", LogTarget.Action("update-desktop-2.0", "Download the update") {})
        assertEquals("Download the update", (after.lines.single().target as LogTarget.Action).label)
    }
}

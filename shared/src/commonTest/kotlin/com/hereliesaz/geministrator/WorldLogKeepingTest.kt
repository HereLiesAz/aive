package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.persistence.InMemorySettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldLogKeepingTest {
    private val original = WorldLogKeeping.store

    @AfterTest
    fun restore() {
        WorldLogKeeping.store = original
    }

    private fun fresh() = DurableUiStateStore(InMemorySettings()).also { WorldLogKeeping.store = it }

    private fun line(i: Int, whole: String? = null) = LogLine(LogVoice.Agent, "Analyst", "line $i", whole)

    @Test
    fun `nothing is kept unless it is switched on, and off is the default`() {
        val store = fresh()
        assertFalse(WorldLogKeeping.keeping)
        WorldLogKeeping.save(listOf(line(1)))
        assertNull(store.getString("log.saved"))
        assertTrue(WorldLogKeeping.saved().isEmpty())
    }

    @Test
    fun `a kept log comes back as it was said`() {
        fresh()
        WorldLogKeeping.setKeeping(true)
        val said = listOf(
            LogLine(LogVoice.Keeper, null, "make a plan"),
            LogLine(LogVoice.Agent, "Analyst", "reading the docs", "reading the docs in full, all of it", "progress"),
            LogLine(LogVoice.App, null, "A Source failed"),
        )
        WorldLogKeeping.save(said)
        assertEquals(said, WorldLogKeeping.saved())
    }

    @Test
    fun `only the last lines are kept, and a long whole message is cut and marked`() {
        fresh()
        WorldLogKeeping.setKeeping(true)
        val many = (1..(WorldLogKeeping.KEPT_LINES + 30)).map { line(it, whole = if (it == WorldLogKeeping.KEPT_LINES + 30) "x".repeat(5_000) else null) }
        WorldLogKeeping.save(many)
        val back = WorldLogKeeping.saved()
        assertEquals(WorldLogKeeping.KEPT_LINES, back.size)
        assertEquals("line 31", back.first().text)
        val last = back.last().whole.orEmpty()
        assertTrue(last.length <= WorldLogKeeping.KEPT_WHOLE_CHARS + 1 && last.endsWith("…"))
    }

    @Test
    fun `switching it off deletes the saved copy`() {
        val store = fresh()
        WorldLogKeeping.setKeeping(true)
        WorldLogKeeping.save(listOf(line(1)))
        assertTrue(store.getString("log.saved") != null)
        WorldLogKeeping.setKeeping(false)
        assertNull(store.getString("log.saved"))
        assertTrue(WorldLogKeeping.saved().isEmpty())
    }

    @Test
    fun `a damaged copy is ignored whole, and an unknown voice is dropped`() {
        val store = fresh()
        WorldLogKeeping.setKeeping(true)
        store.putString("log.saved", "{not json")
        assertTrue(WorldLogKeeping.saved().isEmpty())
        store.putString("log.saved", """[{"voice":"Ghost","text":"boo"},{"voice":"Keeper","text":"hi"}]""")
        assertEquals(listOf(LogLine(LogVoice.Keeper, null, "hi")), WorldLogKeeping.saved())
    }

    @Test
    fun `restore puts the saved lines ahead of what was said since`() {
        fresh()
        val log = WorldLog()
        log.add(LogVoice.App, "new")
        log.restore(listOf(line(1), line(2)))
        assertEquals(listOf("line 1", "line 2", "new"), log.lines.map { it.text })
    }
}

class LogSettingOfferedTest {
    @Test
    fun `the log setting is a section only where the app offers it`() {
        assertFalse(SettingsSection.Log in SettingsActions().sections)
        assertTrue(SettingsSection.Log in SettingsActions(log = true).sections)
        assertTrue(SettingsSection.Log in SettingsActions(log = true).sectionsIn(SettingsGroup.Settings))
    }
}

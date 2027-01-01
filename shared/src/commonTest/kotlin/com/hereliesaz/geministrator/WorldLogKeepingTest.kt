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

    @Test
    fun `the reload count is every saved line until it is set, then held to what can be saved`() {
        fresh()
        assertEquals(WorldLogKeeping.KEPT_LINES, WorldLogKeeping.reloadLines)
        WorldLogKeeping.setReloadLines(50)
        assertEquals(50, WorldLogKeeping.reloadLines)
        WorldLogKeeping.setReloadLines(10_000)
        assertEquals(WorldLogKeeping.KEPT_LINES, WorldLogKeeping.reloadLines)
        WorldLogKeeping.setReloadLines(-3)
        assertEquals(0, WorldLogKeeping.reloadLines)
    }

    @Test
    fun `the choices step through and come round again`() {
        val seen = generateSequence(0) { WorldLogKeeping.nextReloadChoice(it) }.take(WorldLogKeeping.RELOAD_CHOICES.size + 1).toList()
        assertEquals(WorldLogKeeping.RELOAD_CHOICES + 0, seen)
    }

    @Test
    fun `only the last lines come back once everything is in memory`() {
        val saved = (1..10).map { line(it).copy(committed = true) }
        assertEquals(saved.takeLast(3), WorldLogKeeping.toReload(saved, 3))
        assertTrue(WorldLogKeeping.toReload(saved, 0).isEmpty())
    }

    @Test
    fun `a line memory does not hold yet is not left out of the chat however far back`() {
        val saved = (1..10).map { line(it).copy(committed = it != 2) }
        val back = WorldLogKeeping.toReload(saved, 3)
        assertEquals(listOf("line 2", "line 8", "line 9", "line 10"), back.map { it.text })
    }

    @Test
    fun `lines not yet in memory are written once, as one note, then marked`() = kotlinx.coroutines.test.runTest {
        val saved = listOf(
            LogLine(LogVoice.Keeper, null, "make a plan"),
            LogLine(LogVoice.Agent, "Analyst", "reading").copy(committed = true),
            LogLine(LogVoice.Agent, "Scout", "found it"),
        )
        val notes = mutableListOf<String>()
        val after = WorldLogKeeping.commitPending(saved) { notes += it; true }
        assertEquals(listOf("User: make a plan\nScout: found it"), notes)
        assertTrue(after.all { it.committed })
        WorldLogKeeping.commitPending(after) { notes += it; true }
        assertEquals(1, notes.size, "held lines are not written again")
    }

    @Test
    fun `a refused write leaves the lines waiting`() = kotlinx.coroutines.test.runTest {
        val saved = listOf(line(1), line(2))
        assertEquals(saved, WorldLogKeeping.commitPending(saved) { false })
        assertEquals(saved, WorldLogKeeping.commitPending(saved) { false })
    }

    @Test
    fun `which lines memory holds is kept with the saved copy`() {
        fresh()
        WorldLogKeeping.setKeeping(true)
        val said = listOf(line(1).copy(committed = true), line(2))
        WorldLogKeeping.save(said)
        assertEquals(said, WorldLogKeeping.saved())
    }

}

class LogSettingOfferedTest {
    @Test
    fun `the log setting is a section only where the app offers it`() {
        assertFalse(SettingsSection.Log in SettingsActions().sections)
        assertTrue(SettingsSection.Log in SettingsActions(log = true).sections)
        assertTrue(SettingsSection.Log in SettingsActions(log = true).sectionsIn(SettingsGroup.Settings))
    }

    @Test
    fun `a turn of an argument keeps its paragraphs and its argument`() {
        fresh()
        WorldLogKeeping.setKeeping(true)
        val said = LogLine(
            LogVoice.Agent, "Antagonist", "one\n\n" + "x".repeat(3_000), committed = true,
            argument = LogArgument("r/takeover:0:writer:1", "Takeover", listOf("Writer")),
        )
        WorldLogKeeping.save(listOf(said))
        val back = WorldLogKeeping.saved().single()
        assertEquals(said.text, back.text)
        assertEquals(said.argument, back.argument)
    }
}

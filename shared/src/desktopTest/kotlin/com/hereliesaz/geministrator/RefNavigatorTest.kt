package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString

/** Each kind of reference goes to its own destination, and one with nowhere wired does nothing and says so. */
class RefNavigatorTest {
    private fun said(ref: Ref, name: String): String = runBlocking { getString(ref.clickLabel(), name) }

    @Test
    fun eachKindGoesToItsDestination() {
        val went = mutableListOf<String>()
        val nav = RefNavigator().apply {
            creature = { went += "creature:$it" }
            note = { went += "note:$it" }
            place = { went += "place:$it" }
        }
        assertTrue(nav.go(Ref.Creature("c1")))
        assertTrue(nav.go(Ref.Note("n1")))
        assertTrue(nav.go(Ref.Place(HudPlace.Memory)))
        assertEquals(listOf("creature:c1", "note:n1", "place:Memory"), went)
    }

    @Test
    fun aReferenceWithNothingWiredDoesNothing() {
        val nav = RefNavigator().apply { creature = {} }
        assertFalse(nav.go(Ref.Note("n1")))
        assertFalse(nav.go(Ref.Place(HudPlace.Swarm)))
    }

    @Test
    fun aMemoryLinkNamesThePageAndNothingElseDrawsItsControls() {
        val went = mutableListOf<SettingsSection>()
        val nav = RefNavigator().apply { memory = { went += it } }
        assertTrue(nav.go(Ref.MemorySection(SettingsSection.MemoryHabits)))
        assertEquals(listOf(SettingsSection.MemoryHabits), went)
        assertFalse(RefNavigator().go(Ref.MemorySection(SettingsSection.MemoryWrite)))
        assertEquals("Open Habits in Memory", said(Ref.MemorySection(SettingsSection.MemoryHabits), "Habits"))
    }

    @Test
    fun openingMemoryOnAPageOpensThePlaceOnIt() {
        val state = WorldPlaceState()
        state.openMemory(SettingsSection.MemoryBackup)
        assertEquals(HudPlace.Memory, state.open)
        assertEquals(SettingsSection.MemoryBackup, state.memorySection)
        // Every page a link can name is in the Memory group.
        SettingsSection.entries.filter { it.name.startsWith("Memory") }.forEach { assertEquals(SettingsGroup.Memory, it.group) }
    }

    @Test
    fun theHiveCrumbGoesHome() {
        var home = 0
        val nav = RefNavigator().apply { this.home = { home++ } }
        assertTrue(nav.go(Ref.Hive))
        assertEquals(1, home)
        assertFalse(RefNavigator().go(Ref.Hive))
    }

    @Test
    fun clickLabelsNameTheThing() {
        assertEquals("Show Scout", said(Ref.Creature("c"), "Scout"))
        assertEquals("Open Episode 1", said(Ref.Note("n"), "Episode 1"))
        assertEquals("Go to Swarm", said(Ref.Place(HudPlace.Swarm), "Swarm"))
        assertEquals("Go to Aive", said(Ref.Hive, "Aive"))
    }
}

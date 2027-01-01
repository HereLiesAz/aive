package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Settings is not a catch-all: most sections live in the dialog of the tab they belong to. */
class SettingsGroupsTest {
    private fun inGroup(group: SettingsGroup) = SettingsSection.entries.filter { it.group == group }

    @Test
    fun everySectionHasExactlyOneHome() {
        assertEquals(SettingsSection.entries.size, SettingsGroup.entries.sumOf { inGroup(it).size })
    }

    @Test
    fun theSourcesAndTheOtherWaysIntoAModelAreInEvolve() {
        assertEquals(
            setOf(SettingsSection.Sources, SettingsSection.LocalAgents, SettingsSection.Tools, SettingsSection.Agents, SettingsSection.Specialists, SettingsSection.Store),
            inGroup(SettingsGroup.Evolve).toSet(),
        )
    }

    @Test
    fun memoryHasItsOwnAndTheSwarmHasWhatTheHivesNeed() {
        assertEquals(
            listOf(
                SettingsSection.MemoryModels, SettingsSection.MemoryEngines, SettingsSection.MemoryPolicy, SettingsSection.MemoryHabits, SettingsSection.MemoryWrite,
                SettingsSection.MemoryBanks, SettingsSection.MemoryBackup, SettingsSection.MemoryQueue, SettingsSection.MemoryAgents,
            ),
            inGroup(SettingsGroup.Memory),
        )
        assertEquals(
            setOf(SettingsSection.Repositories, SettingsSection.Schedules, SettingsSection.Artifacts, SettingsSection.Antagonist, SettingsSection.GuestScorer),
            inGroup(SettingsGroup.Swarm).toSet(),
        )
    }

    @Test
    fun settingsKeepsOnlyWhatIsAboutTheDeviceAndTheApp() {
        val kept = inGroup(SettingsGroup.Settings).toSet()
        assertEquals(
            setOf(SettingsSection.Device, SettingsSection.Compute, SettingsSection.Chat, SettingsSection.Telemetry, SettingsSection.Entire, SettingsSection.Setup, SettingsSection.Log, SettingsSection.Licences),
            kept,
        )
        assertTrue(kept.size <= 8)
    }
}

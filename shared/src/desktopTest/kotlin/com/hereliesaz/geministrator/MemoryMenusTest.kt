package com.hereliesaz.geministrator

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettings
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.rustMemoryBanks
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** Each menu's first screen is rows, and what a row names is on the screen it opens. */
@OptIn(ExperimentalTestApi::class)
class MemoryMenusTest {
    private fun controller() = MemoryLayerController(
        banks = rustMemoryBanks(), settingsStore = MemoryLayerSettingsStore(MapSettings()),
        engineProvider = object : MemoryEngineProvider {},
        scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
    )

    private fun memory(layer: MemoryLayerController = controller()) = SettingsActions(
        memory = MemoryActions(MutableStateFlow(MemoryLayerSettings()), update = {}, keeper = MemoryKeeperActions(layer, null, null)),
    )

    /** [row] opens a screen holding [tag], which the rows do not hold. */
    private fun opens(section: SettingsSection, settings: SettingsActions, row: String, tag: String) = runComposeUiTest {
        setContent { LoadAzphaltFonts(); SectionScreen(section, settings) }
        onNodeWithTag(tag).assertDoesNotExist()
        onNodeWithTag(row).performClick()
        onNodeWithTag(tag).assertExists()
    }

    @Test
    fun thisDeviceIsRows() = opens(
        SettingsSection.Device, SettingsActions(device = DeviceActions(textSize = true)), "device-appearance", "device-textsize-100",
    )

    @Test
    fun habitsAreRowsAndSayWhenThereIsNoSwarm() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); SectionScreen(SettingsSection.MemoryHabits, memory()) }
        for (row in listOf("habits", "replay", "formation", "library")) onNodeWithTag("memory-page-$row").assertExists()
        onNodeWithTag("habit-discover").assertDoesNotExist()
        onNodeWithTag("memory-page-library").performClick()
        onNodeWithText("No swarm has remembered anything yet.").assertExists()
    }

    @Test
    fun writingIsItsOwnScreen() = opens(SettingsSection.MemoryWrite, memory(), "memory-page-write", "memory-write-memory")

    @Test
    fun aSeedToBisociateLandsOnItsScreen() = runComposeUiTest {
        BisociateSeed.offer("the blue door")
        setContent { LoadAzphaltFonts(); SectionScreen(SettingsSection.MemoryWrite, memory()) }
        onNodeWithTag("bisociate-run").assertExists()
        onNodeWithTag("memory-page-write").assertDoesNotExist()
    }

    @Test
    fun consolidationIsItsOwnScreen() =
        opens(SettingsSection.MemoryPolicy, memory(), "memory-page-consolidation", "memory-policy-Attempts-more")

    @Test
    fun theBankPickerIsItsOwnScreen() {
        val layer = controller()
        runBlocking { layer.selectBank("wf-a") }
        opens(SettingsSection.MemoryBanks, memory(layer), "memory-page-bank", "memory-bank-wf-a")
    }

    @Test
    fun theNotesAreAListAndAMapAndSayWhenThereAreNone() {
        for (row in listOf("memory-page-notes", "memory-page-map")) runComposeUiTest {
            setContent { LoadAzphaltFonts(); SectionScreen(SettingsSection.MemoryBanks, memory()) }
            onNodeWithTag(row).performClick()
            waitForIdle()
            onNodeWithText("Nothing to look at yet.").assertExists()
        }
    }

    @Test
    fun whatWasDeliveredIsUnderQueueAndWork() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); SectionScreen(SettingsSection.MemoryQueue, memory()) }
        onNodeWithTag("memory-page-delivered").performClick()
        onNodeWithText("No memory has been delivered to a model yet.").assertExists()
    }

    @Test
    fun specialistsAreUnderEvolveAndNotInTheAgentsNotes() {
        val specialists = SpecialistActions(
            profiles = { emptyList() }, provisioned = { emptyList() }, relationships = { emptyList() }, skills = { emptyList() },
            provision = { _, _ -> false },
        )
        val settings = SettingsActions(
            memory = MemoryActions(
                MutableStateFlow(MemoryLayerSettings()), update = {}, specialists = specialists,
                peers = PeerThreadActions { emptyList() },
            ),
        )
        assertEquals(listOf(SettingsSection.Specialists), settings.sectionsIn(SettingsGroup.Evolve))
        opens(SettingsSection.MemoryAgents, settings, "memory-page-threads", "peer-threads-refresh")
        runComposeUiTest {
            setContent { LoadAzphaltFonts(); SectionScreen(SettingsSection.Specialists, settings) }
            onNodeWithTag("specialist-provision").assertExists()
        }
    }
}

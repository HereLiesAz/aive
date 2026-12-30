package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.a2a.DrifterTrouble
import com.hereliesaz.geministrator.telemetry.TraceExportSettingsStore
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import com.hereliesaz.geministrator.workflow.schedule.HiveVetting
import com.hereliesaz.geministrator.workflow.schedule.InMemoryWorkflowScheduleStore
import com.hereliesaz.geministrator.workflow.schedule.ScheduleCadence
import com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Memory, traces, remote agents, chat bots and Entire are sections of Settings, each offered only where the platform has it. */
class SettingsMoreTest {
    private val memory = MemoryActions(MutableStateFlow(com.hereliesaz.geministrator.memory.MemoryLayerSettings()), update = {})
    private val telemetry = TelemetryActions(TraceExportSettingsStore(MapSettings()))
    private val agents = AgentsActions({}, { _, _ -> true }, {})

    @Test
    fun eachSectionIsOfferedOnlyWhereThereIsSomethingToSet() {
        assertEquals(emptyList(), SettingsActions().sections)
        assertEquals(
            listOf(SettingsSection.Schedules, SettingsSection.Agents, SettingsSection.Chat, SettingsSection.MemoryPolicy, SettingsSection.Telemetry),
            SettingsActions(memory = memory, telemetry = telemetry, agents = agents, chat = true, schedules = schedules(null)).sections,
        )
    }

    @Test
    fun anAddressThatIsNotOneIsSaidSoAndNothingIsKept() = runBlocking {
        val said = connectAgent(agents, "not an address", "", HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) }))
        assertEquals(agentTroubleWords(DrifterTrouble.BadAddress, null), said)
    }

    @Test
    fun theSectionsAreDrawnInTheHudLanguage() {
        val settings = SettingsActions(memory = memory, telemetry = telemetry, agents = agents)
        for ((section, name) in listOf(SettingsSection.MemoryPolicy to "memory", SettingsSection.Telemetry to "traces", SettingsSection.Agents to "agents")) {
            val bytes = ImageComposeScene(width = 440, height = 340, density = Density(1f)) {
                LoadAzphaltFonts()
                Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.width(360.dp).background(Color(0xD9061A1C)).padding(16.dp)) {
                        // The section's own screen: these are not in the Settings menu, which would draw an empty list instead.
                        SectionScreen(section, settings)
                    }
                }
            }.use { scene ->
                scene.render(0L); scene.render(100_000_000L); scene.render(500_000_000L)
                requireNotNull(scene.render(900_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
            }
            ScreenshotChecks.check("settings $name", bytes, 440, 340)
            assertTrue(bytes.isNotEmpty())
            System.getenv("AIVE_SHOTS")?.let { File(it, "settings-$name.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun eachDrawnSectionHoldsItsOwnControl() {
        val settings = SettingsActions(memory = memory, telemetry = telemetry, agents = agents)
        for ((section, tag) in listOf(SettingsSection.MemoryPolicy to "memory-creatures-sort", SettingsSection.Telemetry to "telemetry-enabled", SettingsSection.Agents to "agent-open-add")) {
            androidx.compose.ui.test.runComposeUiTest {
                setContent { LoadAzphaltFonts(); SectionScreen(section, settings) }
                // Recall and consolidation is rows: the sorting switch is on a screen of its own.
                if (section == SettingsSection.MemoryPolicy) onNodeWithTag("memory-page-sorting").performClick()
                onNodeWithTag(tag).assertExists()
            }
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun remoteAgentsAreAListAndAFormAndRemovalAsksFirst() {
        com.hereliesaz.geministrator.a2a.A2aAgentConnections.useSettings(MapSettings())
        val added = com.hereliesaz.geministrator.a2a.A2aAgentConnections.add("https://agent.example")
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); Column { SectionScreen(SettingsSection.Agents, SettingsActions(agents = agents)) } }
            onNodeWithTag("agent-add").assertDoesNotExist()
            onNodeWithTag("agent-open-add").performClick()
            onNodeWithTag("agent-add").assertExists()
            onNodeWithTag("settings-back").performClick()
            onNodeWithTag("agent-open-list").performClick()
            onNodeWithTag("agent-remove-${added.slug}").performClick()
            assertEquals(1, com.hereliesaz.geministrator.a2a.A2aAgentConnections.all().size)
            onNodeWithTag("agent-remove-confirm-${added.slug}").performClick()
            assertEquals(0, com.hereliesaz.geministrator.a2a.A2aAgentConnections.all().size)
        }
    }

    /** The directory's answer is drawn with what the publisher says of it, and nothing is connected by finding it. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aDirectorySearchListsAgentsWithoutLettingAnyIn() {
        com.hereliesaz.geministrator.a2a.A2aAgentConnections.useSettings(MapSettings())
        val source = object : com.hereliesaz.geministrator.a2a.AgentDirectorySource {
            override val name = "Test directory"
            override suspend fun search(query: String) = listOf(
                com.hereliesaz.geministrator.a2a.AgentDirectoryEntry("https://rates.example/.well-known/agent-card.json", "Rates", "Converts money", listOf("convert"), "Test directory"),
            )
        }
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); Column { FindAgent(agents, com.hereliesaz.geministrator.a2a.AgentDirectory(listOf(source))) } }
            onNodeWithTag("agent-find-go").assertDoesNotExist()
            onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("money")
            onNodeWithTag("agent-find-go").performClick()
            waitForIdle()
            onNodeWithTag("agent-let-in-rates.example").assertExists()
            assertEquals(0, com.hereliesaz.geministrator.a2a.A2aAgentConnections.all().size)
        }
    }

    /** A suggestion the keeper hides leaves the list. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aSuggestedAgentCanBeHidden() {
        com.hereliesaz.geministrator.a2a.A2aAgentConnections.useSettings(MapSettings())
        com.hereliesaz.geministrator.a2a.A2aDrifterSeeds.useSettings(MapSettings())
        val host = com.hereliesaz.geministrator.a2a.A2aDrifters.hostOf(com.hereliesaz.geministrator.a2a.A2aDrifterSeeds.SEEDS.first().cardUrl)
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); Column { SuggestedAgents(agents) } }
            onNodeWithTag("agent-let-in-$host").assertExists()
            onNodeWithTag("agent-hide-$host").performClick()
            onNodeWithTag("agent-let-in-$host").assertDoesNotExist()
        }
    }

    private class FakeEntire(private val target: String?) : EntireIntegration {
        val cloned = mutableListOf<String>()
        override suspend fun status() = EntireStatus(version = "entire 1.0", account = "keeper")
        override suspend fun logIn(): String? = null
        override fun setRecordRuns(record: Boolean) = Unit
        override suspend fun clone(reference: String): String? { cloned += reference; return target }
    }

    @Test
    fun aCloneFromEntireSaysWhereItWentAndACancelledPickerSaysNothing() = runBlocking {
        assertEquals(true, cloneFromEntire(FakeEntire("/work/bees"), " /gh/ada/bees ")?.contains("/work/bees"))
        assertEquals(null, cloneFromEntire(FakeEntire(null), "/gh/ada/bees"))
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun entireClonesOnlyWhatIsARepositoryReference() {
        val entire = FakeEntire("/work/bees")
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); Column { EntireSection(EntireActions(entire)) } }
            waitForIdle()
            onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("bees")
            onNodeWithTag("entire-clone").performClick()
            assertEquals(emptyList<String>(), entire.cloned)
            onNode(androidx.compose.ui.test.hasSetTextAction()).performTextReplacement("/gh/ada/bees")
            onNodeWithTag("entire-clone").performClick()
            waitForIdle()
            assertEquals(listOf("/gh/ada/bees"), entire.cloned)
        }
    }

    private fun schedules(vetting: HiveVetting?) = SchedulesActions(
        InMemoryWorkflowScheduleStore(), hives = { listOf(HiveChoice("hive", "Nightly review", "")) }, vet = { vetting },
    )

    private fun due() = WorkflowSchedule("s", "hive", "Nightly review", "Look at what changed", ScheduleCadence.daily(7), createdAtEpochMillis = 1)

    @Test
    fun aCadenceIsSaidInWordsOnTheDevicesClock() {
        assertEquals(CadenceWords.EveryHour, scheduleCadenceWords(ScheduleCadence.everyHours(1)))
        assertEquals(CadenceWords.EveryHours(6), scheduleCadenceWords(ScheduleCadence.everyHours(6)))
        assertEquals(CadenceWords.Daily("07:00"), scheduleCadenceWords(ScheduleCadence.daily(7)))
        assertEquals(CadenceWords.Weekly(5, "18:00"), scheduleCadenceWords(ScheduleCadence.weekly(5, 18)))
    }

    @Test
    fun aScheduleTurnsOnBoundToTheHiveAsItIsAndAHiveThatSpendsMoneyIsRefused() = runBlocking {
        val ok = schedules(HiveVetting("abc"))
        ok.store.put(due())
        assertEquals(null, setScheduleOn(ok, due(), true))
        assertEquals(true, ok.store.all().single().enabled)
        assertEquals("abc", ok.store.all().single().definitionFingerprint)
        assertEquals(null, setScheduleOn(ok, due(), false))
        assertEquals(false, ok.store.all().single().enabled)

        val refused = schedules(HiveVetting("abc", refusal = "It spends money."))
        refused.store.put(due())
        assertEquals("It spends money.", setScheduleOn(refused, due(), true))
        assertEquals(false, refused.store.all().single().enabled)

        val gone = schedules(null)
        gone.store.put(due())
        assertEquals("That hive is gone.", setScheduleOn(gone, due(), true))
    }

    @Test
    fun aSetupImportIsSummedUpInWordsAndEachFailureHasItsOwn() = runBlocking {
        assertEquals("Nothing new was in it.", setupSummaryWords(SetupImportSummary(0, 0, 0, 0, 0, 0, false, false)))
        assertEquals(
            "Brought in 1 neighborhood, 3 hives, 2 source keys.\nLeft out: layout-key: not a layout position",
            setupSummaryWords(SetupImportSummary(1, 3, 0, 0, 2, 0, false, false, skipped = listOf(SetupNote(SetupNoteKind.NotLayout, "layout-key")))),
        )
        for (failure in SetupFileFailure.entries) assertTrue(setupFailureWords(failure).isNotBlank())
    }

    @Test
    fun theLocalAgentsAndSetupAreSectionsOfTheirOwn() {
        val setup = SetupActions({ "" }, { SetupImportResult("") })
        assertEquals(
            listOf(SettingsSection.LocalAgents, SettingsSection.Setup),
            SettingsActions(localAgents = true, setup = setup).sections,
        )
    }
}

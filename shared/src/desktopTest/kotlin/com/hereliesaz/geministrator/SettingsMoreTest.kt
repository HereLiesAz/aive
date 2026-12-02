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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Memory, traces, remote agents, chat bots and Entire are sections of Settings, each offered only where the platform has it. */
class SettingsMoreTest {
    private val memory = MemoryActions(MutableStateFlow(com.hereliesaz.geministrator.memory.MemoryLayerSettings())) {}
    private val telemetry = TelemetryActions(TraceExportSettingsStore(MapSettings()))
    private val agents = AgentsActions({}, { _, _ -> true }, {})

    @Test
    fun eachSectionIsOfferedOnlyWhereThereIsSomethingToSet() {
        assertEquals(emptyList(), SettingsActions().sections)
        assertEquals(
            listOf(SettingsSection.Agents, SettingsSection.Chat, SettingsSection.Memory, SettingsSection.Telemetry),
            SettingsActions(memory = memory, telemetry = telemetry, agents = agents, chat = true).sections,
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
        for ((section, name) in listOf(SettingsSection.Memory to "memory", SettingsSection.Telemetry to "traces", SettingsSection.Agents to "agents")) {
            val bytes = ImageComposeScene(width = 440, height = 340, density = Density(1f)) {
                LoadAzphaltFonts()
                Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.width(360.dp).background(Color(0xD9061A1C)).padding(16.dp)) {
                        SettingsPanel(settings, onClose = {}, startOn = section)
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
}

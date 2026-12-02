package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.mcp.InMemoryMcpCredentialVault
import com.hereliesaz.geministrator.mcp.McpConsentDecision
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpServerStore
import com.hereliesaz.geministrator.mcp.McpTransportFactory
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The gear opens one panel of sections; a section is there only when the platform offers it. */
class SettingsPanelTest {
    private fun host() = McpHost(
        store = McpServerStore(MapSettings()), vault = InMemoryMcpCredentialVault(),
        transports = McpTransportFactory { _, _ -> error("no connection is made to draw the panel") },
        consent = { McpConsentDecision.Deny }, stdioSupported = true,
    )

    @Test
    fun onlyTheSectionsThePlatformOffersAreThere() {
        assertEquals(emptyList(), SettingsActions().sections)
        assertEquals(listOf(SettingsSection.Tools), SettingsActions(tools = ToolsActions(host())).sections)
        val sources = SourcesActions(emptySet(), emptyMap(), problem = true, saveKey = null, connectFree = null, disconnect = {})
        assertEquals(listOf(SettingsSection.Sources, SettingsSection.Tools), SettingsActions(sources, ToolsActions(host())).sections)
        assertTrue(SettingsActions(sources).problem)
    }

    @Test
    fun theToolsSectionIsDrawnWithItsServers() {
        val mcp = host()
        runBlocking { mcp.addHttpServer("Notes", "https://notes.example/mcp", bearerToken = null) }
        val bytes = ImageComposeScene(width = 720, height = 640, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(16.dp), contentAlignment = Alignment.BottomCenter) {
                HudCard { SettingsPanel(SettingsActions(tools = ToolsActions(mcp)), onClose = {}) }
            }
        }.use { scene ->
            scene.render(0L)
            scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("settings tools", bytes, 720, 640)
        System.getenv("AIVE_SHOTS")?.let { File(it, "settings-tools.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }
}

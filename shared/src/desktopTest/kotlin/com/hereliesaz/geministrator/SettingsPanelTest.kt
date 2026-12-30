package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration
import com.hereliesaz.geministrator.distributed.DistributedComputeUiState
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

    private fun device() = DeviceActions(
        planner = LocalPlannerSetting(LocalPlannerStatus.NotInstalled, "3.6 GB", {}, {}),
        smallTasks = OnDeviceSmallTaskSetting(enabled = false, modelInstalled = false, onEnabledChange = {}),
        agentServer = A2aServerSetting(true, "http://127.0.0.1:8123/.well-known/agent-card.json", A2aServerStatus.Listening("127.0.0.1:8123"), onEnabledChange = {}, onCopyToken = {}, onResetToken = {}),
        crash = CrashReportingSetting(false, {}),
    )

    @Test
    fun thisDeviceIsOfferedOnlyWithSomethingToSet() {
        assertEquals(false, DeviceActions().offered)
        // A switch for a model that is not on the device is not drawn, so it alone is nothing to offer.
        assertEquals(false, DeviceActions(smallTasks = OnDeviceSmallTaskSetting(false, modelInstalled = false, onEnabledChange = {})).offered)
        assertEquals(true, DeviceActions(smallTasks = OnDeviceSmallTaskSetting(false, modelInstalled = true, onEnabledChange = {})).offered)
        assertEquals(true, DeviceActions(limits = PlatformLimits(remote = PlatformLimit.PlayStore)).offered)
        // The Play build says in one line that local agents are not in it, so the section is offered for that line alone.
        assertEquals(true, DeviceActions(limits = PlatformLimits(localAgents = PlatformLimit.PlayStore)).offered)
        assertEquals(false, DeviceActions(limits = PlatformLimits()).offered)
        // The Reduce motion switch is the app's own and is there on every platform, so asking for it makes the section offered.
        assertEquals(true, DeviceActions(motion = true).offered)
        assertEquals(true, DeviceActions(textSize = true).offered)
        assertEquals(true, DeviceActions(localCrashLog = LocalCrashLogSetting(read = { null }, clear = {})).offered)
        assertEquals(listOf(SettingsSection.Device), SettingsActions(device = device()).sections)
        assertEquals(emptyList(), SettingsActions(device = DeviceActions()).sections)
    }

    @Test
    fun theNewestCrashIsTheLastEntryWholeEvenWithBlankLinesInItsMessage() {
        val log = "2026-12-29T10:00:00Z thread=main\nfirst\n\n2026-12-30T10:00:00.5Z thread=worker-1\nsecond\n\nstill second\n\tat A.kt\n\n"
        assertEquals("2026-12-30T10:00:00.5Z thread=worker-1\nsecond\n\nstill second\n\tat A.kt", LocalCrashLogSetting.newestCrash(log))
        assertEquals(null, LocalCrashLogSetting.newestCrash("\n"))
        assertEquals(null, LocalCrashLogSetting(read = { null }, clear = {}).newest())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aCrashEntersTheReportOnlyWhileSharingIsOnAndIsNeverSentByThat() = runComposeUiTest {
        var sent = 0
        val share = com.hereliesaz.geministrator.share.MaintainerShare(
            appVersion = "0.105.0.1", platform = "desktop", recall = { null }, settings = MapSettings(),
            client = { sent++; error("nothing is sent by adding a note") },
        )
        val crash = "2026-12-30T10:00:00Z thread=main\njava.lang.IllegalStateException: the store broke"
        val device = DeviceActions(localCrashLog = LocalCrashLogSetting(read = { crash }, clear = {}), share = share)
        setContent { LoadAzphaltFonts(); HudCard { SectionMenu("Settings", SettingsActions(device = device), SettingsGroup.Settings, onClose = {}, startOn = SettingsSection.Device) } }
        onNodeWithTag("device-diagnostics").performClick()
        onNodeWithTag("device-crashlog-show").performClick()
        onNodeWithTag("device-crashlog-report").performClick()
        waitForIdle()
        assertEquals(emptyList(), share.notes)
        share.setEnabled(true)
        onNodeWithTag("device-crashlog-report").performClick()
        waitForIdle()
        assertTrue("the store broke" in share.notes.single())
        assertEquals(0, sent)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun trainingExamplesAreKeptOnlyOnceSwitchedOnAndLeaveOnlyInASavedFile() = runComposeUiTest {
        val settings = MapSettings()
        val store = com.hereliesaz.geministrator.workflow.refinement.SettingsLadderDatasetStore(settings)
        val capture = com.hereliesaz.geministrator.workflow.refinement.LadderDatasetCapture(settings, store)
        runBlocking {
            store.append(listOf(com.hereliesaz.geministrator.workflow.refinement.LadderDatasetRecord(id = "r/a/level-1/a1", kind = "level", ladder = "r/a", taskId = "t", level = 1, total = 2, capturedAtEpochMillis = 1L)))
        }
        val saved = mutableListOf<Pair<String, String>>()
        val device = DeviceActions(training = TrainingExamplesActions(capture) { name, content -> saved += name to content; ProjectFileDescriptor("x", name, "Documents") })
        assertEquals(true, device.offered)
        setContent { LoadAzphaltFonts(); HudCard { SectionMenu("Settings", SettingsActions(device = device), SettingsGroup.Settings, onClose = {}, startOn = SettingsSection.Device) } }
        onNodeWithTag("device-diagnostics").performClick()
        assertEquals(false, capture.enabled)
        onNodeWithTag("device-training").performClick()
        waitForIdle()
        assertEquals(true, capture.enabled)
        onNodeWithTag("device-training-save").performClick()
        waitUntil { saved.isNotEmpty() }
        assertEquals(TRAINING_EXAMPLES_FILE_NAME, saved.single().first)
        assertTrue("r/a/level-1/a1" in saved.single().second)
    }

    @Test
    fun repositoryServicesAreListedOnlyWhereThePlatformOffersThem() {
        val none = RepositoryActions(emptySet(), emptySet(), { _, _ -> }, {})
        assertEquals(emptyList(), none.services)
        val github = RepositoryActions(setOf(RepositorySource.GitHub, RepositorySource.Local), emptySet(), { _, _ -> }, {})
        assertEquals(listOf("github"), github.services.map { it.id })
        assertEquals(listOf(SettingsSection.Repositories), SettingsActions(repositories = github).sections)
    }

    @Test
    fun aTypedCapIsAPositiveNumberOrBlankToClear() {
        assertEquals(null, parseCap("").getOrNull())
        assertEquals(null, parseCap("  ").getOrNull())
        assertEquals(2.5, parseCap("$2.50").getOrNull())
        assertEquals(10.0, parseCap("10").getOrNull())
        for (bad in listOf("0", "-1", "abc", "NaN", "Infinity")) assertTrue(parseCap(bad).isFailure, bad)
    }

    @Test
    fun theSpendCapsAreKeptFromTheSourcesSection() {
        val store = SpendCapStore(MapSettings())
        store.setRunCostCap(5.0)
        val sources = SourcesActions(emptySet(), emptyMap(), problem = false, saveKey = null, connectFree = null, disconnect = {}, spend = store)
        assertEquals(false, sources.listed, "with no way to link a Source there are no rows, and the caps stay")
        draw("settings-sources-spend", SettingsActions(sources = sources), SettingsSection.Sources, 520)
    }

    @Test
    fun repositoryServicesAreDrawn() {
        val repos = RepositoryActions(setOf(RepositorySource.GitHub, RepositorySource.GitLab), setOf("gitlab"), { _, _ -> }, {})
        draw("settings-repositories", SettingsActions(repositories = repos), SettingsSection.Repositories, 760)
        assertShows(SettingsActions(repositories = repos), SettingsSection.Repositories, "repo-token-github", "repo-disconnect-gitlab")
    }

    /** A picture only shows that something was drawn; these say the section's own controls are in it. */
    @OptIn(ExperimentalTestApi::class)
    private fun assertShows(settings: SettingsActions, open: SettingsSection, vararg tags: String) = runComposeUiTest {
        setContent { LoadAzphaltFonts(); HudCard { SectionMenu("Settings", settings, open.group, onClose = {}, startOn = open) } }
        tags.forEach { onNodeWithTag(it).assertExists() }
    }

    private fun draw(name: String, settings: SettingsActions, open: SettingsSection, height: Int = 640): ByteArray {
        val bytes = ImageComposeScene(width = 720, height = height, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(16.dp), contentAlignment = Alignment.BottomCenter) {
                HudCard { SectionMenu("Settings", settings, open.group, onClose = {}, startOn = open) }
            }
        }.use { scene ->
            scene.render(0L)
            scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check(name, bytes, 720, height)
        System.getenv("AIVE_SHOTS")?.let { File(it, "$name.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
        return bytes
    }

    @OptIn(ExperimentalTestApi::class)
    private fun deviceTokensAreUnderConnections() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); HudCard { SectionMenu("Settings", SettingsActions(device = device()), SettingsGroup.Settings, onClose = {}, startOn = SettingsSection.Device) } }
        onNodeWithTag("device-token-copy").assertDoesNotExist()
        onNodeWithTag("device-connections").performClick()
        onNodeWithTag("device-token-copy").assertExists()
        onNodeWithTag("device-token-reset").assertExists()
    }

    @Test
    fun thisDeviceAndTheComputePoolAreDrawn() {
        draw("settings-device", SettingsActions(device = device()), SettingsSection.Device, 760)
        deviceTokensAreUnderConnections()
        val compute = ComputeActions(
            DistributedComputeUiState(DistributedComputeConfiguration(relayUrl = "https://relay.example", poolId = "studio", nodeId = "desk", displayName = "Desk", sharingEnabled = true), tokenConfigured = true, connected = true),
            limit = null, onSave = { _, _ -> }, onDisconnect = {}, onRevoke = {},
        )
        draw("settings-compute", SettingsActions(compute = compute), SettingsSection.Compute, 760)
        assertShows(SettingsActions(compute = compute), SettingsSection.Compute, "compute-leave")
        assertShows(SettingsActions(compute = compute), SettingsSection.Compute, "compute-invite")
        draw("settings-compute-limit", SettingsActions(compute = ComputeActions(DistributedComputeUiState(), PlatformLimit.PlayStore, { _, _ -> }, {}, {})), SettingsSection.Compute, 400)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theToolsSectionIsDrawnWithItsServers() {
        val mcp = host()
        val server = runBlocking { mcp.addHttpServer("Notes", "https://notes.example/mcp", bearerToken = null) }
        val bytes = ImageComposeScene(width = 720, height = 640, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(16.dp), contentAlignment = Alignment.BottomCenter) {
                HudCard { SectionMenu("Settings", SettingsActions(tools = ToolsActions(mcp)), SettingsSection.Tools.group, onClose = {}, startOn = SettingsSection.Tools) }
            }
        }.use { scene ->
            scene.render(0L)
            scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("settings tools", bytes, 720, 640)
        assertShows(SettingsActions(tools = ToolsActions(mcp)), SettingsSection.Tools, "mcp-server-${server.id}", "mcp-add-open")
        runComposeUiTest {
            setContent { LoadAzphaltFonts(); HudCard { SectionMenu("Settings", SettingsActions(tools = ToolsActions(mcp)), SettingsSection.Tools.group, onClose = {}, startOn = SettingsSection.Tools) } }
            onNodeWithTag("mcp-remove-${server.id}").assertDoesNotExist()
            onNodeWithTag("mcp-server-${server.id}").performClick()
            onNodeWithTag("mcp-check-${server.id}").assertExists()
            onNodeWithTag("mcp-remove-${server.id}").performClick()
            onNodeWithTag("mcp-remove-confirm-${server.id}").assertExists()
        }
        System.getenv("AIVE_SHOTS")?.let { File(it, "settings-tools.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }
}

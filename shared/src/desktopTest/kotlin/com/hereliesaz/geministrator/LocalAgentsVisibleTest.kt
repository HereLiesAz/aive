package com.hereliesaz.geministrator

import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.providers.cli.CliAgentHost
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliAgentStatus
import com.hereliesaz.geministrator.providers.cli.CliTestResult
import com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** The Local agents section is in Settings wherever a host can run programs, and says what each CLI needs. */
class LocalAgentsVisibleTest {
    private val host = object : CliAgentHost {
        override suspend fun statuses() = CliAgentSpecs.all.take(3).mapIndexed { i, spec ->
            CliAgentStatus(spec, path = if (i == 0) "/usr/bin/${spec.binaries.first()}" else null, version = if (i == 0) "1.2.3" else null, enabled = i == 0, passKeys = false)
        }
        override fun setEnabled(id: String, enabled: Boolean) = Unit
        override fun setPassKeys(id: String, passKeys: Boolean) = Unit
        override suspend fun test(id: String) = CliTestResult(true, "OK", 0, 1)
    }

    @Test
    fun theSectionIsListedAndDrawn() {
        val settings = SettingsActions(localAgents = true)
        assertTrue(SettingsSection.LocalAgents in settings.sections)
        val bytes = ImageComposeScene(width = 440, height = 520, density = Density(1f)) {
            LoadAzphaltFonts()
            CompositionLocalProvider(LocalCliAgentHost provides host) {
                Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.width(360.dp).background(Color(0xD9061A1C)).padding(16.dp)) {
                        SectionScreen(SettingsSection.LocalAgents, settings)
                    }
                }
            }
        }.use { scene ->
            repeat(6) { scene.render(it * 200_000_000L) }
            requireNotNull(scene.render(1_500_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("local agents", bytes, 440, 520)
        System.getenv("AIVE_SHOTS")?.let { File(it, "local-agents.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    /** Its first screen is rows; the agents are a screen of their own, and the source preference is under Sources. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theSectionIsRowsAndTheAgentsHaveTheirOwnScreen() = androidx.compose.ui.test.runComposeUiTest {
        val removable = object : CliAgentHost by host {
            override val removeRuntimeLabel: String get() = "Remove the runtime"
        }
        setContent {
            LoadAzphaltFonts()
            CompositionLocalProvider(LocalCliAgentHost provides removable) {
                Column { SectionScreen(SettingsSection.LocalAgents, SettingsActions(localAgents = true)) }
            }
        }
        onNodeWithTag("cli-remove-runtime").assertDoesNotExist()
        onNodeWithTag("sources-subscription-first").assertDoesNotExist()
        onNodeWithTag("local-open-agents").performClick()
        onNodeWithTag("settings-back").assertExists()
        onNodeWithTag("cli-remove-runtime").performClick()
        onNodeWithTag("cli-remove-runtime-confirm").assertExists()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theFolderAgentCanBeMadeReadOnlyWhereThePlatformHasOne() = androidx.compose.ui.test.runComposeUiTest {
        val before = WorkspaceAgentMode.readOnly.value
        try {
            WorkspaceAgentMode.setReadOnly(false)
            val mode = androidx.compose.runtime.mutableStateOf<WorkspaceAgentMode?>(null)
            setContent {
                LoadAzphaltFonts()
                CompositionLocalProvider(LocalCliAgentHost provides host, LocalWorkspaceAgentMode provides mode.value) {
                    Column { SectionScreen(SettingsSection.LocalAgents, SettingsActions(localAgents = true)) }
                }
            }
            onNodeWithTag("local-open-folder").assertDoesNotExist()
            mode.value = WorkspaceAgentMode
            waitForIdle()
            onNodeWithTag("local-open-folder").performClick()
            onNodeWithTag("local-folder-read-only").performClick()
            waitForIdle()
            assertTrue(WorkspaceAgentMode.readOnly.value)
        } finally {
            WorkspaceAgentMode.setReadOnly(before)
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theSourcePreferenceHasItsOwnScreenUnderSources() = androidx.compose.ui.test.runComposeUiTest {
        val sources = SourcesActions(emptySet(), emptyMap(), problem = false, saveKey = null, connectFree = { }, disconnect = {})
        setContent {
            LoadAzphaltFonts()
            CompositionLocalProvider(LocalCliAgentHost provides host) { Column { SectionScreen(SettingsSection.Sources, SettingsActions(sources = sources)) } }
        }
        onNodeWithTag("sources-open-list").assertExists()
        onNodeWithTag("sources-open-endpoint").assertExists()
        onNodeWithTag("sources-subscription-first").assertDoesNotExist()
        onNodeWithTag("sources-open-subscriptions").performClick()
        onNodeWithTag("sources-subscription-first").assertExists()
    }

    @Test
    fun anInstallGoesOnAfterTheScreenThatStartedItIsLeft() = kotlinx.coroutines.runBlocking {
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        var finished = false
        val slow = object : CliAgentHost by host {
            override suspend fun install(id: String): com.hereliesaz.geministrator.providers.cli.CliTestResult {
                release.await()
                finished = true
                return com.hereliesaz.geministrator.providers.cli.CliTestResult(true, "done", 0, 0)
            }
        }
        var job: kotlinx.coroutines.Job? = null
        val screen = launch { installOutlivingTheScreen(slow, "any").also { job = it }.join() }
        kotlinx.coroutines.yield()
        screen.cancel()
        release.complete(Unit)
        job!!.join()
        kotlin.test.assertTrue(finished)
    }
}

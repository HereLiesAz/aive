package com.hereliesaz.geministrator

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Everything the keeper can set, behind the gear, as sections of one panel. A section is only here when the platform offers it, and one
 * is open at a time. Sources is first; then Tools (the MCP servers), Repositories (the services that act on them), This device, and Other devices (the compute pool).
 */
internal class SettingsActions(
    val sources: SourcesActions? = null,
    val tools: ToolsActions? = null,
    val device: DeviceActions? = null,
    val compute: ComputeActions? = null,
    val repositories: RepositoryActions? = null,
    val store: StoreActions? = null,
    val queen: QueenActions? = null,
    val memory: MemoryActions? = null,
    val telemetry: TelemetryActions? = null,
    val agents: AgentsActions? = null,
    val chat: Boolean = false,
    val entire: EntireActions? = null,
    val schedules: SchedulesActions? = null,
    val artifacts: ArtifactsActions? = null,
    val localAgents: Boolean = false,
    val setup: SetupActions? = null,
) {
    /** The last launch failed for want of a working Source: the world's notice offers the way here. */
    val problem: Boolean get() = sources?.problem == true

    /** The sections there are, in order. */
    val sections: List<SettingsSection>
        get() = listOfNotNull(
            SettingsSection.Sources.takeIf { sources != null },
            SettingsSection.Tools.takeIf { tools != null },
            SettingsSection.Repositories.takeIf { repositories != null },
            SettingsSection.Device.takeIf { device?.offered == true },
            SettingsSection.LocalAgents.takeIf { localAgents },
            SettingsSection.Compute.takeIf { compute != null },
            SettingsSection.Schedules.takeIf { schedules != null },
            SettingsSection.Agents.takeIf { agents != null },
            SettingsSection.Chat.takeIf { chat },
            SettingsSection.Memory.takeIf { memory != null },
            SettingsSection.Artifacts.takeIf { artifacts != null },
            SettingsSection.Telemetry.takeIf { telemetry != null },
            SettingsSection.Entire.takeIf { entire != null },
            SettingsSection.Queen.takeIf { queen != null },
            SettingsSection.Store.takeIf { store != null },
            SettingsSection.Setup.takeIf { setup != null },
        )
}

/** The panel's sections. */
internal enum class SettingsSection(val title: String) { Sources("Sources"), Tools("Tools"), Repositories("Repositories"), Device("This device"), LocalAgents("Local agents"), Compute("Other devices"), Schedules("Schedules"), Agents("Remote agents"), Chat("Chat bots"), Memory("Memory"), Artifacts("Artifacts"), Telemetry("Traces"), Entire("Entire"), Queen("The queen"), Store("Store"), Setup("Setup file") }

/** The settings panel: a caption and a close, then a row per section, the open one showing its content. */
@Composable
internal fun SettingsPanel(settings: SettingsActions, onClose: () -> Unit, modifier: Modifier = Modifier, startOn: SettingsSection? = null) {
    val sections = settings.sections
    // Opens on what needs attention: a package file waiting to be read (Store), the Sources when they failed; otherwise every section is shut, so all of them are in view.
    var open by remember(sections) {
        mutableStateOf(startOn ?: if (settings.store?.pendingImport != null) SettingsSection.Store else if (settings.problem) SettingsSection.Sources else null)
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HudCaption("Settings", Modifier.weight(1f))
            HudIconButton(HudGlyph.Close, "Close settings", onClose, tag = "settings-close")
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            sections.forEach { section ->
                val shown = open == section
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { open = if (shown) null else section },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(section.title, style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = if (shown) HudInk else HudDim), modifier = Modifier.weight(1f))
                    Glyph(HudGlyph.Chevron, 16.dp, if (shown) HudInk else HudDim)
                }
                if (shown) when (section) {
                    SettingsSection.Sources -> settings.sources?.let { SourcesList(it) }
                    SettingsSection.Tools -> settings.tools?.let { ToolsSection(it) }
                    SettingsSection.Repositories -> settings.repositories?.let { RepositoriesSection(it) }
                    SettingsSection.Device -> settings.device?.let { DeviceSection(it) }
                    SettingsSection.LocalAgents -> LocalAgentsSection()
                    SettingsSection.Compute -> settings.compute?.let { ComputeSection(it) }
                    SettingsSection.Schedules -> settings.schedules?.let { SchedulesSection(it) }
                    SettingsSection.Agents -> settings.agents?.let { AgentsSection(it) }
                    SettingsSection.Chat -> ChatBotsSection()
                    SettingsSection.Artifacts -> settings.artifacts?.let { ArtifactsSection(it) }
                    SettingsSection.Memory -> settings.memory?.let { MemorySection(it) }
                    SettingsSection.Telemetry -> settings.telemetry?.let { TelemetrySection(it) }
                    SettingsSection.Entire -> settings.entire?.let { EntireSection(it) }
                    SettingsSection.Queen -> settings.queen?.let { QueenSection(it) }
                    SettingsSection.Store -> settings.store?.let { StoreSection(it) }
                    SettingsSection.Setup -> settings.setup?.let { SetupSection(it) }
                }
            }
        }
    }
}

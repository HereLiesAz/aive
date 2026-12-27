package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.settings_menu_title
import androidx.compose.ui.semantics.Role
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.settings_back
import com.hereliesaz.geministrator.resources.settings_close_named
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.settings_section_repositories
import com.hereliesaz.geministrator.resources.settings_section_schedules
import com.hereliesaz.geministrator.resources.settings_section_artifacts
import com.hereliesaz.geministrator.resources.settings_section_memory
import com.hereliesaz.geministrator.resources.settings_section_sources
import com.hereliesaz.geministrator.resources.settings_section_local_agents
import com.hereliesaz.geministrator.resources.settings_section_tools
import com.hereliesaz.geministrator.resources.settings_section_remote_agents
import com.hereliesaz.geministrator.resources.settings_section_store
import com.hereliesaz.geministrator.resources.settings_section_device
import com.hereliesaz.geministrator.resources.settings_section_other_devices
import com.hereliesaz.geministrator.resources.settings_section_chat_bots
import com.hereliesaz.geministrator.resources.settings_section_traces
import com.hereliesaz.geministrator.resources.settings_section_entire
import com.hereliesaz.geministrator.resources.settings_section_setup_file
import com.hereliesaz.geministrator.resources.settings_section_log
import org.jetbrains.compose.resources.StringResource
import com.hereliesaz.geministrator.resources.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
    /** The log setting is offered (the app turns it on; a test's empty set offers nothing). */
    val log: Boolean = false,
) {
    /** The last launch failed for want of a working Source: the world's notice offers the way here. */
    val problem: Boolean get() = sources?.problem == true

    /**
     * The sections of one place's dialog: what belongs to the swarm's hives (repositories, schedules, artifacts), to memory, to evolving (the
     * Sources and the other ways in, the tools, the Store), and what is left for Settings itself (this device, other devices, chat bots, traces,
     * Entire, the setup file).
     */
    fun sectionsIn(group: SettingsGroup): List<SettingsSection> = sections.filter { it.group == group }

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
            SettingsSection.Specialists.takeIf { memory?.specialists != null },
            SettingsSection.Chat.takeIf { chat },
            SettingsSection.MemoryModels.takeIf { memory?.keeper != null },
            SettingsSection.MemoryEngines.takeIf { memory?.keeper != null },
            SettingsSection.MemoryPolicy.takeIf { memory != null },
            SettingsSection.MemoryHabits.takeIf { memory?.keeper != null },
            SettingsSection.MemoryWrite.takeIf { memory?.keeper != null },
            SettingsSection.MemoryBanks.takeIf { memory?.keeper != null },
            SettingsSection.MemoryBackup.takeIf { memory?.keeper != null },
            SettingsSection.MemoryQueue.takeIf { memory?.keeper != null },
            SettingsSection.MemoryAgents.takeIf { memory?.hasAgentPages == true },
            SettingsSection.Artifacts.takeIf { artifacts != null },
            SettingsSection.Telemetry.takeIf { telemetry != null },
            SettingsSection.Entire.takeIf { entire != null },
            SettingsSection.Store.takeIf { store != null },
            SettingsSection.Setup.takeIf { setup != null },
            SettingsSection.Log.takeIf { log },
        )
}

/** Which dialog a section lives in: Settings is not a catch-all, so most sections sit in the tab they belong to. */
internal enum class SettingsGroup { Swarm, Memory, Evolve, Settings }

/** The sections. */
/** [lead] is the one line the index shows under the title; a section with none shows only its title. */
internal enum class SettingsSection(val title: StringResource, val group: SettingsGroup, val lead: StringResource? = null) {
    Repositories(Res.string.settings_section_repositories, SettingsGroup.Swarm, Res.string.places_repositories_lead),
    Schedules(Res.string.settings_section_schedules, SettingsGroup.Swarm, Res.string.places_schedules_lead),
    Artifacts(Res.string.settings_section_artifacts, SettingsGroup.Swarm, Res.string.places_artifacts_lead),
    MemoryModels(Res.string.memmodel_models_title, SettingsGroup.Memory),
    MemoryEngines(Res.string.memmodel_engines_title, SettingsGroup.Memory),
    MemoryPolicy(Res.string.memsec_policy, SettingsGroup.Memory, Res.string.memsec_policy_lead),
    MemoryHabits(Res.string.memsec_habits, SettingsGroup.Memory, Res.string.memsec_habits_lead),
    MemoryWrite(Res.string.memsec_write, SettingsGroup.Memory, Res.string.memsec_write_lead),
    MemoryBanks(Res.string.memsec_banks, SettingsGroup.Memory, Res.string.memsec_banks_lead),
    MemoryBackup(Res.string.memsec_backup, SettingsGroup.Memory),
    MemoryQueue(Res.string.memsec_queue, SettingsGroup.Memory, Res.string.memsec_queue_lead),
    MemoryAgents(Res.string.memsec_agents, SettingsGroup.Memory, Res.string.memsec_agents_lead),
    Sources(Res.string.settings_section_sources, SettingsGroup.Evolve, Res.string.sectionlead_sources),
    LocalAgents(Res.string.settings_section_local_agents, SettingsGroup.Evolve, Res.string.sectionlead_localagents),
    Tools(Res.string.settings_section_tools, SettingsGroup.Evolve, Res.string.sectionlead_tools),
    Agents(Res.string.settings_section_remote_agents, SettingsGroup.Evolve, Res.string.sectionlead_agents),
    Specialists(Res.string.specialists_title, SettingsGroup.Evolve, Res.string.sectionlead_specialists),
    Store(Res.string.settings_section_store, SettingsGroup.Evolve, Res.string.sectionlead_store),
    Device(Res.string.settings_section_device, SettingsGroup.Settings, Res.string.sectionlead_device),
    Compute(Res.string.settings_section_other_devices, SettingsGroup.Settings, Res.string.sectionlead_compute),
    Chat(Res.string.settings_section_chat_bots, SettingsGroup.Settings, Res.string.sectionlead_chat),
    Telemetry(Res.string.settings_section_traces, SettingsGroup.Settings, Res.string.sectionlead_telemetry),
    Entire(Res.string.settings_section_entire, SettingsGroup.Settings, Res.string.sectionlead_entire),
    Setup(Res.string.settings_section_setup_file, SettingsGroup.Settings, Res.string.sectionlead_setup),
    Log(Res.string.settings_section_log, SettingsGroup.Settings, Res.string.sectionlead_log),
}

/** Settings itself: the few things that are about this device and the app, each its own screen. */
@Composable
internal fun SettingsPanel(settings: SettingsActions, onClose: () -> Unit, modifier: Modifier = Modifier, startOn: SettingsSection? = null) {
    CompositionLocalProvider(LocalBackSurface provides BackSurface.Settings) {
        SectionMenu(stringResource(Res.string.settings_menu_title), settings, SettingsGroup.Settings, onClose, modifier, startOn)
    }
}

/**
 * A dialog's list of sections, each a row that opens its own screen in place of the list (with a way back), never an accordion that unfolds
 * a long list under a row. [startOn] opens a screen at once (the Sources when they failed, the Store when a package file waits), and again
 * each time it or [jump] changes; when it goes back to null the screen on show stays. [extra] is a screen of the surrounding dialog's own,
 * listed first (inline menus only).
 */
@Composable
internal fun SectionMenu(
    title: String, settings: SettingsActions, group: SettingsGroup, onClose: (() -> Unit)?, modifier: Modifier = Modifier,
    startOn: SettingsSection? = null, header: @Composable () -> Unit = {}, extra: MenuScreen? = null, jump: Int = 0,
) {
    val sections = settings.sectionsIn(group)
    val target = startOn?.takeIf { it in sections }
    var open by remember { mutableStateOf(target) }
    var extraOpen by remember { mutableStateOf(false) }
    // Whether the screen on show was reached by a jump rather than a tap on its row: a jump to failed Sources goes on to their list.
    var jumped by remember { mutableStateOf(target != null) }
    // A jump to a section (the Sources when they failed, a package for the Store) leaves the dialog's own screen.
    LaunchedEffect(target, jump) { if (target != null) { open = target; extraOpen = false; jumped = true } }
    val shown = open?.takeIf { it in sections }
    val jumpedBy = jump.takeIf { jumped }
    // A menu with a way to close is a dialog of its own: the one frame, its header (back, the page's name, close) fixed above the scrolling page.
    if (onClose != null) {
        if (shown != null) BackFromHere { open = null }
        DialogFrame(shown?.let { stringResource(it.title) } ?: title, modifier, onBack = if (shown != null) ({ open = null }) else null, onClose = onClose) {
            if (shown == null) {
                header()
                sections.forEach { section ->
                    NavRow(
                        stringResource(section.title), sectionSummary(section, settings), { open = section; jumped = false },
                        tag = "settings-open-${section.name.lowercase()}",
                    )
                }
            } else SectionScreen(shown, settings, jumpedBy)
        }
        return
    }
    // Inside another dialog's frame (the Swarm and Evolve places list their sections under what they show): the list, and a page in its place.
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val current = shown
        if (extra != null && extraOpen) {
            PageHeader(extra.title) { extraOpen = false }
            Column(Modifier.fillMaxWidth().listScroll(460.dp)) { extra.content() }
        } else if (current == null) {
            header()
            Column(Modifier.fillMaxWidth().listScroll(420.dp)) {
                extra?.let { NavRow(it.title, it.summary, { extraOpen = true }, tag = it.tag) }
                sections.forEach { section ->
                    NavRow(
                        stringResource(section.title), sectionSummary(section, settings), { open = section; jumped = false },
                        tag = "settings-open-${section.name.lowercase()}",
                    )
                }
            }
        } else {
            PageHeader(stringResource(current.title)) { open = null }
            Column(Modifier.fillMaxWidth().listScroll(460.dp)) { SectionScreen(current, settings, jumpedBy) }
        }
    }
}

/** One section's own screen. [jump] counts the jumps that led here; null when its row was tapped. */
@Composable
internal fun SectionScreen(section: SettingsSection, settings: SettingsActions, jump: Int? = null) {
    when (section) {
        SettingsSection.Sources -> settings.sources?.let { SourcesMenu(it, jump) }
        SettingsSection.Tools -> settings.tools?.let { ToolsSection(it) }
        SettingsSection.Repositories -> settings.repositories?.let { RepositoriesSection(it) }
        SettingsSection.Device -> settings.device?.let { DeviceSection(it) }
        SettingsSection.LocalAgents -> LocalAgentsSection()
        SettingsSection.Compute -> settings.compute?.let { ComputeSection(it) }
        SettingsSection.Schedules -> settings.schedules?.let { SchedulesSection(it) }
        SettingsSection.Agents -> settings.agents?.let { AgentsSection(it) }
        SettingsSection.Specialists -> settings.memory?.specialists?.let { SpecialistsPanel(it) }
        SettingsSection.Chat -> ChatBotsSection()
        SettingsSection.Artifacts -> settings.artifacts?.let { ArtifactsSection(it) }
        SettingsSection.MemoryModels, SettingsSection.MemoryEngines, SettingsSection.MemoryPolicy, SettingsSection.MemoryHabits,
        SettingsSection.MemoryWrite, SettingsSection.MemoryBanks, SettingsSection.MemoryBackup, SettingsSection.MemoryQueue,
        SettingsSection.MemoryAgents -> settings.memory?.let { MemoryPage(section, it) }
        SettingsSection.Telemetry -> settings.telemetry?.let { TelemetrySection(it) }
        SettingsSection.Entire -> settings.entire?.let { EntireSection(it) }
        SettingsSection.Store -> settings.store?.let { StoreSection(it, settings.sources) }
        SettingsSection.Setup -> settings.setup?.let { SetupSection(it) }
        SettingsSection.Log -> LogSection()
    }
}

package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.configurableStages
import com.hereliesaz.geministrator.memory.memoryModelRows
import com.hereliesaz.geministrator.resources.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource

/*
 * Memory is a short index of pages (SettingsSection.Memory*, drawn by SectionMenu), each page holding only its own controls. This file maps a
 * page to the panels that were once stacked in one long list, and words the index's one-line status. Presentation only: no state moved.
 */

/** One memory page's own screen: only the controls of that page. */
@Composable
internal fun MemoryPage(section: SettingsSection, memory: MemoryActions) {
    val now by memory.settings.collectAsState()
    val keeper = memory.keeper
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (section) {
            SettingsSection.MemoryModels -> keeper?.let { MemoryModelsList(it.controller) }
            SettingsSection.MemoryEngines -> keeper?.let { MemoryEnginesList(it.controller, now) }
            SettingsSection.MemoryPolicy -> {
                // Which writing roles are asked to name a bisociation pair (docs/Bisociation.md); the gate's logic is not here, only the list.
                val asked by com.hereliesaz.geministrator.orchestration.BisociationRoles.enabled.collectAsState()
                Text(stringResource(Res.string.bisoc_roles_label), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
                Text(stringResource(Res.string.bisoc_roles_detail), style = TextStyle(fontFamily = hudSerif(), fontSize = 15.sp, color = HudInk.copy(alpha = 0.6f)))
                com.hereliesaz.geministrator.orchestration.BisociationRoles.DEFAULT.sorted().forEach { roleId ->
                    DeviceSwitch(
                        com.hereliesaz.geministrator.orchestration.BisociationRoles.displayName(roleId), roleId in asked, "bisociation-role-$roleId",
                    ) { on -> com.hereliesaz.geministrator.orchestration.BisociationRoles.set(roleId, on) }
                }
                // Recall from entry points: off until switched on; for a very large memory (docs/architecture/BOUNDED_MEMORY.md).
                DeviceSwitch(
                    stringResource(Res.string.memsub_label), now.subgraphRecall, "memory-subgraph-recall",
                    detail = stringResource(if (now.subgraphRecall) Res.string.memsub_detail_on else Res.string.memsub_detail_off),
                ) { on -> memory.update { it.copy(subgraphRecall = on) } }
                // Generations reach: keep only the nearest banks' recall indexes in RAM; recall results do not change.
                DeviceSwitch(
                    stringResource(Res.string.memreach_label), now.generationsReach > 0, "memory-generations-reach",
                    detail = stringResource(if (now.generationsReach > 0) Res.string.memreach_detail_on else Res.string.memreach_detail_off),
                ) { on -> memory.update { it.copy(generationsReach = if (on) com.hereliesaz.geministrator.memory.MemoryLayerSettings.LIMITED_GENERATIONS_REACH else 0) } }
                // Idle creatures weigh memories by how relevant each finds them: off until switched on, because it spends tokens.
                DeviceSwitch(
                    stringResource(Res.string.memsort_label), now.creaturesSortMemory, "memory-creatures-sort",
                    detail = stringResource(if (now.creaturesSortMemory) Res.string.memsort_detail_on else Res.string.memsort_detail_off),
                ) { on -> memory.update { it.copy(creaturesSortMemory = on) } }
                keeper?.let { MemoryPolicyControls(it.controller, now) }
            }
            SettingsSection.MemoryHabits -> keeper?.let { MemoryHabitsPanel(it) }
            SettingsSection.MemoryWrite -> keeper?.let {
                MemoryImportWriteControls(it)
                MemoryImportPanel(it)
                BisociatePanel(it)
                MechanismProposalsPanel(it)
            }
            SettingsSection.MemoryBanks -> keeper?.let {
                MemoryBankPanel(it)
                MemoryInspectPanel(it)
            }
            SettingsSection.MemoryBackup -> keeper?.let { MemoryKeeperPanel(it) }
            SettingsSection.MemoryQueue -> keeper?.let {
                MemoryQueuePanel(it)
                MemoryResponsibilitiesPanel(it)
            }
            SettingsSection.MemoryAgents -> {
                memory.peers?.let { PeerThreadsPanel(it) }
                memory.claims?.let { AgentClaimsPanel(it) }
                memory.specialists?.let { SpecialistsPanel(it) }
                memory.dissent?.let { DissentPanel(it) }
                memory.peerRetention?.let { PeerRetentionPanel(it) }
            }
            else -> Unit
        }
    }
}

/** The one line under a section's title in the index, or null for a section with no summary. */
@Composable
internal fun sectionSummary(section: SettingsSection, settings: SettingsActions): String? {
    val memory = settings.memory
    val line: SectionLine = when {
        section == SettingsSection.MemoryModels && memory?.keeper != null -> {
            val manager = memory.keeper.controller.localModels
            val statuses by (manager?.models ?: remember { MutableStateFlow(emptyList()) }).collectAsState()
            modelsLine(manager != null, memoryModelRows(statuses))
        }
        section == SettingsSection.MemoryEngines && memory != null -> {
            val now by memory.settings.collectAsState()
            enginesLine(configurableStages().map { now.engineFor(it).kind })
        }
        section == SettingsSection.MemoryBackup && memory?.keeper != null -> {
            val usage by memory.keeper.controller.rawUsage.collectAsState()
            heldLine(usage.episodes)
        }
        else -> SectionLine.Lead
    }
    return when (line) {
        SectionLine.Lead -> section.lead?.let { stringResource(it) }
        is SectionLine.ModelsInstalled -> stringResource(Res.string.memsec_models_installed, line.installed, line.total)
        SectionLine.ModelsUnavailable -> stringResource(Res.string.memmodel_models_none)
        is SectionLine.EnginesOnModels -> stringResource(Res.string.memsec_engines_on_models, line.onModels, line.total)
        is SectionLine.Held -> if (line.episodes == 0) stringResource(Res.string.memctl_held_none) else stringResource(Res.string.memctl_held, line.episodes)
    }
}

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
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.configurableStages
import com.hereliesaz.geministrator.memory.memoryModelRows
import com.hereliesaz.geministrator.memory.MemoryAttentionChoice
import com.hereliesaz.geministrator.resources.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource

/*
 * Memory is a window of side tabs, one a page (SettingsSection.Memory*, drawn by SectionMenu). A page with more than one thing on it is itself only rows,
 * each a screen of its own (SubScreens). This file maps a page to them and words each tab's one-line status. Presentation only.
 */

/** One memory page's own screen: its controls, or the rows leading to them. */
@Composable
internal fun MemoryPage(section: SettingsSection, memory: MemoryActions) {
    val now by memory.settings.collectAsState()
    val keeper = memory.keeper
    Column(Modifier.fillMaxWidth()) {
        when (section) {
            SettingsSection.MemoryModels -> keeper?.let { MemoryModelsList(it.controller) }
            SettingsSection.MemoryEngines -> keeper?.let { MemoryEnginesList(it.controller, now) }
            SettingsSection.MemoryPolicy -> SubScreens(
                listOfNotNull(
                    MenuScreen(stringResource(Res.string.bisoc_roles_label), stringResource(Res.string.rowlead_writers), "memory-page-writers") { WriterRoles() },
                    MenuScreen(
                        stringResource(Res.string.memsort_label),
                        stringResource(if (now.creaturesSortMemory) Res.string.affordance_on else Res.string.affordance_off),
                        "memory-page-sorting",
                    ) {
                        // Idle creatures weigh memories by how relevant each finds them: off until switched on, because it spends tokens.
                        DeviceSwitch(
                            stringResource(Res.string.memsort_label), now.creaturesSortMemory, "memory-creatures-sort",
                            detail = stringResource(if (now.creaturesSortMemory) Res.string.memsort_detail_on else Res.string.memsort_detail_off),
                        ) { on -> memory.update { it.copy(creaturesSortMemory = on) } }
                    },
                    keeper?.let {
                        MenuScreen(stringResource(Res.string.memmodel_policy_title), stringResource(Res.string.rowlead_consolidation), "memory-page-consolidation") {
                            MemoryConsolidationControls(it.controller, now)
                        }
                    },
                    keeper?.let {
                        MenuScreen(
                            stringResource(Res.string.memmodel_attention_title),
                            attentionLabel(MemoryAttentionChoice.nearest(now.attentionLevel)), "memory-page-attention",
                        ) { MemoryAttentionControls(it.controller, now) }
                    },
                ),
            )
            SettingsSection.MemoryHabits -> keeper?.let { MemoryHabitsPanel(it, memory.habitOffers) }
            SettingsSection.MemoryWrite -> keeper?.let { MemoryWritePages(it) }
            SettingsSection.MemoryBanks -> keeper?.let { MemoryBankPages(it) }
            SettingsSection.MemoryBackup -> keeper?.let { MemoryKeeperPanel(it) }
            SettingsSection.MemoryQueue -> keeper?.let { MemoryQueuePages(it) }
            SettingsSection.MemoryAgents -> SubScreens(
                listOfNotNull(
                    memory.peers?.let { MenuScreen(stringResource(Res.string.peerthreads_title), stringResource(Res.string.rowlead_threads), "memory-page-threads") { PeerThreadsPanel(it) } },
                    memory.claims?.let { MenuScreen(stringResource(Res.string.agentclaims_title), stringResource(Res.string.rowlead_claims), "memory-page-claims") { AgentClaimsPanel(it) } },
                    memory.dissent?.let { MenuScreen(stringResource(Res.string.dissent_title), stringResource(Res.string.rowlead_objections), "memory-page-objections") { DissentPanel(it) } },
                    memory.peerRetention?.let { MenuScreen(stringResource(Res.string.peerretention_title), stringResource(Res.string.rowlead_retention), "memory-page-retention") { PeerRetentionPanel(it) } },
                ),
            )
            else -> Unit
        }
    }
}

/** Which writing roles are asked to name a bisociation pair (docs/Bisociation.md); the gate's logic is not here, only the list. */
@Composable
private fun WriterRoles() {
    val asked by com.hereliesaz.geministrator.orchestration.BisociationRoles.enabled.collectAsState()
    Text(stringResource(Res.string.bisoc_roles_detail), style = deviceDim)
    com.hereliesaz.geministrator.orchestration.BisociationRoles.DEFAULT.sorted().forEach { roleId ->
        DeviceSwitch(
            com.hereliesaz.geministrator.orchestration.BisociationRoles.displayName(roleId), roleId in asked, "bisociation-role-$roleId",
        ) { on -> com.hereliesaz.geministrator.orchestration.BisociationRoles.set(roleId, on) }
    }
}

/** Write and import: each way in, and the two things offered from what is written, a screen of its own. */
@Composable
private fun MemoryWritePages(keeper: MemoryKeeperActions) {
    // Text sent to be bisociated (a goal row, an open memory) lands on that screen, not on the rows.
    SubScreens(
        listOfNotNull(
            // A chat export is a file: with no file picker there is nothing to offer.
            keeper.files?.let {
                MenuScreen(stringResource(Res.string.memadd_import_title), stringResource(Res.string.rowlead_chat), "memory-page-chat") { ChatImportControls(keeper) }
            },
            MenuScreen(stringResource(Res.string.memadd_write_title), stringResource(Res.string.rowlead_write), "memory-page-write") {
                ShownSwarm(keeper.controller)
                WriteMemoryControls(keeper)
            },
            MenuScreen(stringResource(Res.string.mempanel_import_title), stringResource(Res.string.rowlead_swarm), "memory-page-swarm-import") { MemoryImportPanel(keeper) },
            MenuScreen(stringResource(Res.string.bisociate_title), stringResource(Res.string.rowlead_bisociate), "memory-page-bisociate") { BisociatePanel(keeper) },
            MenuScreen(stringResource(Res.string.mechprop_title), stringResource(Res.string.rowlead_mechanisms), "memory-page-mechanisms") {
                ShownSwarm(keeper.controller)
                MechanismProposalsPanel(keeper)
            },
        ),
        startOn = if (BisociateSeed.waiting) "memory-page-bisociate" else null,
    )
}

/** Banks and history: which swarm is shown, its notes as a list and as a map, widening a neighborhood, and looking at one memory. */
@Composable
private fun MemoryBankPages(keeper: MemoryKeeperActions) {
    val bank = shownBank(keeper.controller)
    val shown = bank?.let { stringResource(Res.string.memshown_swarm, it) } ?: stringResource(Res.string.mempanel_bank_none)
    SubScreens(
        listOf(
            MenuScreen(stringResource(Res.string.mempanel_bank_title), shown, "memory-page-bank") { MemoryBankPanel(keeper) },
            MenuScreen(stringResource(Res.string.notelist_title), stringResource(Res.string.notelist_lead), "memory-page-notes") { MemoryNotesList(keeper) },
            MenuScreen(stringResource(Res.string.notemap_title), stringResource(Res.string.notemap_summary), "memory-page-map") { MemoryNotesMap(keeper) },
            MenuScreen(stringResource(Res.string.mempanel_bank_expand_title), stringResource(Res.string.rowlead_widen), "memory-page-widen") { MemoryWidenPanel(keeper) },
            MenuScreen(stringResource(Res.string.mempanel_inspect_title), shown, "memory-page-inspect") { MemoryInspectPanel(keeper) },
        ),
    )
}

/** Queue and work: what consolidation is doing, what memory does on its own, and what it has cost and delivered. */
@Composable
private fun MemoryQueuePages(keeper: MemoryKeeperActions) {
    SubScreens(
        listOfNotNull(
            MenuScreen(stringResource(Res.string.mempanel_queue_title), stringResource(Res.string.rowlead_queue), "memory-page-queue") { MemoryQueuePanel(keeper) },
            if (keeper.controller.responsibilities.isEmpty()) null
            else MenuScreen(stringResource(Res.string.memresp_title), stringResource(Res.string.rowlead_responsibilities), "memory-page-responsibilities") { MemoryResponsibilitiesPanel(keeper) },
            MenuScreen(stringResource(Res.string.mempanel_cost_title), stringResource(Res.string.rowlead_cost), "memory-page-cost") { MemorySummaryCost(keeper) },
            MenuScreen(stringResource(Res.string.memqueue_delivered_title), stringResource(Res.string.rowlead_delivered), "memory-page-delivered") { DeliveredMemoryCounts(keeper) },
        ),
    )
}

/** The swarm whose memory the pages show: the one chosen, else the first there is; null while none has remembered anything. */
@Composable
internal fun shownBank(controller: MemoryLayerController): String? {
    val known by controller.knownBanks.collectAsState()
    val selected by controller.selectedBank.collectAsState()
    return selected ?: known.firstOrNull()
}

/** Names that swarm, at the top of a screen that depends on it. */
@Composable
internal fun ShownSwarm(controller: MemoryLayerController) {
    shownBank(controller)?.let { Text(stringResource(Res.string.memshown_swarm, it), style = deviceDim) }
}

/** The one line at the top of a section's tab, or null for a section with no summary. */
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

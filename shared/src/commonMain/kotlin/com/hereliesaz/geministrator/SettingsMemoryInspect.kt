package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.affordance_more
import com.hereliesaz.geministrator.resources.bisociate_from_here
import com.hereliesaz.geministrator.resources.mempanel_inspect_around
import com.hereliesaz.geministrator.resources.mempanel_inspect_around_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_failed
import com.hereliesaz.geministrator.resources.mempanel_inspect_history
import com.hereliesaz.geministrator.resources.mempanel_inspect_history_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_lead
import com.hereliesaz.geministrator.resources.mempanel_inspect_levels
import com.hereliesaz.geministrator.resources.mempanel_inspect_levels_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_links
import com.hereliesaz.geministrator.resources.mempanel_inspect_links_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_outline
import com.hereliesaz.geministrator.resources.mempanel_inspect_outline_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_pick
import com.hereliesaz.geministrator.resources.meminspect_one
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory: look at one memory of the shown swarm: its earlier wordings (the controller's history), its links with their
 * pair summaries, the summary levels above it, the whole summary tree of its session (MemoryInspection) and the other sessions around the same time. The list is one screen and the
 * memory opened from it another, under the frame's one back. Read-only. Pure pieces are MemoryInspectLogic.kt.
 */

/** How many memories the list shows before more are asked for. */
private const val LISTED = 24

private val inspectTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

@Composable
internal fun MemoryInspectPanel(keeper: MemoryKeeperActions) {
    val controller = keeper.controller
    val scope = rememberLoggedScope()
    val revision by controller.webRevision.collectAsState()
    val selected by controller.selectedBank.collectAsState()
    val known by controller.knownBanks.collectAsState()
    // What is open belongs to the swarm it was read from: another swarm starts at its own list.
    var looking by remember(selected) { mutableStateOf<MemoryInspected?>(null) }
    var failed by remember(selected) { mutableStateOf(false) }
    val bank = selected ?: known.firstOrNull()
    // The newest memories, as many as were asked for and one more, which says that there are more. Null until they are read.
    var asked by remember(bank) { mutableIntStateOf(LISTED) }
    var memories by remember(bank) { mutableStateOf<List<MemoryNode>?>(null) }
    LaunchedEffect(controller, bank, revision, asked) {
        try {
            memories = bank?.let { controller.memories(it, asked + 1) }.orEmpty()
            failed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            failed = true
        }
    }
    val place = LocalWorldPlace.current

    fun look(node: MemoryNode) {
        val from = bank ?: return
        scope.launch {
            try {
                looking = inspect(controller.around(from, node), node, controller.history(from, node.id), controller.sessionsAround(from, node))
                failed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failed = true
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val open = looking
        ShownSwarm(controller)
        if (open == null) {
            Text(stringResource(Res.string.mempanel_inspect_lead), style = deviceDim)
            if (memories?.isEmpty() == true) Text(stringResource(Res.string.mempanel_inspect_none), style = deviceDim)
            memories.orEmpty().take(asked).forEach { node ->
                TapItem({ look(node) }, stringResource(Res.string.mempanel_inspect_pick, memoryTitle(node)), tag = "memory-inspect-${node.id.value}") {
                    Text(memoryTitle(node), style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
                }
            }
            if (memories.orEmpty().size > asked) HudAction(stringResource(Res.string.affordance_more), { asked += LISTED }, tag = "memory-inspect-more")
        } else {
            PageHeader(stringResource(Res.string.meminspect_one), tag = "memory-inspect-back") { looking = null }
            Text(open.node.text, style = deviceDim)
            HudAction(stringResource(Res.string.bisociate_from_here), { BisociateSeed.offer(open.node.text); place?.openMemory(SettingsSection.MemoryWrite) }, tag = "memory-inspect-bisociate")

            Text(stringResource(Res.string.mempanel_inspect_history), style = inspectTitle)
            if (open.history.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_history_none), style = deviceDim)
            open.history.forEach { SectionItem { Text(it.text, style = deviceDim) } }

            Text(stringResource(Res.string.mempanel_inspect_links), style = inspectTitle)
            if (open.links.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_links_none), style = deviceDim)
            StepThrough(open.links, step = 24, tag = "memory-inspect-links-more") { row ->
                SectionItem { Text(memoryTitle(row.partner), style = deviceDim) }
            }

            Text(stringResource(Res.string.mempanel_inspect_levels), style = inspectTitle)
            if (open.levels.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_levels_none), style = deviceDim)
            open.levels.forEach { SectionItem { Text(it.text, style = deviceDim) } }

            Text(stringResource(Res.string.mempanel_inspect_outline), style = inspectTitle)
            if (open.outline.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_outline_none), style = deviceDim)
            StepThrough(open.outline, step = 100, tag = "memory-inspect-outline-more") { row ->
                // Depth is shown by indenting with spaces, not by words.
                SectionItem { Text("  ".repeat(row.level.coerceIn(0, 8)) + row.node.text, style = deviceDim) }
            }

            Text(stringResource(Res.string.mempanel_inspect_around), style = inspectTitle)
            if (open.around.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_around_none), style = deviceDim)
            StepThrough(open.around, step = 24, tag = "memory-inspect-around-more") { session ->
                SectionItem { Text(session, style = deviceDim) }
            }
        }
        if (failed) Text(stringResource(Res.string.mempanel_inspect_failed), style = deviceDim)
    }
}

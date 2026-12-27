package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.hereliesaz.geministrator.resources.bisociate_from_here
import com.hereliesaz.geministrator.resources.mempanel_cost_calls
import com.hereliesaz.geministrator.resources.mempanel_cost_engine
import com.hereliesaz.geministrator.resources.mempanel_cost_made
import com.hereliesaz.geministrator.resources.mempanel_cost_none
import com.hereliesaz.geministrator.resources.mempanel_cost_title
import com.hereliesaz.geministrator.resources.mempanel_inspect_close
import com.hereliesaz.geministrator.resources.mempanel_inspect_failed
import com.hereliesaz.geministrator.resources.mempanel_inspect_history
import com.hereliesaz.geministrator.resources.mempanel_inspect_history_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_lead
import com.hereliesaz.geministrator.resources.mempanel_inspect_levels
import com.hereliesaz.geministrator.resources.mempanel_inspect_levels_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_link_pair
import com.hereliesaz.geministrator.resources.mempanel_inspect_links
import com.hereliesaz.geministrator.resources.mempanel_inspect_links_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_outline
import com.hereliesaz.geministrator.resources.mempanel_inspect_outline_none
import com.hereliesaz.geministrator.resources.mempanel_inspect_pick
import com.hereliesaz.geministrator.resources.mempanel_inspect_title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory: look at one memory of the shown swarm: its earlier wordings (the controller's history), its links with their
 * pair summaries, the summary levels above it and the whole summary tree of its session (MemoryInspection), and what summarizing
 * has cost (summaryMetrics). Read-only. Pure pieces are MemoryInspectLogic.kt.
 */

private val inspectTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

@Composable
internal fun MemoryInspectPanel(keeper: MemoryKeeperActions) {
    val controller = keeper.controller
    val scope = rememberLoggedScope()
    val snapshot by controller.snapshot.collectAsState()
    val selected by controller.selectedBank.collectAsState()
    val known by controller.knownBanks.collectAsState()
    val metrics by controller.summaryMetrics.collectAsState()
    var looking by remember { mutableStateOf<MemoryInspected?>(null) }
    var failed by remember { mutableStateOf(false) }
    val memories = inspectableMemories(snapshot)
    val place = LocalWorldPlace.current

    fun look(node: MemoryNode) {
        val bank = selected ?: known.firstOrNull() ?: return
        scope.launch {
            try {
                looking = inspect(snapshot, node, controller.history(bank, node.id))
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (open != null) { BackFromHere { looking = null }; HudBackButton({ looking = null }, tag = "memory-inspect-back") }
            Text(stringResource(Res.string.mempanel_inspect_title), style = inspectTitle)
        }
        Text(stringResource(Res.string.mempanel_inspect_lead), style = deviceDim)
        if (open == null) {
            if (memories.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_none), style = deviceDim)
            memories.forEach { node ->
                TapItem({ look(node) }, stringResource(Res.string.mempanel_inspect_pick, memoryTitle(node)), tag = "memory-inspect-${node.id.value}") {
                    Text(memoryTitle(node), style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
                }
            }
        } else {
            Text(memoryTitle(open.node, max = 200), style = deviceDim)
            HudAction(stringResource(Res.string.bisociate_from_here), { BisociateSeed.offer(open.node.text); place?.openMemory(SettingsSection.MemoryWrite) }, tag = "memory-inspect-bisociate")

            Text(stringResource(Res.string.mempanel_inspect_history), style = inspectTitle)
            if (open.history.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_history_none), style = deviceDim)
            open.history.forEach { SectionItem { Text(memoryTitle(it, max = 200), style = deviceDim) } }

            Text(stringResource(Res.string.mempanel_inspect_links), style = inspectTitle)
            if (open.links.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_links_none), style = deviceDim)
            open.links.forEach { row ->
                val partner = row.partner?.let { memoryTitle(it) }.orEmpty()
                val summary = row.summary?.let { memoryTitle(it, max = 200) }
                SectionItem { Text(if (summary == null) partner else stringResource(Res.string.mempanel_inspect_link_pair, partner, summary), style = deviceDim) }
            }

            Text(stringResource(Res.string.mempanel_inspect_levels), style = inspectTitle)
            if (open.levels.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_levels_none), style = deviceDim)
            open.levels.forEach { SectionItem { Text(memoryTitle(it, max = 200), style = deviceDim) } }

            Text(stringResource(Res.string.mempanel_inspect_outline), style = inspectTitle)
            if (open.outline.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_outline_none), style = deviceDim)
            open.outline.forEach { row ->
                // Depth is shown by indenting with spaces, not by words.
                SectionItem { Text("  ".repeat(row.level.coerceIn(0, 8)) + memoryTitle(row.node, max = 160), style = deviceDim) }
            }

            HudAction(stringResource(Res.string.mempanel_inspect_close), { looking = null }, tag = "memory-inspect-close")
        }
        if (failed) Text(stringResource(Res.string.mempanel_inspect_failed), style = deviceDim)

        Text(stringResource(Res.string.mempanel_cost_title), style = inspectTitle)
        if (!hasSummaryCost(metrics)) {
            Text(stringResource(Res.string.mempanel_cost_none), style = deviceDim)
        } else {
            Text(stringResource(Res.string.mempanel_cost_calls, metrics.modelCalls, metrics.modelFailures, metrics.embeddingCalls, metrics.embeddingFailures), style = deviceDim)
            Text(
                stringResource(Res.string.mempanel_cost_made, metrics.summaries, metrics.pairSummaries, metrics.pairSummaryViolations, metrics.treeNodes, summarySeconds(metrics).toInt()),
                style = deviceDim,
            )
            metrics.byEngine.entries.sortedBy { it.key }.forEach { (engine, count) ->
                SectionItem { Text(stringResource(Res.string.mempanel_cost_engine, engine, count), style = deviceDim) }
            }
        }
    }
}

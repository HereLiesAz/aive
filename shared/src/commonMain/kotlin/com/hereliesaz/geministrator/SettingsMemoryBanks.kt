package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.mempanel_bank_choose
import com.hereliesaz.geministrator.resources.mempanel_bank_expand_by
import com.hereliesaz.geministrator.resources.mempanel_bank_expand_do
import com.hereliesaz.geministrator.resources.mempanel_bank_expand_done
import com.hereliesaz.geministrator.resources.mempanel_bank_expand_grows
import com.hereliesaz.geministrator.resources.mempanel_bank_expand_lead
import com.hereliesaz.geministrator.resources.mempanel_bank_expand_reason
import com.hereliesaz.geministrator.resources.mempanel_bank_expand_takes
import com.hereliesaz.geministrator.resources.mempanel_bank_expansion_row
import com.hereliesaz.geministrator.resources.mempanel_bank_lead
import com.hereliesaz.geministrator.resources.mempanel_bank_neighborhoods
import com.hereliesaz.geministrator.resources.mempanel_bank_none
import com.hereliesaz.geministrator.resources.mempanel_bank_shown
import com.hereliesaz.geministrator.resources.mempanel_bank_unreadable
import com.hereliesaz.geministrator.resources.memctl_failed
import com.hereliesaz.geministrator.resources.memctl_cancel
import com.hereliesaz.geministrator.resources.memwiden_confirm
import com.hereliesaz.geministrator.resources.memwiden_none
import com.hereliesaz.geministrator.resources.memwiden_yes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory: which swarm's memory the other lists show (selectBank), the banks that cannot be read, the record of widened
 * neighborhoods (lineageLog) and widening one to include another (expandProject, appended to the record, never removing).
 */

private val bankTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

@Composable
internal fun MemoryBankPanel(keeper: MemoryKeeperActions) {
    val controller = keeper.controller
    val scope = rememberLoggedScope()
    val known by controller.knownBanks.collectAsState()
    val selected by controller.selectedBank.collectAsState()
    val unreadable by controller.unreadableBanks.collectAsState()
    var failed by remember { mutableStateOf(false) }
    val rows = bankRows(known, selected, unreadable)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.mempanel_bank_lead), style = deviceDim)
        if (rows.isEmpty()) Text(stringResource(Res.string.mempanel_bank_none), style = deviceDim)
        rows.forEach { row ->
            ChoiceItem(
                row.selected, {
                    scope.launch {
                        failed = try {
                            controller.selectBank(row.bank)
                            false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            true
                        }
                    }
                }, stringResource(Res.string.mempanel_bank_choose, row.bank),
                tag = "memory-bank-${row.bank}", enabled = !row.selected && !row.unreadable,
            ) {
                Text(
                    if (row.unreadable) stringResource(Res.string.mempanel_bank_unreadable, row.bank)
                    else if (row.selected) stringResource(Res.string.mempanel_bank_shown, row.bank)
                    else row.bank,
                    style = deviceDim,
                )
            }
        }
        if (failed) Text(stringResource(Res.string.memctl_failed), style = deviceDim)
    }
}

/** The record of widened neighborhoods, and widening one more: permanent, so it asks first. */
@Composable
internal fun MemoryWidenPanel(keeper: MemoryKeeperActions) {
    val controller = keeper.controller
    val scope = rememberLoggedScope()
    val log by controller.lineageLog.collectAsState()
    var grows by remember { mutableStateOf<String?>(null) }
    var takes by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var doneRow by remember { mutableStateOf<Pair<String, String>?>(null) }
    val neighborhoods = lineageNeighborhoods(log)

    fun work(block: suspend () -> Unit) {
        scope.launch {
            failed = try {
                block()
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                true
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val expansions = expansionRows(log)
        if (neighborhoods.isNotEmpty()) {
            Text(stringResource(Res.string.mempanel_bank_neighborhoods), style = bankTitle)
            expansions.forEach { (grew, took) ->
                SectionItem { Text(stringResource(Res.string.mempanel_bank_expansion_row, grew, took), style = deviceDim) }
            }
        }
        if (neighborhoods.size <= 1) Text(stringResource(Res.string.memwiden_none), style = deviceDim)
        if (neighborhoods.size > 1) {
            Text(stringResource(Res.string.mempanel_bank_expand_lead), style = deviceDim)
            neighborhoods.forEach { id ->
                if (id != grows) SectionItem { HudAction(stringResource(Res.string.mempanel_bank_expand_grows, id), { grows = id; asking = false }, tag = "memory-expand-grows-$id") }
            }
            neighborhoods.forEach { id ->
                if (id != takes && id != grows) SectionItem { HudAction(stringResource(Res.string.mempanel_bank_expand_takes, id), { takes = id; asking = false }, tag = "memory-expand-takes-$id") }
            }
            grows?.let { Text(stringResource(Res.string.mempanel_bank_expand_grows, it), style = deviceDim) }
            takes?.let { Text(stringResource(Res.string.mempanel_bank_expand_takes, it), style = deviceDim) }
            val reason = stringResource(Res.string.mempanel_bank_expand_reason)
            val by = stringResource(Res.string.mempanel_bank_expand_by)
            if (canExpand(neighborhoods, grows, takes)) {
                val grew = grows.orEmpty()
                val took = takes.orEmpty()
                if (!asking) {
                    HudAction(stringResource(Res.string.mempanel_bank_expand_do), { asking = true }, tag = "memory-expand-do")
                } else {
                    Text(stringResource(Res.string.memwiden_confirm, grew, took), style = deviceDim)
                    HudAction(stringResource(Res.string.memwiden_yes), {
                        asking = false
                        work {
                            controller.expandProject(grew, took, by, reason)
                            doneRow = grew to took
                            grows = null
                            takes = null
                        }
                    }, tag = "memory-expand-yes")
                    HudAction(stringResource(Res.string.memctl_cancel), { asking = false }, tag = "memory-expand-cancel")
                }
            }
            doneRow?.let { (grew, took) -> Text(stringResource(Res.string.mempanel_bank_expand_done, grew, took), style = deviceDim) }
        }
        if (failed) Text(stringResource(Res.string.memctl_failed), style = deviceDim)
    }
}

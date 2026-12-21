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
import com.hereliesaz.geministrator.resources.mempanel_bank_expand_title
import com.hereliesaz.geministrator.resources.mempanel_bank_expansion_row
import com.hereliesaz.geministrator.resources.mempanel_bank_lead
import com.hereliesaz.geministrator.resources.mempanel_bank_neighborhoods
import com.hereliesaz.geministrator.resources.mempanel_bank_none
import com.hereliesaz.geministrator.resources.mempanel_bank_shown
import com.hereliesaz.geministrator.resources.mempanel_bank_title
import com.hereliesaz.geministrator.resources.mempanel_bank_unreadable
import com.hereliesaz.geministrator.resources.memctl_failed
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
    val log by controller.lineageLog.collectAsState()
    var grows by remember { mutableStateOf<String?>(null) }
    var takes by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var doneRow by remember { mutableStateOf<Pair<String, String>?>(null) }
    val rows = bankRows(known, selected, unreadable)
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
        Text(stringResource(Res.string.mempanel_bank_title), style = bankTitle)
        Text(stringResource(Res.string.mempanel_bank_lead), style = deviceDim)
        if (rows.isEmpty()) Text(stringResource(Res.string.mempanel_bank_none), style = deviceDim)
        rows.forEach { row ->
            ChoiceItem(
                row.selected, { work { controller.selectBank(row.bank) } }, stringResource(Res.string.mempanel_bank_choose, row.bank),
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

        val expansions = expansionRows(log)
        if (neighborhoods.isNotEmpty()) {
            Text(stringResource(Res.string.mempanel_bank_neighborhoods), style = bankTitle)
            expansions.forEach { (grew, took) ->
                SectionItem { Text(stringResource(Res.string.mempanel_bank_expansion_row, grew, took), style = deviceDim) }
            }
        }
        if (neighborhoods.size > 1) {
            Text(stringResource(Res.string.mempanel_bank_expand_title), style = bankTitle)
            Text(stringResource(Res.string.mempanel_bank_expand_lead), style = deviceDim)
            neighborhoods.forEach { id ->
                if (id != grows) SectionItem { HudAction(stringResource(Res.string.mempanel_bank_expand_grows, id), { grows = id }, tag = "memory-expand-grows-$id") }
            }
            neighborhoods.forEach { id ->
                if (id != takes && id != grows) SectionItem { HudAction(stringResource(Res.string.mempanel_bank_expand_takes, id), { takes = id }, tag = "memory-expand-takes-$id") }
            }
            grows?.let { Text(stringResource(Res.string.mempanel_bank_expand_grows, it), style = deviceDim) }
            takes?.let { Text(stringResource(Res.string.mempanel_bank_expand_takes, it), style = deviceDim) }
            val reason = stringResource(Res.string.mempanel_bank_expand_reason)
            val by = stringResource(Res.string.mempanel_bank_expand_by)
            if (canExpand(neighborhoods, grows, takes)) {
                val grew = grows.orEmpty()
                val took = takes.orEmpty()
                HudAction(stringResource(Res.string.mempanel_bank_expand_do), {
                    work {
                        controller.expandProject(grew, took, by, reason)
                        doneRow = grew to took
                        grows = null
                        takes = null
                    }
                }, tag = "memory-expand-do")
            }
            doneRow?.let { (grew, took) -> Text(stringResource(Res.string.mempanel_bank_expand_done, grew, took), style = deviceDim) }
        }
        if (failed) Text(stringResource(Res.string.memctl_failed), style = deviceDim)
    }
}

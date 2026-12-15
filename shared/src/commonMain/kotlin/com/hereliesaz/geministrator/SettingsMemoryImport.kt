package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.hereliesaz.geministrator.resources.mempanel_import_cancel
import com.hereliesaz.geministrator.resources.mempanel_import_choose
import com.hereliesaz.geministrator.resources.mempanel_import_confirm
import com.hereliesaz.geministrator.resources.mempanel_import_done
import com.hereliesaz.geministrator.resources.mempanel_import_failed
import com.hereliesaz.geministrator.resources.mempanel_import_lead
import com.hereliesaz.geministrator.resources.mempanel_import_no_bank
import com.hereliesaz.geministrator.resources.mempanel_import_not_export
import com.hereliesaz.geministrator.resources.mempanel_import_other_swarm
import com.hereliesaz.geministrator.resources.mempanel_import_title
import com.hereliesaz.geministrator.resources.mempanel_import_unavailable
import com.hereliesaz.geministrator.resources.mempanel_import_yes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory: import one swarm's exported memory (importJson), next to the export in MemoryKeeperPanel. It replaces the shown
 * swarm's own records, so it asks once first. The controller refuses a file that is not a whole graph or holds another swarm's memories.
 */

private val importTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

/** A file chosen and read, waiting for the yes. */
private class ChosenImport(val name: String, val content: String)

@Composable
internal fun MemoryImportPanel(keeper: MemoryKeeperActions) {
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<StringResource?>(null) }
    var chosen by remember { mutableStateOf<ChosenImport?>(null) }
    var busy by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.mempanel_import_title), style = importTitle)
        Text(stringResource(Res.string.mempanel_import_lead), style = deviceDim)
        val files = keeper.files
        if (files == null) {
            Text(stringResource(Res.string.mempanel_import_unavailable), style = deviceDim)
        } else {
            val ask = chosen
            if (ask == null) {
                HudAction(stringResource(Res.string.mempanel_import_choose), {
                    if (busy) return@HudAction
                    busy = true
                    scope.launch {
                        try {
                            val read = files.chooseAndRead()
                            said = when {
                                read == null -> null
                                !looksLikeBankExport(read.content) -> Res.string.mempanel_import_not_export
                                else -> {
                                    chosen = ChosenImport(read.descriptor.displayName, read.content)
                                    null
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            said = Res.string.mempanel_import_failed
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy, tag = "memory-import-choose")
            } else {
                Text(stringResource(Res.string.mempanel_import_confirm, ask.name), style = deviceDim)
                HudAction(stringResource(Res.string.mempanel_import_yes), {
                    chosen = null
                    busy = true
                    scope.launch {
                        said = try {
                            keeper.controller.importJson(ask.content)
                            Res.string.mempanel_import_done
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            when (importOutcomeOf(failure)) {
                                MemoryImportOutcome.NotAnExport -> Res.string.mempanel_import_not_export
                                MemoryImportOutcome.OtherSwarm -> Res.string.mempanel_import_other_swarm
                                MemoryImportOutcome.NoBank -> Res.string.mempanel_import_no_bank
                                else -> Res.string.mempanel_import_failed
                            }
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy, tag = "memory-import-yes")
                HudAction(stringResource(Res.string.mempanel_import_cancel), { chosen = null }, tag = "memory-import-cancel")
            }
        }
        said?.let { Text(stringResource(it), style = deviceDim) }
    }
}

package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.MechanismProposal
import com.hereliesaz.geministrator.memory.MechanismProposalStore
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.mechprop_accept
import com.hereliesaz.geministrator.resources.mechprop_dismiss
import com.hereliesaz.geministrator.resources.mechprop_lead
import com.hereliesaz.geministrator.resources.mechprop_row
import com.hereliesaz.geministrator.resources.mechprop_title
import com.hereliesaz.geministrator.resources.memwrite_mechanisms_none
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/* Settings > Memory: mechanisms a new note may express (docs/Bisociation.md). A suggestion, never a link: accepting banks a note saying so. */

@Composable
internal fun MechanismProposalsPanel(keeper: MemoryKeeperActions) {
    val scope = rememberLoggedScope()
    var revision by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<List<MechanismProposal>>(emptyList()) }
    LaunchedEffect(revision) { open = runCatchingCancellable { MechanismProposalStore.device.list() }.getOrDefault(emptyList()) }
    if (open.isEmpty()) {
        Text(stringResource(Res.string.memwrite_mechanisms_none), style = deviceDim)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.mechprop_lead), style = deviceDim)
        open.forEach { proposal ->
            SectionItem {
            Text(stringResource(Res.string.mechprop_row, proposal.mechanism.replace('_', ' '), proposal.matched.joinToString(", "), proposal.note), style = deviceDim)
            HudAction(stringResource(Res.string.mechprop_accept), {
                scope.launch {
                    // Banked without asking for more suggestions, so accepting cannot start another round.
                    runCatchingCancellable {
                        keeper.controller.bankKeeperMemory(
                            "Mechanism: ${proposal.mechanism.replace('_', ' ')} (${proposal.matched.joinToString(", ")}). Note: ${proposal.note}",
                            suggestMechanisms = false,
                        )
                    }
                    MechanismProposalStore.device.remove(proposal.id)
                    revision++
                }
            }, tag = "mechprop-accept-${proposal.id}")
            HudAction(stringResource(Res.string.mechprop_dismiss), {
                scope.launch { MechanismProposalStore.device.remove(proposal.id); revision++ }
            }, tag = "mechprop-dismiss-${proposal.id}")
            }
        }
    }
}

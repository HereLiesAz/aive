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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.queen.Dissent
import com.hereliesaz.geministrator.queen.Replication
import com.hereliesaz.geministrator.queen.ReplicationResult
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.dissent_checked
import com.hereliesaz.geministrator.resources.dissent_checked_confirmed
import com.hereliesaz.geministrator.resources.dissent_checked_failed
import com.hereliesaz.geministrator.resources.dissent_checked_inconclusive
import com.hereliesaz.geministrator.resources.dissent_checked_lead
import com.hereliesaz.geministrator.resources.dissent_closed
import com.hereliesaz.geministrator.resources.dissent_decide
import com.hereliesaz.geministrator.resources.dissent_lead
import com.hereliesaz.geministrator.resources.dissent_none
import com.hereliesaz.geministrator.resources.dissent_resolve
import com.hereliesaz.geministrator.resources.dissent_row
import com.hereliesaz.geministrator.resources.dissent_settled
import com.hereliesaz.geministrator.resources.dissent_withdrawn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory: objections raised in disputes, open and settled, and what was checked again.
 * Read-only except you closing an entry. No timestamps exist for entries, so they are shown in the order filed.
 */

/** Where the panel reads and closes entries; null where no workflow runtime is at hand. */
internal class DissentActions(
    val disputes: suspend () -> List<Pair<String, List<Dissent>>>,
    val resolve: suspend (disputeKey: String, id: Int) -> Boolean,
    /** Every record of something checked again, oldest first. */
    val replications: suspend () -> List<Replication>,
)

@Composable
internal fun DissentPanel(dissent: DissentActions) {
    var disputes by remember { mutableStateOf<List<Pair<String, List<Dissent>>>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) { disputes = runCatchingCancellable { dissent.disputes() }.getOrDefault(emptyList()) }
    val checked by produceState(emptyList<Replication>(), reload) { value = runCatchingCancellable { dissent.replications() }.getOrDefault(emptyList()) }
    val settled = disputes?.let { settledDissentGroups(it) }.orEmpty()
    val groups = disputes?.let { openDissentGroups(it) }.orEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.dissent_lead), style = deviceDim)
        if (disputes != null && groups.isEmpty()) Text(stringResource(Res.string.dissent_none), style = deviceDim)
        groups.forEach { group ->
            Text(group.disputeKey, style = deviceDim)
            group.rows.forEach { row ->
                SectionItem {
                Text(stringResource(Res.string.dissent_row, row.filedOrder, row.partyId), style = deviceDim)
                Text(row.objection, style = deviceDim, maxLines = 4)
                if (row.keeperMustDecide) Text(stringResource(Res.string.dissent_decide), style = deviceDim)
                HudAction(stringResource(Res.string.dissent_resolve), {
                    scope.launch { runCatchingCancellable { dissent.resolve(row.disputeKey, row.id) }; reload++ }
                }, tag = "dissent-resolve-${row.id}")
                }
            }
        }
        if (settled.isNotEmpty()) {
            HudCaption(stringResource(Res.string.dissent_settled))
            settled.forEach { group ->
                Text(group.disputeKey, style = deviceDim)
                group.rows.forEach { row ->
                    SectionItem {
                        Text(stringResource(if (row.withdrawn) Res.string.dissent_withdrawn else Res.string.dissent_closed, row.filedOrder, row.partyId), style = deviceDim)
                        Text(row.objection, style = deviceDim, maxLines = 4)
                    }
                }
            }
        }
        if (checked.isNotEmpty()) {
            HudCaption(stringResource(Res.string.dissent_checked))
            Text(stringResource(Res.string.dissent_checked_lead), style = deviceDim)
            checked.asReversed().forEach { record ->
                SectionItem {
                    Text(record.claimId, style = deviceDim)
                    Text(
                        stringResource(when (record.result) {
                            ReplicationResult.Confirmed -> Res.string.dissent_checked_confirmed
                            ReplicationResult.Failed -> Res.string.dissent_checked_failed
                            ReplicationResult.Inconclusive -> Res.string.dissent_checked_inconclusive
                        }, record.replicatedBy), style = deviceDim,
                    )
                    if (record.note.isNotBlank()) Text(record.note, style = deviceDim, maxLines = 3)
                }
            }
        }
    }
}

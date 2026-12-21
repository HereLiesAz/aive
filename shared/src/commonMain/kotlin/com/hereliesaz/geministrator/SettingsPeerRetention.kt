package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.hereliesaz.geministrator.resources.peerretention_current
import com.hereliesaz.geministrator.resources.peerretention_lead
import com.hereliesaz.geministrator.resources.peerretention_one_day
import com.hereliesaz.geministrator.resources.peerretention_one_hour
import com.hereliesaz.geministrator.resources.peerretention_seven_days
import com.hereliesaz.geministrator.resources.peerretention_thirty_days
import com.hereliesaz.geministrator.resources.peerretention_title
import com.hereliesaz.geministrator.workflow.PeerRetentionChoice
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/* Settings > Memory: how long notes between agents are kept before they count as expired (docs/roadmap.md, durable asynchronous mailboxes). */

/** Reads and sets the retention choice; null where no workflow runtime is at hand. */
internal class PeerRetentionActions(val current: suspend () -> PeerRetentionChoice, val choose: suspend (PeerRetentionChoice) -> Unit)

private fun retentionLabel(choice: PeerRetentionChoice): StringResource = when (choice) {
    PeerRetentionChoice.OneHour -> Res.string.peerretention_one_hour
    PeerRetentionChoice.OneDay -> Res.string.peerretention_one_day
    PeerRetentionChoice.SevenDays -> Res.string.peerretention_seven_days
    PeerRetentionChoice.ThirtyDays -> Res.string.peerretention_thirty_days
}

@Composable
internal fun PeerRetentionPanel(retention: PeerRetentionActions) {
    var chosen by remember { mutableStateOf<PeerRetentionChoice?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { chosen = runCatchingCancellable { retention.current() }.getOrNull() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.peerretention_title), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(stringResource(Res.string.peerretention_lead), style = deviceDim)
        chosen?.let { Text(stringResource(Res.string.peerretention_current, stringResource(retentionLabel(it))), style = deviceDim) }
        PeerRetentionChoice.entries.forEach { choice ->
            val words = stringResource(retentionLabel(choice))
            ChoiceItem(chosen == choice, {
                scope.launch { runCatchingCancellable { retention.choose(choice) }; chosen = choice }
            }, words, tag = "peer-retention-${choice.name}", enabled = chosen != choice) {
                Text(words, style = TextStyle(fontFamily = hudSerif(if (chosen == choice) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium), fontSize = 17.sp, color = HudInk))
            }
        }
    }
}

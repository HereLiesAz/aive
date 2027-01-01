package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.guest_scorer_switch
import com.hereliesaz.geministrator.resources.guest_scorer_what
import org.jetbrains.compose.resources.stringResource

/** Whether the guest scorer is asked, kept on this device ([GuestScorerStore]). */
internal class GuestScorerActions(val enabled: () -> Boolean, val set: (Boolean) -> Unit)

@Composable
internal fun GuestScorerSection(guest: GuestScorerActions) {
    var on by remember { mutableStateOf(guest.enabled()) }
    val name = stringResource(Res.string.guest_scorer_switch)
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SectionItem {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
                HudSwitch(on, { guest.set(it); on = it }, name, tag = "guest-scorer-switch")
            }
            Text(stringResource(Res.string.guest_scorer_what), style = deviceDim)
        }
    }
}

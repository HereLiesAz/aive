package com.hereliesaz.geministrator.share

import com.hereliesaz.geministrator.resources.confirm_remove_notes
import com.hereliesaz.geministrator.ConfirmAction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.hereliesaz.geministrator.DeviceSwitch
import com.hereliesaz.geministrator.HudAction
import com.hereliesaz.geministrator.HudField
import com.hereliesaz.geministrator.deviceDim
import com.hereliesaz.geministrator.rememberLoggedScope
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.share_add_note
import com.hereliesaz.geministrator.resources.share_clear_notes
import com.hereliesaz.geministrator.resources.share_daily_detail
import com.hereliesaz.geministrator.resources.share_daily_label
import com.hereliesaz.geministrator.resources.share_detail
import com.hereliesaz.geministrator.resources.share_failed
import com.hereliesaz.geministrator.resources.share_hide
import com.hereliesaz.geministrator.resources.share_label
import com.hereliesaz.geministrator.resources.share_note_hint
import com.hereliesaz.geministrator.resources.share_note_label
import com.hereliesaz.geministrator.resources.share_nothing
import com.hereliesaz.geministrator.resources.share_send
import com.hereliesaz.geministrator.resources.share_sent
import com.hereliesaz.geministrator.resources.share_show
import com.hereliesaz.geministrator.resources.share_waiting
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Settings > This device: the switch for sharing with the maintainer and, while it is on, the note field, the report itself and, beside
 * Send now, the switch that sends it each day. [refresh] changes when something else on the screen put a note in the report, which is then shown.
 */
@Composable
internal fun ShareRows(share: MaintainerShare, refresh: Int = 0) {
    var revision by remember { mutableStateOf(0) }
    var shown by remember(refresh) { mutableStateOf(refresh > 0) }
    var note by remember { mutableStateOf("") }
    var outcome by remember(refresh) { mutableStateOf<ShareOutcome?>(null) }
    val scope = rememberLoggedScope()
    val on = remember(revision, refresh) { share.enabled }
    val waiting = remember(revision, refresh) { share.notes.size }
    val daily = remember(revision, refresh) { share.daily }
    Column(Modifier.fillMaxWidth()) {
        DeviceSwitch(stringResource(Res.string.share_label), on, "device-share", detail = stringResource(Res.string.share_detail)) { next ->
            share.setEnabled(next)
            shown = false
            note = ""
            outcome = null
            revision++
        }
        if (!on) return@Column
        HudField(note, { note = it }, stringResource(Res.string.share_note_hint), stringResource(Res.string.share_note_label))
        Row {
            HudAction(stringResource(Res.string.share_add_note), {
                if (share.addNote(note)) {
                    note = ""
                    shown = true
                    outcome = null
                    revision++
                }
            }, tag = "device-share-add")
            HudAction(stringResource(if (shown) Res.string.share_hide else Res.string.share_show), { shown = !shown }, tag = "device-share-show")
        }
        if (waiting > 0) {
            Text(stringResource(Res.string.share_waiting, waiting), style = deviceDim)
            ConfirmAction(stringResource(Res.string.share_clear_notes), stringResource(Res.string.confirm_remove_notes), "device-share-clear") { share.clearNotes(); revision++ }
        }
        if (shown) {
            val pending by produceState<PendingShare?>(null, revision, refresh) { value = share.preview() }
            val report = pending
            if (report == null) {
                Text(stringResource(Res.string.share_nothing), style = deviceDim)
            } else {
                Text(report.body, style = deviceDim, modifier = Modifier.testTag("device-share-text"))
                HudAction(stringResource(Res.string.share_send), {
                    scope.launch {
                        outcome = share.send(report)
                        revision++
                    }
                }, tag = "device-share-send")
            }
        }
        DeviceSwitch(stringResource(Res.string.share_daily_label), daily, "device-share-daily", detail = stringResource(Res.string.share_daily_detail)) { next ->
            share.setDaily(next)
            revision++
        }
        when (outcome) {
            ShareOutcome.Sent -> Text(stringResource(Res.string.share_sent), style = deviceDim)
            ShareOutcome.Failed -> Text(stringResource(Res.string.share_failed), style = deviceDim)
            ShareOutcome.Off, null -> Unit
        }
    }
}

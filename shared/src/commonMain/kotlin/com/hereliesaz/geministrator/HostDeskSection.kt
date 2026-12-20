package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.hostbridge.HostDeskItem
import com.hereliesaz.geministrator.hostbridge.HostDeskSession
import com.hereliesaz.geministrator.hostbridge.LocalHostDesk
import com.hereliesaz.geministrator.hostbridge.LocalRemoteJoin
import com.hereliesaz.geministrator.hostbridge.RemoteJoinState
import com.hereliesaz.geministrator.resources.remotejoin_addresses
import com.hereliesaz.geministrator.resources.remotejoin_addresses_hint
import com.hereliesaz.geministrator.resources.remotejoin_certificate
import com.hereliesaz.geministrator.resources.remotejoin_certificate_hint
import com.hereliesaz.geministrator.resources.remotejoin_certificate_password
import com.hereliesaz.geministrator.resources.remotejoin_code
import com.hereliesaz.geministrator.resources.remotejoin_confirm_on
import com.hereliesaz.geministrator.resources.remotejoin_confirm_public
import com.hereliesaz.geministrator.resources.remotejoin_detail
import com.hereliesaz.geministrator.resources.remotejoin_fingerprint
import com.hereliesaz.geministrator.resources.remotejoin_new_code
import com.hereliesaz.geministrator.resources.remotejoin_no_code
import com.hereliesaz.geministrator.resources.remotejoin_on
import com.hereliesaz.geministrator.resources.remotejoin_recent
import com.hereliesaz.geministrator.resources.remotejoin_settings
import com.hereliesaz.geministrator.resources.remotejoin_stop
import com.hereliesaz.geministrator.resources.remotejoin_title
import com.hereliesaz.geministrator.resources.remotejoin_turn_on
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hostdesk_allow
import com.hereliesaz.geministrator.resources.hostdesk_decline
import com.hereliesaz.geministrator.resources.hostdesk_detail
import com.hereliesaz.geministrator.resources.hostdesk_nothing
import com.hereliesaz.geministrator.resources.hostdesk_recent
import com.hereliesaz.geministrator.resources.hostdesk_remove
import com.hereliesaz.geministrator.resources.hostdesk_session
import com.hereliesaz.geministrator.resources.hostdesk_title
import com.hereliesaz.geministrator.resources.hostdesk_working
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Settings › Local agents › Other programs working with The Aive (docs/MCP.md, "Two-way tie-in"): what a host asked for, in plain words,
 * with Allow and Decline; the sessions that work as a role, with Remove; and the last things that happened. This is the only place a
 * request is answered. The control API has no way to reach it.
 */
@Composable
internal fun HostDeskSection() {
    HostDeskRequests()
    RemoteJoinSection()
}

@Composable
private fun HostDeskRequests() {
    val desk = LocalHostDesk.current ?: return
    var reload by remember { mutableStateOf(0) }
    val waiting by produceState<List<HostDeskItem>>(emptyList(), reload) {
        while (true) { value = runCatching { desk.waiting() }.getOrDefault(emptyList()); delay(3_000) }
    }
    val sessions by produceState<List<HostDeskSession>>(emptyList(), reload) {
        while (true) { value = runCatching { desk.sessions() }.getOrDefault(emptyList()); delay(3_000) }
    }
    val recent by produceState<List<String>>(emptyList(), reload) {
        while (true) { value = runCatching { desk.recent() }.getOrDefault(emptyList()); delay(3_000) }
    }
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberLoggedScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.hostdesk_title), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(stringResource(Res.string.hostdesk_detail), style = deviceDim)
        if (waiting.isEmpty()) Text(stringResource(Res.string.hostdesk_nothing), style = deviceDim)
        waiting.forEach { item ->
            Text(item.title, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
            item.lines.forEach { Text(it, style = deviceDim) }
            HudAction(stringResource(Res.string.hostdesk_allow), { scope.launch { said = desk.answer(item.id, true); reload++ } }, tag = "hostdesk-allow-${item.id}")
            HudAction(stringResource(Res.string.hostdesk_decline), { scope.launch { said = desk.answer(item.id, false); reload++ } }, tag = "hostdesk-decline-${item.id}")
        }
        if (sessions.isNotEmpty()) Text(stringResource(Res.string.hostdesk_working), style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
        sessions.forEach { s ->
            Text(stringResource(Res.string.hostdesk_session, s.label, s.roleName, s.state, s.tasksTaken, s.resultsSent), style = deviceDim)
            s.kitNote?.let { Text(it, style = deviceDim) }
            HudAction(stringResource(Res.string.hostdesk_remove), { scope.launch { said = desk.remove(s.id); reload++ } }, tag = "hostdesk-remove-${s.id}")
        }
        said?.let { Text(it, style = deviceDim) }
        if (recent.isNotEmpty()) {
            Text(stringResource(Res.string.hostdesk_recent), style = deviceDim)
            recent.take(8).forEach { Text(it, style = deviceDim) }
        }
    }
}

/**
 * Settings › Local agents › Let a program on another computer join (docs/THREAT_MODEL.md, "Joining from another computer"): a switch that
 * is off by default, the addresses allowed (your own networks when empty), a one-time pairing code, the certificate fingerprint to check, and
 * one tap to stop. Turning it on takes a plain-words confirm, and an address outside your own networks takes a second one.
 */
@Composable
private fun RemoteJoinSection() {
    val control = LocalRemoteJoin.current ?: return
    var reload by remember { mutableStateOf(0) }
    val state by produceState<RemoteJoinState?>(null, reload) {
        while (true) { value = runCatching { control.state() }.getOrNull(); delay(2_000) }
    }
    var allowlist by remember { mutableStateOf<String?>(null) }
    var certificate by remember { mutableStateOf<String?>(null) }
    var certificatePassword by remember { mutableStateOf<String?>(null) }
    var confirmed by remember { mutableStateOf(false) }
    var confirmedPublic by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var config by remember { mutableStateOf<String?>(null) }
    val scope = rememberLoggedScope()
    val s = state ?: return
    val text = allowlist ?: s.allowlist
    val public = control.allowsPublicAddresses(text)
    val problem = control.allowlistProblem(text)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.remotejoin_title), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(stringResource(Res.string.remotejoin_detail), style = deviceDim)
        if (!s.running) {
            Text(stringResource(Res.string.remotejoin_addresses), style = deviceDim)
            HudField(text, { allowlist = it.take(400); confirmed = false; confirmedPublic = false }, stringResource(Res.string.remotejoin_addresses_hint), stringResource(Res.string.remotejoin_addresses))
            problem?.let { Text(it, style = deviceDim) }
            Text(stringResource(Res.string.remotejoin_certificate), style = deviceDim)
            HudField(certificate ?: s.certificateFile, { certificate = it.take(400) }, stringResource(Res.string.remotejoin_certificate_hint), stringResource(Res.string.remotejoin_certificate))
            HudField(certificatePassword ?: s.certificatePasswordFile, { certificatePassword = it.take(400) }, stringResource(Res.string.remotejoin_certificate_hint), stringResource(Res.string.remotejoin_certificate_password))
            HudAction(stringResource(Res.string.remotejoin_confirm_on), { confirmed = !confirmed }, glyph = if (confirmed) HudGlyph.Check else null, tag = "remotejoin-confirm")
            if (public) HudAction(stringResource(Res.string.remotejoin_confirm_public), { confirmedPublic = !confirmedPublic }, glyph = if (confirmedPublic) HudGlyph.Check else null, tag = "remotejoin-confirm-public")
            HudAction(
                stringResource(Res.string.remotejoin_turn_on),
                { scope.launch { said = control.start(text, s.port, confirmedPublic, certificate ?: s.certificateFile, certificatePassword ?: s.certificatePasswordFile); reload++ } },
                enabled = confirmed && problem == null && (!public || confirmedPublic), tag = "remotejoin-on",
            )
        } else {
            Text(stringResource(Res.string.remotejoin_on, s.port, s.connections), style = deviceDim)
            Text(s.pairingCode?.let { stringResource(Res.string.remotejoin_code, it, s.codeSecondsLeft.toInt()) } ?: stringResource(Res.string.remotejoin_no_code), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
            s.fingerprint?.let { Text(stringResource(Res.string.remotejoin_fingerprint, it), style = deviceDim) }
            HudAction(stringResource(Res.string.remotejoin_new_code), { scope.launch { said = control.newCode(); reload++ } }, tag = "remotejoin-new-code")
            HudAction(stringResource(Res.string.remotejoin_settings), { scope.launch { config = control.bridgeConfig() } }, tag = "remotejoin-config")
            config?.let { Text(it, style = deviceDim) }
            HudAction(stringResource(Res.string.remotejoin_stop), { scope.launch { said = control.stop(); config = null; confirmed = false; confirmedPublic = false; reload++ } }, tag = "remotejoin-stop")
        }
        (said ?: s.problem)?.let { Text(it, style = deviceDim) }
        if (s.recent.isNotEmpty()) {
            Text(stringResource(Res.string.remotejoin_recent), style = deviceDim)
            s.recent.take(6).forEach { Text(it, style = deviceDim) }
        }
    }
}

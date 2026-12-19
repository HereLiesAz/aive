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

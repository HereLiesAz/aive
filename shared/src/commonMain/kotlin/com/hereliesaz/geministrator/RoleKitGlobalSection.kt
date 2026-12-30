package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_remove_written
import com.hereliesaz.geministrator.resources.common_remove
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.providers.cli.LocalRoleKitGlobalHost
import com.hereliesaz.geministrator.providers.cli.OneRunKits
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalRole
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.rolekit_cancel
import com.hereliesaz.geministrator.resources.rolekit_check
import com.hereliesaz.geministrator.resources.rolekit_confirm
import com.hereliesaz.geministrator.resources.rolekit_detail
import com.hereliesaz.geministrator.resources.rolekit_detail_phone
import com.hereliesaz.geministrator.resources.rolekit_nothing
import com.hereliesaz.geministrator.resources.rolekit_once
import com.hereliesaz.geministrator.resources.rolekit_once_drop
import com.hereliesaz.geministrator.resources.rolekit_once_in_use
import com.hereliesaz.geministrator.resources.rolekit_once_waiting
import com.hereliesaz.geministrator.resources.rolekit_remove
import com.hereliesaz.geministrator.resources.rolekit_write
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Evolve › Local agents › Role kits: one switch per role, off by default. Turning one on first shows exactly what would be written and
 * where, and writes nothing until it is answered yes; turning it off, or Remove, deletes exactly what was recorded.
 */
@Composable
internal fun RoleKitGlobalSection() {
    val host = LocalRoleKitGlobalHost.current ?: return
    var reload by remember { mutableStateOf(0) }
    val roles by produceState<List<RoleKitGlobalRole>>(emptyList(), reload) { value = runCatching { host.roles() }.getOrDefault(emptyList()) }
    var asking by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var said by remember { mutableStateOf<List<String>>(emptyList()) }
    var removing by remember { mutableStateOf<String?>(null) }
    val scope = rememberLoggedScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(if (host.inRuntime) Res.string.rolekit_detail_phone else Res.string.rolekit_detail), style = deviceDim)
        OneRunKitLine()
        roles.forEach { role ->
            DeviceSwitch(role.name, role.installed, "rolekit-${role.roleId}") { on ->
                if (on) scope.launch { asking = role.roleId to host.preview(role.roleId) }
                else removing = role.roleId
            }
            if (role.installed) {
                HudAction(stringResource(Res.string.rolekit_check), { scope.launch { said = host.check(role.roleId) } }, tag = "rolekit-check-${role.roleId}")
                HudAction(stringResource(Res.string.rolekit_remove), { removing = role.roleId }, tag = "rolekit-remove-${role.roleId}")
            }
            if (role.fromStore) HudAction(stringResource(Res.string.rolekit_once), { scope.launch { said = host.useOnce(role.roleId) } }, tag = "rolekit-once-${role.roleId}")
            // The switch and the button both ask: either way the files written are deleted.
            if (removing == role.roleId) ConfirmPrompt(
                stringResource(Res.string.confirm_remove_written, role.name), stringResource(Res.string.common_remove), "rolekit-remove-${role.roleId}",
                onNo = { removing = null },
            ) { removing = null; scope.launch { said = host.remove(role.roleId); reload++ } }
        }
        asking?.let { (roleId, lines) ->
            if (lines.isEmpty()) Text(stringResource(Res.string.rolekit_nothing), style = deviceDim)
            else {
                Text(stringResource(Res.string.rolekit_confirm), style = deviceDim)
                lines.forEach { Text(it, style = deviceDim) }
                HudAction(stringResource(Res.string.rolekit_write), { asking = null; scope.launch { said = host.install(roleId); reload++ } }, tag = "rolekit-write-$roleId")
            }
            HudAction(stringResource(Res.string.rolekit_cancel), { asking = null }, tag = "rolekit-cancel-$roleId")
        }
        said.forEach { Text(it, style = deviceDim) }
    }
}

/** The Store kit or plugin chosen for one run, while it waits or is in use, and the way to put it aside. Nothing when there is none. */
@Composable
internal fun OneRunKitLine() {
    val state by OneRunKits.state.collectAsState()
    val chosen = state ?: return
    Text(
        stringResource(if (chosen.claimedBy == null) Res.string.rolekit_once_waiting else Res.string.rolekit_once_in_use, chosen.kit.label),
        style = deviceDim,
    )
    HudAction(stringResource(Res.string.rolekit_once_drop), { OneRunKits.putAside() }, tag = "rolekit-once-drop")
}

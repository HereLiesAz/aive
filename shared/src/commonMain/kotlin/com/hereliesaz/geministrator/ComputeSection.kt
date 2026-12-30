package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_remove_node
import com.hereliesaz.geministrator.resources.compute_external_power
import com.hereliesaz.geministrator.resources.compute_metered
import com.hereliesaz.geministrator.resources.compute_not_set_up
import com.hereliesaz.geministrator.resources.compute_online_in_pool
import com.hereliesaz.geministrator.resources.compute_ready_offline
import com.hereliesaz.geministrator.resources.compute_revoked
import com.hereliesaz.geministrator.resources.compute_take_work
import com.hereliesaz.geministrator.resources.compute_save
import com.hereliesaz.geministrator.resources.compute_device_code
import com.hereliesaz.geministrator.resources.compute_keys_changed
import com.hereliesaz.geministrator.resources.compute_own_code
import com.hereliesaz.geministrator.resources.compute_paired
import com.hereliesaz.geministrator.resources.compute_pairing_lead
import com.hereliesaz.geministrator.resources.compute_remove
import com.hereliesaz.geministrator.resources.compute_relay_address
import com.hereliesaz.geministrator.resources.compute_pool
import com.hereliesaz.geministrator.resources.compute_device_name
import com.hereliesaz.geministrator.resources.compute_token_kept
import com.hereliesaz.geministrator.resources.compute_pool_token
import com.hereliesaz.geministrator.resources.compute_owner_token_kept
import com.hereliesaz.geministrator.resources.compute_owner_token
import com.hereliesaz.geministrator.resources.compute_invite
import com.hereliesaz.geministrator.resources.compute_invite_code
import com.hereliesaz.geministrator.resources.compute_invite_lead
import com.hereliesaz.geministrator.resources.compute_invite_needed
import com.hereliesaz.geministrator.resources.compute_invite_show
import com.hereliesaz.geministrator.resources.compute_this_device
import com.hereliesaz.geministrator.resources.compute_leave_the_pool
import com.hereliesaz.geministrator.resources.compute_this_device_forgets_the_pool
import com.hereliesaz.geministrator.resources.compute_leave
import com.hereliesaz.geministrator.resources.compute_stay
import com.hereliesaz.geministrator.resources.Res
import org.jetbrains.compose.resources.stringResource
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
import com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration
import com.hereliesaz.geministrator.distributed.DistributedComputeUiState
import com.hereliesaz.geministrator.distributed.pairingCode

/**
 * Other devices that lend their compute: the pool this device belongs to, whether this one takes work, and which devices are enrolled. Where
 * the build cannot have a pool it says why in one line ([PlatformLimits]) and offers nothing.
 */
internal class ComputeActions(
    val state: DistributedComputeUiState,
    val limit: PlatformLimit?,
    val onSave: (DistributedComputeConfiguration, String?) -> Unit,
    val onDisconnect: () -> Unit,
    val onRevoke: (String) -> Unit,
)

@Composable
internal fun ComputeSection(compute: ComputeActions) {
    val dim = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        compute.limit?.let { Text(platformLimitText(it, remote = false), style = dim); return@Column }
        val state = compute.state
        val config = state.configuration
        Text(
            when {
                state.revoked -> stringResource(Res.string.compute_revoked)
                state.needsInvite -> stringResource(Res.string.compute_invite_needed)
                state.connected -> stringResource(Res.string.compute_online_in_pool, state.onlineNodes.size)
                state.ready -> stringResource(Res.string.compute_ready_offline)
                else -> stringResource(Res.string.compute_not_set_up)
            },
            style = dim,
        )
        state.lastError?.let { Text(it, style = dim) }
        var relay by remember(config.relayUrl) { mutableStateOf(config.relayUrl) }
        var pool by remember(config.poolId) { mutableStateOf(config.poolId) }
        var name by remember(config.displayName) { mutableStateOf(config.displayName) }
        var token by remember { mutableStateOf("") }
        HudField(relay, { relay = it }, stringResource(Res.string.compute_relay_address), stringResource(Res.string.compute_relay_address))
        HudField(pool, { pool = it }, stringResource(Res.string.compute_pool), stringResource(Res.string.compute_pool))
        HudField(name, { name = it }, stringResource(Res.string.compute_device_name), stringResource(Res.string.compute_device_name))
        HudField(token, { token = it }, stringResource(if (state.tokenConfigured) Res.string.compute_token_kept else Res.string.compute_pool_token), stringResource(Res.string.compute_pool_token), hidden = true)
        // The pool owner's token (Android keeps it in the app): it revokes other devices and re-enrols a revoked one.
        var owner by remember { mutableStateOf("") }
        if (state.ownerTokenSettable) {
            HudField(owner, { owner = it }, stringResource(if (state.ownerTokenConfigured) Res.string.compute_owner_token_kept else Res.string.compute_owner_token), stringResource(Res.string.compute_owner_token), hidden = true)
        }
        // Until this device is in the pool, it needs a code from one that is, or the owner's token.
        var invite by remember { mutableStateOf("") }
        if (!state.connected) {
            HudField(invite, { invite = it }, stringResource(Res.string.compute_invite_code), stringResource(Res.string.compute_invite_code))
        }
        val changed = invite.isNotBlank() || relay != config.relayUrl || pool != config.poolId || name != config.displayName || token.isNotBlank() || owner.isNotBlank()
        val complete = relay.isNotBlank() && pool.isNotBlank() && name.isNotBlank() && (token.isNotBlank() || state.tokenConfigured)
        // Saving is offered only when there is something to save and it is whole; a half-filled form shows no dead verb.
        if (changed && complete) {
            HudAction(stringResource(Res.string.compute_save), {
                val nodeId = config.nodeId.ifBlank { name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') }
                compute.onSave(config.copy(relayUrl = relay.trim(), poolId = pool.trim(), displayName = name.trim(), nodeId = nodeId, invite = invite.trim()), token.trim().ifBlank { null })
                owner.trim().takeIf(String::isNotEmpty)?.let(state.onSaveOwnerToken)
                token = ""
                owner = ""
                invite = ""
            }, glyph = HudGlyph.Check, tag = "compute-save")
        }
        if (state.ready) {
            ComputeSwitch(stringResource(Res.string.compute_take_work), config.sharingEnabled, "compute-sharing") { compute.onSave(config.copy(sharingEnabled = it), null) }
            if (config.sharingEnabled) {
                ComputeSwitch(stringResource(Res.string.compute_metered), config.allowMeteredNetwork, "compute-metered") { compute.onSave(config.copy(allowMeteredNetwork = it), null) }
                ComputeSwitch(stringResource(Res.string.compute_external_power), config.requireExternalPower, "compute-power") { compute.onSave(config.copy(requireExternalPower = it), null) }
            }
        }
        if (state.connected) {
            HudAction(stringResource(Res.string.compute_invite), state.onCreateInvite, tag = "compute-invite")
            state.createdInvite?.let { code ->
                SectionItem { Text(stringResource(Res.string.compute_invite_show, code), style = dim) }
                SectionItem { Text(stringResource(Res.string.compute_invite_lead), style = dim) }
            }
        }
        // Pairing (docs/architecture/COMPUTE_RELAY_E2E.md): the relay hands out keys, so the user confirms each device's on both ends.
        state.ownPairingCode?.let { code ->
            SectionItem { Text(stringResource(Res.string.compute_own_code, config.nodeId, code), style = dim) }
            SectionItem { Text(stringResource(Res.string.compute_pairing_lead), style = dim) }
        }
        state.enrolledNodes.filterNot { it.revoked }.forEach { node ->
            SectionItem { Row(verticalAlignment = Alignment.CenterVertically) {
                Text(node.displayName + if (node.nodeId == config.nodeId) " " + stringResource(Res.string.compute_this_device) else "", style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
                if (node.nodeId != config.nodeId) ConfirmAction(stringResource(Res.string.compute_remove), stringResource(Res.string.confirm_remove_node, node.displayName), "compute-revoke-${node.nodeId}") { compute.onRevoke(node.nodeId) }
            } }
            if (node.nodeId != config.nodeId) {
                val code = pairingCode(node.publicKey, node.encryptionPublicKey)
                val confirmed = config.pairedNodes[node.nodeId]
                SectionItem { Text(stringResource(Res.string.compute_device_code, node.nodeId, code), style = dim) }
                if (confirmed != null && confirmed != code) SectionItem { Text(stringResource(Res.string.compute_keys_changed), style = dim) }
                ComputeSwitch(stringResource(Res.string.compute_paired), confirmed == code, "compute-pair-${node.nodeId}") { on ->
                    compute.onSave(config.copy(pairedNodes = if (on) config.pairedNodes + (node.nodeId to code) else config.pairedNodes - node.nodeId), null)
                }
            }
        }
        if (state.tokenConfigured) {
            var confirming by remember { mutableStateOf(false) }
            if (!confirming) HudAction(stringResource(Res.string.compute_leave_the_pool), { confirming = true }, tag = "compute-leave")
            else {
                Text(stringResource(Res.string.compute_this_device_forgets_the_pool), style = dim)
                Row {
                    HudAction(stringResource(Res.string.compute_leave), { confirming = false; compute.onDisconnect() }, tag = "compute-leave-confirm")
                    HudAction(stringResource(Res.string.compute_stay), { confirming = false }, tag = "compute-leave-cancel")
                }
            }
        }
    }
}

@Composable
private fun ComputeSwitch(name: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) = SectionItem {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
        HudSwitch(on, onChange, name, tag = tag)
    }
}

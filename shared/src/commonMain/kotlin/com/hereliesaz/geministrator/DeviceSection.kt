package com.hereliesaz.geministrator

import androidx.compose.ui.platform.testTag
import com.hereliesaz.geministrator.resources.device_motion_label
import com.hereliesaz.geministrator.resources.device_motion_percent
import com.hereliesaz.geministrator.resources.device_motion_platform
import com.hereliesaz.geministrator.resources.device_motion_detail
import com.hereliesaz.geministrator.resources.device_auto_label
import com.hereliesaz.geministrator.resources.device_auto_detail
import com.hereliesaz.geministrator.resources.device_auto_now
import com.hereliesaz.geministrator.resources.compute_relay_address
import com.hereliesaz.geministrator.resources.device_token_temporary
import com.hereliesaz.geministrator.resources.device_token_copy
import com.hereliesaz.geministrator.resources.device_token_new
import com.hereliesaz.geministrator.resources.device_lan_allow
import com.hereliesaz.geministrator.resources.device_lan_forget
import com.hereliesaz.geministrator.resources.device_pair_copy
import com.hereliesaz.geministrator.resources.device_pair_share
import com.hereliesaz.geministrator.resources.device_pair_again
import com.hereliesaz.geministrator.resources.device_lan_pin
import com.hereliesaz.geministrator.resources.device_lan_asking
import com.hereliesaz.geministrator.resources.device_lan_allowed
import com.hereliesaz.geministrator.resources.device_pair_code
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

/**
 * What the keeper can set about this device itself: the models it runs, the agent server it can open, the link to the keeper's IDE, and what it
 * reports when it crashes. Each hook is null where the platform has none, and nothing for one is drawn then; a build that cannot have a
 * feature says so in one line instead of dimming a switch ([PlatformLimits]).
 */
internal class DeviceActions(
    val planner: LocalPlannerSetting? = null,
    val specialists: LocalOrchestrationSpecialistSetting? = null,
    val smallTasks: OnDeviceSmallTaskSetting? = null,
    val agentServer: A2aServerSetting? = null,
    val remote: RemoteAccessSetting? = null,
    val crash: CrashReportingSetting? = null,
    val limits: PlatformLimits = PlatformLimits(),
    /** Offers the Reduce motion switch: the app's own, on top of the platform's setting, kept on this device ([AzphaltMotion]). */
    val motion: Boolean = false,
) {
    /** There is something here to show. */
    val offered: Boolean
        get() = planner != null || specialists != null || smallTasks?.modelInstalled == true || agentServer != null || remote != null ||
            crash != null || limits.remote != null || motion
}

internal val deviceDim: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)

@Composable
internal fun DeviceSection(device: DeviceActions) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        device.planner?.let { PlannerRow(it) }
        device.specialists?.let { SpecialistsRow(it) }
        // Only with a model on the device: a switch that does nothing before then is not offered.
        device.smallTasks?.takeIf { it.modelInstalled }?.let { small ->
            DeviceSwitch(
                "Small tasks on this device", small.enabled, "device-small-tasks",
                detail = listOfNotNull(small.runtimeLabel, small.adapterNote).joinToString(" · ").ifBlank { "The device's own model takes the small text tasks." },
                onChange = small.onEnabledChange,
            )
        }
        device.agentServer?.let { AgentServerRows(it) }
        device.remote?.let { RemoteRows(it) }
        device.limits.remote?.let { Text(platformLimitText(it, remote = true), style = deviceDim) }
        if (device.motion) {
            // The app's own range can only turn motion down: the platform's request for none still counts when this is all the way up.
            Column(Modifier.fillMaxWidth()) {
                val percent = (AzphaltMotion.keeperMotion * 100).toInt()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.device_motion_label), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
                    Text(stringResource(Res.string.device_motion_percent, percent), style = deviceDim)
                }
                HudSlider(
                    AzphaltMotion.keeperMotion, AzphaltMotion::updateKeeperMotion,
                    stringResource(Res.string.device_motion_label), stringResource(Res.string.device_motion_percent, percent),
                    Modifier.fillMaxWidth().testTag("device-motion"),
                )
                Text(
                    stringResource(if (AzphaltMotion.platformReduceMotion) Res.string.device_motion_platform else Res.string.device_motion_detail),
                    style = deviceDim,
                )
            }
        }
        // The app turns its heavy options down and up by what the device needs; the keeper's own settings are the most it ever uses.
        DeviceSwitch(
            stringResource(Res.string.device_auto_label), DeviceResources.auto, "device-auto-resources",
            detail = DeviceResources.levers.why?.takeIf { DeviceResources.auto }
                ?.let { stringResource(Res.string.device_auto_now, it) } ?: stringResource(Res.string.device_auto_detail),
            onChange = DeviceResources::updateAuto,
        )
        device.crash?.let { crash ->
            DeviceSwitch("Send crash reports", crash.enabled, "device-crash", detail = crash.payloadPreview()?.let { "Waiting: $it" } ?: "A report is sent only after a crash.", onChange = crash.onEnabledChange)
        }
    }
}

@Composable
internal fun DeviceSwitch(name: String, on: Boolean, tag: String, detail: String? = null, onChange: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
            HudSwitch(on, onChange, name, tag = tag)
        }
        if (detail != null) Text(detail, style = deviceDim)
    }
}

/** A model that can be fetched or removed: its name and state, and the one verb that fits the state. */
@Composable
private fun ModelRow(name: String, state: String, verb: String, tag: String, onVerb: () -> Unit, busy: Boolean = false) {
    Column(Modifier.fillMaxWidth()) {
        Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(state, style = deviceDim)
        if (!busy) HudAction(verb, onVerb, tag = tag)
    }
}

@Composable
private fun PlannerRow(planner: LocalPlannerSetting) {
    val name = "On-device planner"
    when (val s = planner.status) {
        LocalPlannerStatus.NotInstalled -> ModelRow(name, "Plans without a linked Source. ${planner.downloadSize} to fetch.", "Install", "device-planner", planner.onInstall)
        is LocalPlannerStatus.Installing -> ModelRow(name, "Fetching: ${s.progress}", "", "device-planner", {}, busy = true)
        LocalPlannerStatus.Installed -> ModelRow(name, "Installed.", "Remove", "device-planner", planner.onRemove)
        is LocalPlannerStatus.Failed -> ModelRow(name, "Failed: ${s.message}", "Try again", "device-planner", planner.onInstall)
    }
}

@Composable
private fun SpecialistsRow(sp: LocalOrchestrationSpecialistSetting) {
    val name = "Local orchestration"
    val released = "${sp.releasedRoles} of ${sp.totalRoles} roles released."
    when (val s = sp.status) {
        LocalOrchestrationSpecialistStatus.NotInstalled -> ModelRow(name, released, "Install", "device-specialists", sp.onInstall)
        is LocalOrchestrationSpecialistStatus.Installing -> ModelRow(name, "Fetching: ${s.progress}", "", "device-specialists", {}, busy = true)
        LocalOrchestrationSpecialistStatus.Installed -> ModelRow(
            name, released + (sp.appIntegration?.let { if (it.installed) " App adapter installed." else it.gateSummary?.let { g -> " $g" } ?: "" } ?: ""),
            "Remove", "device-specialists", sp.onRemove,
        )
        is LocalOrchestrationSpecialistStatus.Failed -> ModelRow(name, "Failed: ${s.message}", "Try again", "device-specialists", sp.onInstall)
    }
}

@Composable
private fun AgentServerRows(server: A2aServerSetting) {
    val state = when (val s = server.status) {
        A2aServerStatus.Off -> null
        is A2aServerStatus.Listening -> "Listening on ${s.address}"
        is A2aServerStatus.PortInUse -> "Port ${s.port} is held by another program."
        is A2aServerStatus.Failed -> "Could not start: ${s.detail}"
    }
    DeviceSwitch("Agent server", server.enabled, "device-agent-server", detail = state ?: "Other agents can call The Aive on this computer, each with the token.", onChange = server.onEnabledChange)
    if (!server.enabled) return
    server.agentCardUrl?.let { Text(it, style = deviceDim) }
    if (server.tokenIsTemporary) Text(stringResource(Res.string.device_token_temporary), style = deviceDim)
    Row {
        HudAction(stringResource(Res.string.device_token_copy), server.onCopyToken, tag = "device-token-copy")
        HudAction(stringResource(Res.string.device_token_new), server.onResetToken, tag = "device-token-reset")
    }
    server.providerCard?.let { card ->
        DeviceSwitch("Describe my providers in the card", card.described, "device-provider-card", onChange = card.onChange)
    }
    server.lan?.let { lan ->
        DeviceSwitch("Open to this network", lan.enabled, "device-lan", detail = if (lan.enabled) "Other computers still need the token and your allowance." else null, onChange = lan.onEnabledChange)
        if (lan.enabled) {
            lan.agentCardUrls.forEach { Text(it, style = deviceDim) }
            lan.certificateFingerprint?.let { Text(stringResource(Res.string.device_lan_pin, it), style = deviceDim) }
            lan.waitingClients.forEach { addr ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.device_lan_asking, addr), style = deviceDim, modifier = Modifier.weight(1f))
                    HudAction(stringResource(Res.string.device_lan_allow), { lan.onAllowClient(addr) }, tag = "device-allow-$addr")
                }
            }
            lan.allowedClients.forEach { addr ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.device_lan_allowed, addr), style = deviceDim, modifier = Modifier.weight(1f))
                    HudAction(stringResource(Res.string.device_lan_forget), { lan.onForgetClient(addr) }, tag = "device-forget-$addr")
                }
            }
        }
    }
}

@Composable
private fun RemoteRows(remote: RemoteAccessSetting) {
    DeviceSwitch("Remote access", remote.enabled, "device-remote", detail = remote.status ?: "Lets your own IDEaz on another device reach this app, end to end encrypted.", onChange = remote.onEnabledChange)
    if (!remote.enabled) {
        var relay by remember(remote.relayUrl) { mutableStateOf(remote.relayUrl) }
        HudField(relay, { relay = it; remote.onRelayUrlChange(it) }, remote.defaultRelayUrl, stringResource(Res.string.compute_relay_address))
        return
    }
    remote.pairingCode?.let { code ->
        Text(stringResource(Res.string.device_pair_code, code), style = deviceDim)
        Row {
            HudAction(stringResource(Res.string.device_pair_copy), { remote.onCopyPairingCode(code) }, tag = "device-pair-copy")
            HudAction(stringResource(Res.string.device_pair_share), { remote.onSharePairingCode(code) }, tag = "device-pair-share")
            HudAction(stringResource(Res.string.device_pair_again), remote.onResetPairing, tag = "device-pair-reset")
        }
    }
    remote.statusDetails?.let { Text(it, style = deviceDim) }
}

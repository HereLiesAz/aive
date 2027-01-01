package com.hereliesaz.geministrator

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import com.hereliesaz.geministrator.resources.device_terminal_passphrase
import com.hereliesaz.geministrator.resources.device_terminal_passphrase_off
import com.hereliesaz.geministrator.resources.device_terminal_passphrase_on
import com.hereliesaz.geministrator.resources.device_terminal_passphrase_save
import com.hereliesaz.geministrator.resources.device_terminal_passphrase_short
import com.hereliesaz.geministrator.resources.confirm_forget_client
import com.hereliesaz.geministrator.resources.confirm_erase_crashlog
import com.hereliesaz.geministrator.resources.confirm_remove_model
import com.hereliesaz.geministrator.resources.device_remote_relay_address
import com.hereliesaz.geministrator.share.MaintainerShare
import com.hereliesaz.geministrator.share.ShareRows
import com.hereliesaz.geministrator.resources.device_crashlog_report
import com.hereliesaz.geministrator.resources.device_crashlog_report_full
import com.hereliesaz.geministrator.resources.device_crashlog_report_off
import com.hereliesaz.geministrator.resources.device_crashlog_reported
import com.hereliesaz.geministrator.resources.device_adapter_installed
import com.hereliesaz.geministrator.resources.device_agent_server
import com.hereliesaz.geministrator.resources.device_agent_server_detail
import com.hereliesaz.geministrator.resources.device_control_api
import com.hereliesaz.geministrator.resources.device_control_api_detail
import com.hereliesaz.geministrator.resources.device_crash_detail
import com.hereliesaz.geministrator.resources.device_crash_send
import com.hereliesaz.geministrator.resources.device_crash_waiting
import com.hereliesaz.geministrator.resources.device_crashlog_name
import com.hereliesaz.geministrator.resources.device_crashlog_detail
import com.hereliesaz.geministrator.resources.device_crashlog_show
import com.hereliesaz.geministrator.resources.device_crashlog_hide
import com.hereliesaz.geministrator.resources.device_crashlog_copy
import com.hereliesaz.geministrator.resources.device_crashlog_clear
import com.hereliesaz.geministrator.resources.device_crashlog_empty
import com.hereliesaz.geministrator.resources.device_failed
import com.hereliesaz.geministrator.resources.device_fetching
import com.hereliesaz.geministrator.resources.device_install
import com.hereliesaz.geministrator.resources.device_installed
import com.hereliesaz.geministrator.resources.device_lan_detail
import com.hereliesaz.geministrator.resources.device_lan_open
import com.hereliesaz.geministrator.resources.device_orchestration_name
import com.hereliesaz.geministrator.resources.device_planner_install_detail
import com.hereliesaz.geministrator.resources.device_planner_name
import com.hereliesaz.geministrator.resources.device_provider_card
import com.hereliesaz.geministrator.resources.device_remote
import com.hereliesaz.geministrator.resources.device_remote_detail
import com.hereliesaz.geministrator.resources.device_remove
import com.hereliesaz.geministrator.resources.device_roles_released
import com.hereliesaz.geministrator.resources.device_server_failed
import com.hereliesaz.geministrator.resources.device_server_listening
import com.hereliesaz.geministrator.resources.device_server_port
import com.hereliesaz.geministrator.resources.device_small_tasks
import com.hereliesaz.geministrator.resources.device_small_tasks_detail
import com.hereliesaz.geministrator.resources.device_try_again
import com.hereliesaz.geministrator.resources.device_row_appearance
import com.hereliesaz.geministrator.resources.device_row_appearance_detail
import com.hereliesaz.geministrator.resources.device_row_models
import com.hereliesaz.geministrator.resources.device_row_models_detail
import com.hereliesaz.geministrator.resources.device_row_connections
import com.hereliesaz.geministrator.resources.device_row_connections_detail
import com.hereliesaz.geministrator.resources.device_row_diagnostics
import com.hereliesaz.geministrator.resources.device_row_diagnostics_detail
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
import com.hereliesaz.geministrator.resources.textsize_label
import com.hereliesaz.geministrator.resources.textsize_detail
import com.hereliesaz.geministrator.resources.textsize_option
import com.hereliesaz.geministrator.resources.textsize_option_desc
import com.hereliesaz.geministrator.resources.textsize_preview
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import org.jetbrains.compose.resources.StringResource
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
    /** Offers the Text size choice (the app's own scale on top of the platform's, kept on this device: [TextScale]). */
    val textSize: Boolean = false,
    /** The crash log kept on this computer, with ways to look at, copy and erase it; null where there is none ([LocalCrashLogSetting]). */
    val localCrashLog: LocalCrashLogSetting? = null,
    /** Opt-in sharing of delivery counts and typed notes with the maintainer (docs/PRIVACY.md). */
    val share: MaintainerShare? = null,
    /** Training examples kept from work in refinement levels, off until turned on; null before the runtime has a capture. */
    val training: TrainingExamplesActions? = null,
    /** Desktop loopback control API switch and token rotation (docs/MCP.md); null where unavailable. */
    val controlApi: ControlApiSetting? = null,
) {
    /** There is something here to show. */
    val offered: Boolean
        get() = planner != null || specialists != null || smallTasks?.modelInstalled == true || agentServer != null || remote != null ||
            crash != null || limits.remote != null || limits.localAgents != null || motion || textSize || localCrashLog != null || share != null || controlApi != null || training != null
}

data class ControlApiSetting(
    val enabled: Boolean,
    val address: String? = null,
    val onEnabledChange: (Boolean) -> Unit,
    val onRotateToken: () -> Unit,
    /** Whether the passphrase a terminal asks for has been set; only its check is kept, so it is never shown. */
    val passphraseSet: Boolean,
    /** Sets that passphrase; false when it is too short. */
    val onSetPassphrase: suspend (String) -> Boolean,
)

internal val deviceDim: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)

/** This device is rows: how the app looks, the models it runs, what reaches it, and what is reported or shared. */
@Composable
internal fun DeviceSection(device: DeviceActions) {
    // Only with a model on the device: a switch that does nothing before then is not offered.
    val small = device.smallTasks?.takeIf { it.modelInstalled }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        SubScreens(
            listOfNotNull(
                // Always there: adjusting to the device is offered everywhere.
                MenuScreen(
                    stringResource(Res.string.device_row_appearance), stringResource(Res.string.device_row_appearance_detail), "device-appearance",
                ) { AppearanceRows(device) },
                if (device.planner == null && device.specialists == null && small == null) null
                else MenuScreen(stringResource(Res.string.device_row_models), stringResource(Res.string.device_row_models_detail), "device-models") {
                    device.planner?.let { PlannerRow(it) }
                    device.specialists?.let { SpecialistsRow(it) }
                    small?.let {
                        DeviceSwitch(
                            stringResource(Res.string.device_small_tasks), it.enabled, "device-small-tasks",
                            detail = listOfNotNull(it.runtimeLabel, it.adapterNote).joinToString(" · ").ifBlank { stringResource(Res.string.device_small_tasks_detail) },
                            onChange = it.onEnabledChange,
                        )
                    }
                },
                if (device.agentServer == null && device.controlApi == null && device.remote == null && device.limits.remote == null && device.limits.localAgents == null) null
                else MenuScreen(stringResource(Res.string.device_row_connections), stringResource(Res.string.device_row_connections_detail), "device-connections") {
                    device.agentServer?.let { AgentServerRows(it) }
                    device.controlApi?.let { ControlApiRows(it) }
                    device.remote?.let { RemoteRows(it) }
                    device.limits.remote?.let { Text(platformLimitText(it, remote = true), style = deviceDim) }
                    device.limits.localAgents?.let { Text(platformLimitLocalAgentsText(it), style = deviceDim) }
                },
                if (device.crash == null && device.localCrashLog == null && device.share == null && device.training == null) null
                else MenuScreen(stringResource(Res.string.device_row_diagnostics), stringResource(Res.string.device_row_diagnostics_detail), "device-diagnostics") {
                    device.crash?.let { crash ->
                        DeviceSwitch(stringResource(Res.string.device_crash_send), crash.enabled, "device-crash", detail = crash.payloadPreview()?.let { stringResource(Res.string.device_crash_waiting, it) } ?: stringResource(Res.string.device_crash_detail), onChange = crash.onEnabledChange)
                    }
                    var crashNotes by remember { mutableStateOf(0) }
                    device.localCrashLog?.let { LocalCrashLogRows(it, device.share) { crashNotes++ } }
                    device.share?.let { ShareRows(it, crashNotes) }
                    device.training?.let { TrainingExamplesRows(it) }
                },
            ),
        )
    }
}

/** Text size, motion, and turning heavy options down by what the device needs. */
@Composable
private fun AppearanceRows(device: DeviceActions) {
    if (device.textSize) TextSizeRow()
    if (device.motion) {
        // The app's own range can only turn motion down: the platform's request for none still counts when this is all the way up.
        SectionItem {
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
    // The app turns its heavy options down and up by what the device needs; your own settings are the most it ever uses.
    DeviceSwitch(
        stringResource(Res.string.device_auto_label), DeviceResources.auto, "device-auto-resources",
        detail = DeviceResources.levers.why?.takeIf { DeviceResources.auto }
            ?.let { stringResource(Res.string.device_auto_now, it) } ?: stringResource(Res.string.device_auto_detail),
        onChange = DeviceResources::updateAuto,
    )
}

/** Settings > This device > Text size: one choice for every word in the app, with a line showing the size as it will read. */
@Composable
internal fun TextSizeRow() {
    val now = TextScale.percent
    SectionItem {
        Text(stringResource(Res.string.textsize_label), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(stringResource(Res.string.textsize_detail), style = deviceDim)
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextScaleSteps.steps.forEach { step ->
                val chosen = step == now
                val desc = stringResource(Res.string.textsize_option_desc, step)
                Box(
                    Modifier.weight(1f).testTag("device-textsize-$step")
                        .selectable(selected = chosen, role = Role.RadioButton, onClick = { TextScale.update(step) })
                        .heightIn(min = SectionRules.MIN_TOUCH_DP.dp)
                        .background(if (chosen) HudInk.copy(alpha = 0.28f) else androidx.compose.ui.graphics.Color.Transparent, RectangleShape)
                        .controlEdge(strong = chosen)
                        .semantics { contentDescription = desc },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (if (chosen) "✓ " else "") + stringResource(Res.string.textsize_option, step),
                        maxLines = 1, softWrap = false,
                        style = TextStyle(fontFamily = hudSerif(if (chosen) FontWeight.Bold else FontWeight.Medium), fontSize = 15.sp, color = HudInk),
                    )
                }
            }
        }
        Text(stringResource(Res.string.textsize_preview), style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
    }
}

/**
 * The crash log on this computer: nothing is read until the keeper asks to see it. While they share with the maintainer ([share]), the newest
 * crash can be put in that report as a note, where it is shown before it is sent and goes only by the report's own Send.
 */
@Composable
private fun LocalCrashLogRows(log: LocalCrashLogSetting, share: MaintainerShare?, onNoted: () -> Unit) {
    var noted by remember { mutableStateOf<StringResource?>(null) }
    var shown by remember { mutableStateOf<String?>(null) }
    var looked by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.device_crashlog_name), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(stringResource(Res.string.device_crashlog_detail), style = deviceDim)
        Row {
            HudAction(stringResource(if (looked) Res.string.device_crashlog_hide else Res.string.device_crashlog_show), {
                if (looked) { looked = false; shown = null; noted = null } else { shown = log.read(); looked = true }
            }, tag = "device-crashlog-show")
            if (looked && shown != null) {
                HudAction(stringResource(Res.string.device_crashlog_copy), { clipboard.setText(androidx.compose.ui.text.AnnotatedString(shown.orEmpty())) }, tag = "device-crashlog-copy")
                ConfirmAction(stringResource(Res.string.device_crashlog_clear), stringResource(Res.string.confirm_erase_crashlog), "device-crashlog-clear") { log.clear(); shown = null; looked = true }
            }
        }
        if (share != null && looked && shown != null) {
            HudAction(stringResource(Res.string.device_crashlog_report), {
                noted = when {
                    !share.enabled -> Res.string.device_crashlog_report_off
                    log.newest()?.let(share::addNote) == true -> { onNoted(); Res.string.device_crashlog_reported }
                    else -> Res.string.device_crashlog_report_full
                }
            }, tag = "device-crashlog-report")
            noted?.let { Text(stringResource(it), style = deviceDim, modifier = Modifier.testTag("device-crashlog-noted")) }
        }
        if (looked) Text(shown ?: stringResource(Res.string.device_crashlog_empty), style = deviceDim, modifier = Modifier.testTag("device-crashlog-text"))
    }
}

@Composable
internal fun DeviceSwitch(name: String, on: Boolean, tag: String, detail: String? = null, onChange: (Boolean) -> Unit) {
    SectionItem {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
            HudSwitch(on, onChange, name, tag = tag)
        }
        if (detail != null) Text(detail, style = deviceDim)
    }
}

/** A model that can be fetched or removed: its name and state, and the one verb that fits the state. */
@Composable
private fun ModelRow(name: String, state: String, verb: String, tag: String, onVerb: () -> Unit, busy: Boolean = false, confirm: String? = null) {
    SectionItem {
        Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(state, style = deviceDim)
        if (!busy) {
            if (confirm == null) HudAction(verb, onVerb, tag = tag)
            else ConfirmAction(verb, confirm, tag, onConfirm = onVerb)
        }
    }
}

@Composable
private fun PlannerRow(planner: LocalPlannerSetting) {
    val name = stringResource(Res.string.device_planner_name)
    when (val s = planner.status) {
        LocalPlannerStatus.NotInstalled -> ModelRow(name, stringResource(Res.string.device_planner_install_detail, planner.downloadSize), stringResource(Res.string.device_install), "device-planner", planner.onInstall)
        is LocalPlannerStatus.Installing -> ModelRow(name, stringResource(Res.string.device_fetching, s.progress), "", "device-planner", {}, busy = true)
        LocalPlannerStatus.Installed -> ModelRow(name, stringResource(Res.string.device_installed), stringResource(Res.string.device_remove), "device-planner", planner.onRemove, confirm = stringResource(Res.string.confirm_remove_model, name))
        is LocalPlannerStatus.Failed -> ModelRow(name, stringResource(Res.string.device_failed, plainFailureLine(s.message)), stringResource(Res.string.device_try_again), "device-planner", planner.onInstall)
    }
}

@Composable
private fun SpecialistsRow(sp: LocalOrchestrationSpecialistSetting) {
    val name = stringResource(Res.string.device_orchestration_name)
    val released = stringResource(Res.string.device_roles_released, sp.releasedRoles, sp.totalRoles)
    when (val s = sp.status) {
        LocalOrchestrationSpecialistStatus.NotInstalled -> ModelRow(name, released, stringResource(Res.string.device_install), "device-specialists", sp.onInstall)
        is LocalOrchestrationSpecialistStatus.Installing -> ModelRow(name, stringResource(Res.string.device_fetching, s.progress), "", "device-specialists", {}, busy = true)
        LocalOrchestrationSpecialistStatus.Installed -> ModelRow(
            name, released + (sp.appIntegration?.let { if (it.installed) stringResource(Res.string.device_adapter_installed) else it.gateSummary?.let { g -> " $g" } ?: "" } ?: ""),
            stringResource(Res.string.device_remove), "device-specialists", sp.onRemove,
            confirm = stringResource(Res.string.confirm_remove_model, name),
        )
        is LocalOrchestrationSpecialistStatus.Failed -> ModelRow(name, stringResource(Res.string.device_failed, plainFailureLine(s.message)), stringResource(Res.string.device_try_again), "device-specialists", sp.onInstall)
    }
}

@Composable
private fun AgentServerRows(server: A2aServerSetting) {
    val state = when (val s = server.status) {
        A2aServerStatus.Off -> null
        is A2aServerStatus.Listening -> stringResource(Res.string.device_server_listening, s.address)
        is A2aServerStatus.PortInUse -> stringResource(Res.string.device_server_port, s.port)
        is A2aServerStatus.Failed -> stringResource(Res.string.device_server_failed, s.detail)
    }
    DeviceSwitch(stringResource(Res.string.device_agent_server), server.enabled, "device-agent-server", detail = state ?: stringResource(Res.string.device_agent_server_detail), onChange = server.onEnabledChange)
    if (!server.enabled) return
    server.agentCardUrl?.let { Text(it, style = deviceDim) }
    if (server.tokenIsTemporary) Text(stringResource(Res.string.device_token_temporary), style = deviceDim)
    Row {
        HudAction(stringResource(Res.string.device_token_copy), server.onCopyToken, tag = "device-token-copy")
        HudAction(stringResource(Res.string.device_token_new), server.onResetToken, tag = "device-token-reset")
    }
    server.providerCard?.let { card ->
        DeviceSwitch(stringResource(Res.string.device_provider_card), card.described, "device-provider-card", onChange = card.onChange)
    }
    server.lan?.let { lan ->
        DeviceSwitch(stringResource(Res.string.device_lan_open), lan.enabled, "device-lan", detail = if (lan.enabled) stringResource(Res.string.device_lan_detail) else null, onChange = lan.onEnabledChange)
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
                    ConfirmAction(stringResource(Res.string.device_lan_forget), stringResource(Res.string.confirm_forget_client, addr), "device-forget-$addr") { lan.onForgetClient(addr) }
                }
            }
        }
    }
}

@Composable
private fun RemoteRows(remote: RemoteAccessSetting) {
    val refused = remote.statusDetails?.takeUnless { remote.enabled }?.let { stringResource(Res.string.device_server_failed, it) }
    DeviceSwitch(stringResource(Res.string.device_remote), remote.enabled, "device-remote", detail = remote.status ?: refused ?: stringResource(Res.string.device_remote_detail), onChange = remote.onEnabledChange)
    if (!remote.enabled) {
        var relay by remember(remote.relayUrl) { mutableStateOf(remote.relayUrl) }
        HudField(relay, { relay = it; remote.onRelayUrlChange(it) }, remote.defaultRelayUrl, stringResource(Res.string.device_remote_relay_address))
        return
    }
    remote.pairingCode?.let { code ->
        Text(stringResource(Res.string.device_pair_code, code), style = deviceDim)
        Row {
            HudAction(stringResource(Res.string.device_pair_copy), { remote.onCopyPairingCode(code) }, tag = "device-pair-copy")
            remote.onSharePairingCode?.let { share -> HudAction(stringResource(Res.string.device_pair_share), { share(code) }, tag = "device-pair-share") }
            HudAction(stringResource(Res.string.device_pair_again), remote.onResetPairing, tag = "device-pair-reset")
        }
    }
    remote.statusDetails?.let { Text(it, style = deviceDim) }
}

@Composable
private fun ControlApiRows(controlApi: ControlApiSetting) {
    DeviceSwitch(
        stringResource(Res.string.device_control_api),
        controlApi.enabled,
        "device-control-api",
        detail = stringResource(Res.string.device_control_api_detail),
        onChange = controlApi.onEnabledChange,
    )
    if (controlApi.enabled) {
        controlApi.address?.let { Text(it, style = deviceDim) }
        HudAction(stringResource(Res.string.device_token_new), controlApi.onRotateToken, tag = "device-control-api-token-reset")
        TerminalPassphraseRow(controlApi)
    }
}

/** The field for the passphrase a terminal asks for. What is typed lives only until it is set. */
@Composable
private fun TerminalPassphraseRow(controlApi: ControlApiSetting) {
    var typed by remember { mutableStateOf("") }
    var short by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val label = stringResource(Res.string.device_terminal_passphrase)
    fun save() {
        scope.launch {
            val kept = controlApi.onSetPassphrase(typed)
            if (kept) typed = ""
            short = !kept
        }
    }
    HudField(
        typed, { typed = it; short = false }, placeholder = label, description = label,
        modifier = Modifier.testTag("device-terminal-passphrase"), hidden = true, onSend = ::save,
        trailing = { HudAction(stringResource(Res.string.device_terminal_passphrase_save), ::save, tag = "device-terminal-passphrase-save") },
    )
    Text(
        stringResource(
            when {
                short -> Res.string.device_terminal_passphrase_short
                controlApi.passphraseSet -> Res.string.device_terminal_passphrase_on
                else -> Res.string.device_terminal_passphrase_off
            },
        ),
        style = deviceDim,
    )
}

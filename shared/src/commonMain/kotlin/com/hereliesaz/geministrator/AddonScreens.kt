package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.addons.AddonScreen
import com.hereliesaz.geministrator.addons.AddonScreenItem
import com.hereliesaz.geministrator.addons.AddonScreenSection
import com.hereliesaz.geministrator.addons.AzphaltPackageParser
import com.hereliesaz.geministrator.addons.HostPermission
import com.hereliesaz.geministrator.azphalt.InstalledAzphaltWorkflowPackage
import com.hereliesaz.geministrator.azphalt.InstalledAzphaltWorkflowScreen
import com.hereliesaz.geministrator.policy.InProcessPolicyDecisionPoint
import com.hereliesaz.geministrator.policy.PolicyAction
import com.hereliesaz.geministrator.policy.PolicyRequest
import com.hereliesaz.geministrator.policy.PolicyResource
import com.hereliesaz.geministrator.policy.PolicySubject
import com.hereliesaz.geministrator.policy.isAllowed
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.addon_action_not_allowed
import com.hereliesaz.geministrator.resources.addon_action_unknown
import com.hereliesaz.geministrator.resources.addon_not_started
import com.hereliesaz.geministrator.resources.addon_screen_unreadable
import com.hereliesaz.geministrator.resources.addon_started
import com.hereliesaz.geministrator.resources.addon_values_not_kept
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.stringResource

/*
 * The screens an installed package brings (docs/architecture/ADDONS.md, Native declarative screens). The package describes a screen as
 * data and the app draws it; nothing of the package's runs. An action is a request, and the only one the app grants is starting one of
 * the package's own hives with what was filled in.
 */

/** What was filled in on a package's screens, kept on this device under the package's own ID and gone with the package. */
internal class AddonValueStore(private val settings: Settings = Settings()) {
    private val shape = MapSerializer(String.serializer(), String.serializer())

    fun read(packageId: String): Map<String, String> = settings.getStringOrNull(key(packageId))?.let { raw ->
        try {
            Json.decodeFromString(shape, raw)
        } catch (failure: IllegalArgumentException) {
            appLog("AddonScreens", "Values kept for a package could not be read: ${failure.message}")
            null
        }
    }.orEmpty()

    fun write(packageId: String, values: Map<String, String>) = settings.putString(key(packageId), Json.encodeToString(shape, values))

    fun forget(packageId: String) = settings.remove(key(packageId))

    private fun key(packageId: String) = "aive.addon-values.v1.$packageId"
}

/** What an action on a package's screen can come to. */
internal enum class AddonActionStanding { Allowed, NotPermitted, Unknown }

/** One installed package as its screens see it: only what its keeper approved when installing it. */
internal class AddonScreenHost(private val pkg: InstalledAzphaltWorkflowPackage, private val store: AddonValueStore) {
    private val subject = PolicySubject.Addon(pkg.packageId, AzphaltPackageParser().parseRequestedPermissions(pkg.approvedHostPermissions))

    fun may(permission: HostPermission): Boolean = InProcessPolicyDecisionPoint.decide(
        PolicyRequest(subject = subject, action = PolicyAction.UseHostCapability(permission), resource = PolicyResource.hostApi(permission)),
    ).isAllowed

    /** The screens that may be shown; none without the permission. */
    val screens: List<InstalledAzphaltWorkflowScreen> get() = if (may(HostPermission.UiScreen)) pkg.screens else emptyList()

    fun values(): Map<String, String> = if (may(HostPermission.ScopedSettings)) store.read(pkg.packageId) else emptyMap()

    /** Keeps [values] where the package may; without the permission they last while the screen is open. */
    fun keep(values: Map<String, String>) {
        if (may(HostPermission.ScopedSettings)) store.write(pkg.packageId, values)
    }

    /** An action's ID names the hive of this package that it starts. */
    fun standing(actionId: String): AddonActionStanding = when {
        actionId !in pkg.workflowDefinitionIds -> AddonActionStanding.Unknown
        !may(HostPermission.WorkflowLaunch) -> AddonActionStanding.NotPermitted
        else -> AddonActionStanding.Allowed
    }
}

private val addonScreenJson = Json { ignoreUnknownKeys = true }

/** The screen as the package wrote it; null when this app cannot read it (another format, or a part it does not know). */
internal fun InstalledAzphaltWorkflowScreen.read(): AddonScreen? = try {
    addonScreenJson.decodeFromString(AddonScreen.serializer(), payloadText)
} catch (failure: IllegalArgumentException) {
    appLog("AddonScreens", "Screen $id could not be read: ${failure.message}")
    null
}

/** What was filled in on this screen, a line for each, for the hive it starts; null when nothing was. */
internal fun AddonScreen.filledIn(values: Map<String, String>): String? =
    sections.flatMap { section -> when (section) { is AddonScreenSection.Group -> section.items } }.mapNotNull { item ->
        when (item) {
            is AddonScreenItem.TextInput -> values[item.bindingId]?.trim()?.ifEmpty { null }?.let { "${item.label}: $it" }
            is AddonScreenItem.Select -> values[item.bindingId]?.takeIf { it in item.options }?.let { "${item.label}: $it" }
            is AddonScreenItem.Toggle -> values[item.bindingId]?.let { "${item.label}: ${if (it == ADDON_ON) "yes" else "no"}" }
            is AddonScreenItem.Text, is AddonScreenItem.Record, is AddonScreenItem.Status, is AddonScreenItem.Action -> null
        }
    }.joinToString("\n").ifEmpty { null }

private const val ADDON_ON = "true"

/** One of a package's screens. [startHive] starts a hive by its ID with what was filled in; false when it could not be started. */
@Composable
internal fun AddonScreenPage(host: AddonScreenHost, entry: InstalledAzphaltWorkflowScreen, onBack: () -> Unit, startHive: suspend (String, String?) -> Boolean) {
    val screen = remember(entry) { entry.read() }
    var values by remember(host, entry) { mutableStateOf(host.values()) }
    // The action that was tapped and whether its hive started, said under it.
    var outcome by remember(entry) { mutableStateOf<Pair<String, Boolean>?>(null) }
    val scope = rememberLoggedScope()
    val set = { binding: String, value: String -> values = values + (binding to value); host.keep(values) }
    Column {
        PageHeader(screen?.title?.ifBlank { null } ?: entry.name ?: entry.id, tag = "addon-back", onBack = onBack)
        if (screen == null) {
            Text(stringResource(Res.string.addon_screen_unreadable), style = deviceDim)
            return@Column
        }
        if (!host.may(HostPermission.ScopedSettings)) Text(stringResource(Res.string.addon_values_not_kept), style = deviceDim)
        for (section in screen.sections) when (section) {
            is AddonScreenSection.Group -> {
                HudCaption(section.title)
                for (item in section.items) when (item) {
                    is AddonScreenItem.Text -> Text(item.content, style = deviceDim)
                    is AddonScreenItem.Record -> Text("${item.key}: ${item.value}", style = deviceDim)
                    is AddonScreenItem.Status -> Text("${item.label}: ${item.status}", style = deviceDim)
                    is AddonScreenItem.TextInput -> {
                        Text(item.label, style = deviceDim)
                        HudField(values[item.bindingId].orEmpty(), { set(item.bindingId, it) }, item.label, item.label, modifier = Modifier.testTag("addon-field-${item.bindingId}"))
                    }
                    is AddonScreenItem.Select -> {
                        Text(item.label, style = deviceDim)
                        for (option in item.options) ChoiceItem(
                            values[item.bindingId] == option, { set(item.bindingId, option) }, "${item.label}: $option", tag = "addon-option-${item.bindingId}-$option",
                        ) { Text(option, color = HudInk) }
                    }
                    is AddonScreenItem.Toggle ->
                        DeviceSwitch(item.label, values[item.bindingId] == ADDON_ON, "addon-switch-${item.bindingId}") { set(item.bindingId, it.toString()) }
                    is AddonScreenItem.Action -> when (host.standing(item.actionId)) {
                        AddonActionStanding.Unknown -> Text(stringResource(Res.string.addon_action_unknown, item.label), style = deviceDim)
                        AddonActionStanding.NotPermitted -> Text(stringResource(Res.string.addon_action_not_allowed, item.label), style = deviceDim)
                        AddonActionStanding.Allowed -> {
                            HudAction(item.label, {
                                outcome = null
                                scope.launch {
                                    val started = try {
                                        startHive(item.actionId, screen.filledIn(values))
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        appLog("AddonScreens", "Starting a package's hive failed: ${failure.message}")
                                        false
                                    }
                                    outcome = item.actionId to started
                                }
                            }, glyph = HudGlyph.Play, tag = "addon-action-${item.actionId}")
                            outcome?.takeIf { it.first == item.actionId }?.let {
                                Text(
                                    stringResource(if (it.second) Res.string.addon_started else Res.string.addon_not_started), style = hudCaps(9),
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

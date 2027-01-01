package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_remove_source
import com.hereliesaz.geministrator.resources.option_connect
import com.hereliesaz.geministrator.resources.option_connected
import com.hereliesaz.geministrator.resources.option_connected_off
import com.hereliesaz.geministrator.resources.option_key_rejected
import com.hereliesaz.geministrator.resources.option_key_saved
import com.hereliesaz.geministrator.resources.option_no_key
import com.hereliesaz.geministrator.resources.option_session_expired
import com.hereliesaz.geministrator.resources.option_sign_in
import com.hereliesaz.geministrator.resources.option_signed_in
import com.hereliesaz.geministrator.resources.option_signed_in_off
import com.hereliesaz.geministrator.resources.option_sign_in_then_close
import com.hereliesaz.geministrator.resources.option_signing_in
import com.hereliesaz.geministrator.resources.confirm_sign_out_source
import com.hereliesaz.geministrator.resources.sources_tab_available
import com.hereliesaz.geministrator.resources.more_sources_allow_per_call
import com.hereliesaz.geministrator.resources.more_sources_per_call_off
import com.hereliesaz.geministrator.resources.more_sources_per_call_on
import com.hereliesaz.geministrator.resources.more_sources_subscriptions_first
import com.hereliesaz.geministrator.resources.more_sources_subscriptions_first_detail
import com.hereliesaz.geministrator.resources.sources_keyless_warning
import com.hereliesaz.geministrator.resources.sources_keyless_warning_read
import com.hereliesaz.geministrator.resources.sources_menu_endpoint
import com.hereliesaz.geministrator.resources.sources_menu_endpoint_summary
import com.hereliesaz.geministrator.resources.sources_menu_failing
import com.hereliesaz.geministrator.resources.sources_menu_list
import com.hereliesaz.geministrator.resources.sources_menu_list_summary
import com.hereliesaz.geministrator.resources.sources_menu_spend_summary
import com.hereliesaz.geministrator.resources.sources_menu_subscriptions
import com.hereliesaz.geministrator.resources.sources_menu_subscriptions_off
import com.hereliesaz.geministrator.resources.sources_menu_subscriptions_on
import com.hereliesaz.geministrator.resources.sources_tab_disabled
import com.hereliesaz.geministrator.resources.sources_tab_enabled
import com.hereliesaz.geministrator.resources.sources_failure_failed
import com.hereliesaz.geministrator.resources.sources_failure_key_rejected
import com.hereliesaz.geministrator.resources.sources_failure_offline
import com.hereliesaz.geministrator.resources.sources_failure_out_of_credit
import com.hereliesaz.geministrator.resources.sources_failure_rate_limited
import com.hereliesaz.geministrator.resources.sources_failure_refused
import com.hereliesaz.geministrator.resources.sources_failure_server_error
import com.hereliesaz.geministrator.resources.sources_failure_sign_in_again
import com.hereliesaz.geministrator.resources.sources_failure_timed_out
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hud_cd_source_down
import com.hereliesaz.geministrator.resources.hud_cd_source_up
import com.hereliesaz.geministrator.resources.mcp_elicit_on
import com.hereliesaz.geministrator.resources.settings_sources
import com.hereliesaz.geministrator.resources.settings_sources_add_credit
import com.hereliesaz.geministrator.resources.settings_sources_cap_per_hour
import com.hereliesaz.geministrator.resources.settings_sources_cap_per_hour_cd
import com.hereliesaz.geministrator.resources.settings_sources_cap_per_swarm
import com.hereliesaz.geministrator.resources.settings_sources_cap_per_swarm_cd
import com.hereliesaz.geministrator.resources.settings_sources_empty_available
import com.hereliesaz.geministrator.resources.settings_sources_empty_enabled
import com.hereliesaz.geministrator.resources.settings_sources_empty_saved
import com.hereliesaz.geministrator.resources.settings_sources_back_in_days
import com.hereliesaz.geministrator.resources.settings_sources_back_in_hours
import com.hereliesaz.geministrator.resources.settings_sources_back_in_minutes
import com.hereliesaz.geministrator.resources.settings_sources_back_in_seconds
import com.hereliesaz.geministrator.resources.settings_sources_per_address
import com.hereliesaz.geministrator.resources.settings_sources_get_key
import com.hereliesaz.geministrator.resources.settings_sources_keep
import com.hereliesaz.geministrator.resources.settings_sources_named_on
import com.hereliesaz.geministrator.resources.settings_sources_no_safe_place
import com.hereliesaz.geministrator.resources.settings_sources_nothing_reaches
import com.hereliesaz.geministrator.resources.settings_sources_open_named
import com.hereliesaz.geministrator.resources.settings_sources_order_hint
import com.hereliesaz.geministrator.resources.settings_sources_remove_this
import com.hereliesaz.geministrator.resources.settings_sources_save_key
import com.hereliesaz.geministrator.resources.settings_sources_sign_in_again
import com.hereliesaz.geministrator.resources.settings_sources_pairing_code
import com.hereliesaz.geministrator.resources.settings_sources_use_browser
import com.hereliesaz.geministrator.resources.settings_sources_sign_out
import com.hereliesaz.geministrator.resources.settings_sources_signin_window_failed
import com.hereliesaz.geministrator.resources.settings_sources_spend_caps
import com.hereliesaz.geministrator.resources.settings_sources_spend_caps_note
import com.hereliesaz.geministrator.resources.settings_sources_ways_to_connect
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What a recorded HTTP failure detail starts with, and what joins it to the failure label: protocol and punctuation, not words. */
private const val HTTP_FAILURE_PREFIX = "HTTP"
private const val FAILURE_DETAIL_SEPARATOR = " \u00b7 "

/**
 * What the keeper can do about their Sources from inside the world: which are connected and which just failed and why, a key to
 * paste or replace, a switch, a disconnect. Null parts are what the platform cannot do (those controls are not drawn).
 */
internal class SourcesActions(
    /** Ids of the Sources with a stored key or keyless link. */
    val linked: Set<String>,
    /** The Sources the last launch tried and failed with, and what went wrong with each. */
    val failed: Map<String, ErrorKind>,
    /** The last launch failed for want of a working Source (all failed, a key rejected, credit spent): the notice offers the way here. */
    val problem: Boolean,
    /** Stores [key] for the Source; false when it could not be kept (no secure store on this computer). */
    val saveKey: ((id: String, key: String) -> Boolean)?,
    /** Links a keyless Source at once. */
    val connectFree: ((String) -> Unit)?,
    val disconnect: (String) -> Unit,
    /** The keeper's spend caps, shown under the Sources: they are about what these Sources cost. Null where there is nowhere to keep them. */
    val spend: SpendCapStore? = null,
    /** What each failed Source really said (its HTTP status and a short excerpt), by id: the proof under "Rate limited" or "Having trouble". */
    val failedDetail: Map<String, String> = emptyMap(),
    /** How long each failed Source asked to be left alone, in milliseconds, by id (its own `Retry-After`, not capped). */
    val failedWait: Map<String, Long> = emptyMap(),
    /** Signing in to a Source's own account in a browser; null where the platform has none. */
    val accountSignIn: SourceAccountSignIn? = null,
) {
    /** There is something to do about the Sources themselves (the caps do not need one). */
    val listed: Boolean get() = saveKey != null || connectFree != null
}

/** What a Source's row offers to mend it. Only what applies to its state now; a healthy, connected Source offers none. */
internal enum class SourceStep { Connect, AddKey, ReplaceKey, AddCredit }

/** The steps that apply to a Source: a way to connect one that is not, and for a connected one only what its last failure calls for. */
internal fun sourceSteps(
    entry: ProviderCatalogEntry, linked: Boolean, failure: ErrorKind?, canSaveKey: Boolean, canConnectFree: Boolean,
): List<SourceStep> = when {
    !linked && entry.keyOptional && canConnectFree -> listOf(SourceStep.Connect)
    !linked && takesKey(entry) && canSaveKey -> listOf(SourceStep.AddKey)
    linked && failure == ErrorKind.KeyRejected && takesKey(entry) && canSaveKey -> listOf(SourceStep.ReplaceKey)
    linked && failure == ErrorKind.OutOfCredit && entry.apiKeyUrl.startsWith("http") -> listOf(SourceStep.AddCredit)
    else -> emptyList()
}

/** The Sources, failed ones first, then the connected, then the rest. */
internal fun orderedSources(entries: List<ProviderCatalogEntry>, linked: Set<String>, failed: Set<String>): List<ProviderCatalogEntry> =
    entries.sortedWith(compareBy({ if (it.id in failed) 0 else 1 }, { if (it.id in linked) 0 else 1 }))

/** A wait in the largest whole unit it reaches, rounded: 16 days, 1 hour, 90 seconds becomes 2 minutes. Pure. */
internal enum class WaitUnit { Seconds, Minutes, Hours, Days }

internal fun humanWait(millis: Long): Pair<WaitUnit, Long> {
    val seconds = (millis.coerceAtLeast(0L) + 500L) / 1000L
    return when {
        seconds < 90L -> WaitUnit.Seconds to maxOf(seconds, 1L)
        seconds < 60L * 60L - 30L -> WaitUnit.Minutes to (seconds + 30L) / 60L
        seconds < 36L * 3600L -> WaitUnit.Hours to (seconds + 1800L) / 3600L
        else -> WaitUnit.Days to (seconds + 43_200L) / 86_400L
    }
}

/** The wait a failed Source asked for, drawn as words ("back in about 2 hours"). */
@Composable
private fun waitText(millis: Long): String {
    val (unit, n) = humanWait(millis)
    val count = n.toInt()
    return when (unit) {
        WaitUnit.Seconds -> stringResource(Res.string.settings_sources_back_in_seconds, count)
        WaitUnit.Minutes -> stringResource(Res.string.settings_sources_back_in_minutes, count)
        WaitUnit.Hours -> stringResource(Res.string.settings_sources_back_in_hours, count)
        WaitUnit.Days -> stringResource(Res.string.settings_sources_back_in_days, count)
    }
}

/** What a failure said, in a few words for a Source's row. */
internal fun failureLabel(kind: ErrorKind): StringResource = when (kind) {
    ErrorKind.OutOfCredit -> Res.string.sources_failure_out_of_credit
    ErrorKind.KeyRejected -> Res.string.sources_failure_key_rejected
    ErrorKind.RateLimited -> Res.string.sources_failure_rate_limited
    ErrorKind.Offline -> Res.string.sources_failure_offline
    ErrorKind.TimedOut -> Res.string.sources_failure_timed_out
    ErrorKind.ServerError -> Res.string.sources_failure_server_error
    ErrorKind.Blocked -> Res.string.sources_failure_refused
    ErrorKind.NoAgent, ErrorKind.OutputTooLong, ErrorKind.InputTooLong, ErrorKind.BadRequest, ErrorKind.NativeCore, ErrorKind.Other -> Res.string.sources_failure_failed
}

/** What a failure of [entry] says: an expired web session is a sign-in to redo, not a key to replace. */
internal fun failureLabelFor(entry: ProviderCatalogEntry, kind: ErrorKind): StringResource =
    if (ProviderCatalog.isWebSession(entry.id) && kind == ErrorKind.KeyRejected) Res.string.sources_failure_sign_in_again else failureLabel(kind)

/** Whether the Source can take a key the keeper types (it has a label for one, and is not a CLI, local or browser Source). */
internal fun takesKey(entry: ProviderCatalogEntry): Boolean = entry.credentialLabel.isNotBlank()

/** The Sources in three groups: the ones that are on, the ones kept but switched off, and the ones not yet set up. */
internal enum class SourceTab(val title: org.jetbrains.compose.resources.StringResource) {
    Enabled(Res.string.sources_tab_enabled), Disabled(Res.string.sources_tab_disabled), Available(Res.string.sources_tab_available),
}

/** Which group a Source is in: linked and on is Enabled, linked and switched off is Disabled (its key or link is kept), and the rest are Available. */
internal fun sourceTab(linked: Boolean, enabled: Boolean): SourceTab = when {
    linked && enabled -> SourceTab.Enabled
    linked -> SourceTab.Disabled
    else -> SourceTab.Available
}

/** What a group says when it is empty, and where to go. */
@Composable
private fun emptySourceTab(tab: SourceTab): String = when (tab) {
    SourceTab.Enabled -> stringResource(Res.string.settings_sources_empty_enabled)
    SourceTab.Disabled -> stringResource(Res.string.settings_sources_empty_saved)
    SourceTab.Available -> stringResource(Res.string.settings_sources_empty_available)
}

/** The Sources' menu: rows only, each a screen of its own (the Sources, an endpoint of your own, the spend caps, the subscriptions). */
@Composable
internal fun SourcesMenu(actions: SourcesActions, jump: Int? = null) {
    val cliHost = com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost.current
    var preference by remember { mutableStateOf(com.hereliesaz.geministrator.providers.SourcePreferenceStore.current) }
    val failing = actions.failed.keys.map { vendorOf(it) ?: it }.toSet().size
    // Jumped to because a Source failed: the list opens at once, not the rows, and again on a later jump.
    val toList = jump != null && actions.listed && (actions.problem || actions.failed.isNotEmpty())
    val openScreen = remember { mutableStateOf("sources-open-list".takeIf { toList }) }
    androidx.compose.runtime.LaunchedEffect(jump) { if (toList) openScreen.value = "sources-open-list" }
    SubScreens(
        openTag = openScreen,
        screens = listOfNotNull(
            MenuScreen(
                stringResource(Res.string.sources_menu_list),
                if (failing > 0) stringResource(Res.string.sources_menu_failing, failing) else stringResource(Res.string.sources_menu_list_summary),
                "sources-open-list",
            ) { SourcesList(actions) }.takeIf { actions.listed },
            MenuScreen(
                stringResource(Res.string.sources_menu_endpoint), stringResource(Res.string.sources_menu_endpoint_summary), "sources-open-endpoint",
            ) { MyEndpointsBlock(actions) }.takeIf { actions.listed },
            actions.spend?.let { store ->
                MenuScreen(
                    stringResource(Res.string.settings_sources_spend_caps), stringResource(Res.string.sources_menu_spend_summary), "sources-open-spend",
                ) { SpendCapsRows(store) }
            },
            // Only where there is a command-line agent to put first.
            MenuScreen(
                stringResource(Res.string.sources_menu_subscriptions),
                stringResource(if (preference.subscriptionFirst) Res.string.sources_menu_subscriptions_on else Res.string.sources_menu_subscriptions_off),
                "sources-open-subscriptions",
            ) {
                SubscriptionPreference(preference) { next ->
                    com.hereliesaz.geministrator.providers.SourcePreferenceStore.set(next)
                    preference = next
                }
            }.takeIf { cliHost != null },
        ),
    )
}

/** Whether work goes to the subscriptions' own agents first, and whether a Source that bills every call may still be used. */
@Composable
private fun SubscriptionPreference(
    preference: com.hereliesaz.geministrator.providers.SourcePreference, change: (com.hereliesaz.geministrator.providers.SourcePreference) -> Unit,
) {
    DeviceSwitch(
        stringResource(Res.string.more_sources_subscriptions_first), preference.subscriptionFirst, "sources-subscription-first",
        detail = stringResource(Res.string.more_sources_subscriptions_first_detail),
    ) { change(preference.copy(subscriptionFirst = it)) }
    if (preference.subscriptionFirst) {
        DeviceSwitch(
            stringResource(Res.string.more_sources_allow_per_call), preference.allowPerCall, "sources-allow-per-call",
            detail = if (preference.allowPerCall) stringResource(Res.string.more_sources_per_call_on) else stringResource(Res.string.more_sources_per_call_off),
        ) { change(preference.copy(allowPerCall = it)) }
    }
}

/** One row per Source, in three tabs (Enabled, Disabled, Available), failed ones first in each. */
@Composable
internal fun SourcesList(actions: SourcesActions, modifier: Modifier = Modifier) {
    val endpointsNow by com.hereliesaz.geministrator.providers.MyEndpoints.endpoints.collectAsState()
    // A tap on a Source opens its page: every way there is to hook into it.
    var detailId by remember { mutableStateOf<String?>(null) }
    // The tab the keeper picked, held up here so it is still picked after a Source's page is shut.
    var chosen by remember { mutableStateOf<SourceTab?>(null) }
    // Command-line agents with no vendor Source are Sources of their own; read again whenever a page closes, since its controls change them.
    val cliStatuses = rememberCliStatuses(com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost.current, detailId).first
    val cliRows = standaloneCliAgents(cliStatuses)
    // Every agent that is on counts, a vendor's own too: it is one of the ways in to that vendor's row.
    val cliOn = cliStatuses.filter { it.enabled && it.offered }.map { it.spec.id }.toSet()
    val linkedAll = actions.linked + cliOn
    val cliIds = cliRows.map { it.spec.id }
    val entries = remember(actions.linked, actions.failed, endpointsNow, cliIds, cliOn) {
        // A vendor's web account and free link are ways in on its page, not rows of their own.
        orderedSources(ProviderCatalog.entries.filter { vendorOf(it.id) == null } + cliIds.mapNotNull(ProviderCatalog::entry), linkedAll, actions.failed.keys.map { vendorOf(it) ?: it }.toSet())
    }
    // Read in composition: switching a Source off moves it from Enabled to Disabled at once. A command-line agent is on or off in its own page.
    // A vendor is linked and on when any way in to it is: its key, its signed-in account, its free link or its agent.
    val grouped = entries.groupBy { entry ->
        val ways = vendorIds(entry.id)
        sourceTab(ways.any { it in linkedAll }, ways.any { it in linkedAll && (it in cliIds || ProviderEnablement.isEnabled(it)) })
    }
    val detail = detailId?.let { id -> entries.firstOrNull { it.id == id } }
    if (detail != null) {
        SourceDetail(detail, actions, onBack = { detailId = null }, onOpen = { detailId = it }, modifier = modifier)
        return
    }
    val shown = chosen ?: if (grouped[SourceTab.Enabled].orEmpty().isNotEmpty()) SourceTab.Enabled else SourceTab.Available
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (actions.listed) {
            val rows = grouped[shown].orEmpty()
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                SideTabRail(SourceTab.entries, shown, { stringResource(it.title) + " " + grouped[it].orEmpty().size }) { chosen = it }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (rows.isEmpty()) Text(emptySourceTab(shown), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
                    if (shown == SourceTab.Enabled) {
                        EnabledSourceRows(SourceOrder.ordered(rows) { it.id }, actions) { detailId = it }
                    } else {
                        rows.forEach { entry -> SourceRow(entry, actions) { detailId = entry.id } }
                    }
                }
            }
        }
    }
}

/** What a typed cap means: blank clears it, a positive number sets it, anything else is not a cap (null here, so it is never saved). */
internal fun parseCap(text: String): Result<Double?> {
    val t = text.trim().removePrefix("$").trim()
    if (t.isEmpty()) return Result.success(null)
    val v = t.toDoubleOrNull()
    return if (v != null && v.isFinite() && v > 0.0) Result.success(v) else Result.failure(IllegalArgumentException("not a cap"))
}

private fun capText(usd: Double?): String = usd?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty()

/** The two caps, in US dollars: a run stops when its known cost reaches the first, and no run starts or goes on once the last hour's spend reaches the second. */
@Composable
private fun SpendCapsRows(store: SpendCapStore) {
    var saved by remember(store) { mutableStateOf(store.caps) }
    var run by remember(store) { mutableStateOf(capText(saved.runCostCapUsd)) }
    var hour by remember(store) { mutableStateOf(capText(saved.hourlySpendCapUsd)) }
    val runCap = parseCap(run)
    val hourCap = parseCap(hour)
    val changed = run.trim() != capText(saved.runCostCapUsd) || hour.trim() != capText(saved.hourlySpendCapUsd)
    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(Res.string.settings_sources_spend_caps_note),
            style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim),
        )
        HudField(run, { run = it }, stringResource(Res.string.settings_sources_cap_per_swarm), stringResource(Res.string.settings_sources_cap_per_swarm_cd))
        HudField(hour, { hour = it }, stringResource(Res.string.settings_sources_cap_per_hour), stringResource(Res.string.settings_sources_cap_per_hour_cd))
        // Offered only for numbers that are caps (or blanks that clear one), and only once something changed.
        if (changed && runCap.isSuccess && hourCap.isSuccess) {
            HudAction(stringResource(Res.string.settings_sources_keep), {
                store.setRunCostCap(runCap.getOrNull())
                store.setHourlySpendCap(hourCap.getOrNull())
                saved = store.caps
                run = capText(saved.runCostCapUsd)
                hour = capText(saved.hourlySpendCapUsd)
            }, glyph = HudGlyph.Check, tag = "spend-keep")
        }
    }
}

/**
 * The Enabled Sources in the order they are attempted. Long-press a row and drag it up or down to change that order; the others make
 * way as it passes them, and letting go keeps it ([SourceOrder]). A tap, the switch and the arrow work as on any row. The drag is taken
 * by the row once the press is long enough, so the sheet behind it neither scrolls nor is dismissed while a row is held.
 */
@Composable
private fun EnabledSourceRows(rows: List<ProviderCatalogEntry>, actions: SourcesActions, onOpen: (String) -> Unit) {
    var order by remember(rows.map { it.id }) { mutableStateOf(rows.map { it.id }) }
    val byId = rows.associateBy { it.id }
    val heights = remember { mutableMapOf<String, Int>() }
    var held by remember { mutableStateOf<String?>(null) }
    var offsetY by remember { mutableStateOf(0f) }
    val moveUp = stringResource(Res.string.hud_cd_source_up)
    val moveDown = stringResource(Res.string.hud_cd_source_down)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (order.size > 1) Text(stringResource(Res.string.settings_sources_order_hint), style = hudCaps(10))
        order.forEachIndexed { index, id ->
            val entry = byId[id] ?: return@forEachIndexed
            val lifted = held == id
            Box(
                Modifier
                    .onSizeChanged { heights[id] = it.height }
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (lifted) offsetY else 0f
                        scaleX = if (lifted) 1.03f else 1f
                        scaleY = if (lifted) 1.03f else 1f
                        shadowElevation = if (lifted) 24f else 0f
                    }
                    .background(if (lifted) HudInk.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent)
                    .semantics {
                        // The same reorder without a long-press drag, for a screen reader or a switch.
                        val move = { by: Int -> order = movedBy(order, id, by); SourceOrder.set(mergedOrder(SourceOrder.placed, order)); true }
                        customActions = buildList {
                            if (index > 0) add(CustomAccessibilityAction(moveUp) { move(-1) })
                            if (index < order.lastIndex) add(CustomAccessibilityAction(moveDown) { move(1) })
                        }
                    }
                    .pointerInput(id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { held = id; offsetY = 0f },
                            onDragEnd = {
                                held = null
                                offsetY = 0f
                                SourceOrder.set(mergedOrder(SourceOrder.placed, order))
                            },
                            onDragCancel = { held = null; offsetY = 0f; order = rows.map { it.id } },
                            onDrag = { change, delta ->
                                change.consume()
                                offsetY += delta.y
                                val at = order.indexOf(id)
                                val to = dragTarget(at, offsetY, order.map { heights[it] ?: 1 })
                                if (to != at) {
                                    // The row now sits where its neighbour was: measure the offset from its new home.
                                    val passed = (heights[order[to]] ?: 0) * if (to > at) 1 else -1
                                    order = order.toMutableList().apply { add(to, removeAt(at)) }
                                    offsetY -= passed
                                }
                            },
                        )
                    },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1}", style = hudCaps(10, if (lifted) HudInk else HudDim), modifier = Modifier.width(22.dp))
                    Box(Modifier.weight(1f)) { SourceRow(entry, actions) { onOpen(id) } }
                }
            }
        }
    }
}

/** One line of the list: the Source's name, what is wrong with it if anything, and a way in to its page (its switch is there). */
@Composable
private fun SourceRow(entry: ProviderCatalogEntry, actions: SourcesActions, onOpen: () -> Unit) {
    // What went wrong with any way in to this vendor is said on its row.
    val failedWay = vendorIds(entry.id).firstOrNull { it in actions.failed }
    val failure = failedWay?.let { actions.failed[it] }
    val failureEntry = failedWay?.let(ProviderCatalog::entry) ?: entry
    val openLabel = stringResource(Res.string.settings_sources_open_named, entry.displayName)
    Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().tappable({ onOpen() }, label = openLabel).padding(vertical = SectionRules.ITEM_PADDING_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(entry.displayName, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
            // Said only when something went wrong: a connected Source's state is its switch, a missing one's is its page.
            if (failure != null) Text(stringResource(failureLabelFor(failureEntry, failure)) + failedWay?.let { actions.failedWait[it] }?.let { ", " + waitText(it) }.orEmpty() + failedWay?.let { actions.failedDetail[it] }?.substringBefore(':')?.takeIf { it.startsWith(HTTP_FAILURE_PREFIX) }?.let { FAILURE_DETAIL_SEPARATOR + it }.orEmpty(), style = hudCaps(10))
        }
        Chevron()
    }
    KeylessWarning(vendorIds(entry.id).filter { it in actions.linked && ProviderEnablement.isEnabled(it) })
    SectionDivider()
    }
}

/** Under the row of a keyless Source that is on: what it is sent leaves the device and may be logged. Said once for each, until the keeper has read it. */
@Composable
private fun KeylessWarning(ids: List<String>) {
    var unread by remember(ids) { mutableStateOf(KeylessDefaults.unwarned(ids)) }
    unread.forEach { id ->
        val name = ProviderCatalog.entry(id)?.displayName ?: return@forEach
        Text(stringResource(Res.string.sources_keyless_warning, name), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
        HudAction(stringResource(Res.string.sources_keyless_warning_read), { KeylessDefaults.noteWarned(id); unread = unread - id }, glyph = HudGlyph.Check, tag = "source-keyless-read-$id")
    }
}

/** The host's agents as it reports them, read again when [refreshKey] changes, on [reload], and every two seconds while one is busy. Empty where there is no host. */
@Composable
private fun rememberCliStatuses(host: com.hereliesaz.geministrator.providers.cli.CliAgentHost?, refreshKey: Any? = null): Pair<List<com.hereliesaz.geministrator.providers.cli.CliAgentStatus>, () -> Unit> {
    var reload by remember { mutableStateOf(0) }
    val statuses by androidx.compose.runtime.produceState<List<com.hereliesaz.geministrator.providers.cli.CliAgentStatus>>(emptyList(), host, reload, refreshKey) {
        value = if (host == null) emptyList() else runCatching { host.statuses() }.getOrDefault(emptyList())
    }
    androidx.compose.runtime.LaunchedEffect(statuses.any { it.busy }, reload) {
        if (statuses.any { it.busy }) { kotlinx.coroutines.delay(2_000); reload++ }
    }
    return statuses to { reload++ }
}

/**
 * A Source's page: what it is, where it stands, and every way to hook into it that exists on this device (a free link, the subscription's own
 * command-line agent, a key), each with its own controls. Switching it off and removing it are here too.
 */
@Composable
private fun SourceDetail(entry: ProviderCatalogEntry, actions: SourcesActions, onBack: () -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val linked = entry.id in actions.linked
    val enabled = ProviderEnablement.isEnabled(entry.id)
    val failedWay = vendorIds(entry.id).firstOrNull { it in actions.failed }
    val failure = failedWay?.let { actions.failed[it] }
    val failureEntry = failedWay?.let(ProviderCatalog::entry) ?: entry
    val host = com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost.current
    val (statuses, reloadNow) = rememberCliStatuses(host)
    val webPlatform = WebSessionAccountsHost.accounts
    val routes = sourceRoutes(entry, actions.saveKey != null, actions.connectFree != null, statuses.associate { it.spec.id to it.spec.displayName }, canSignIn = webPlatform != null, canAccountSignIn = actions.accountSignIn?.offers(entry.id) == true)
    var editing by remember(entry.id) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PageHeader(entry.displayName, tag = "source-back", onBack = onBack)
        Text(entry.descriptionText(), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
        if (failure != null) Text(stringResource(failureLabelFor(failureEntry, failure)), style = hudCaps(10))
        if (failure == ErrorKind.RateLimited || failure == ErrorKind.Blocked) {
            if (failureEntry.keyOptional) Text(stringResource(Res.string.settings_sources_per_address), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 12.sp, lineHeight = 16.sp, color = HudDim))
        }
        failedWay?.let { actions.failedWait[it] }?.let { Text(waitText(it), style = hudCaps(10)) }
        failedWay?.let { actions.failedDetail[it] }?.let { Text(it, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 12.sp, lineHeight = 16.sp, color = HudDim)) }
        if (linked) SectionItem {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.mcp_elicit_on), style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk), modifier = Modifier.weight(1f))
                HudSwitch(enabled, { ProviderEnablement.set(entry.id, it) }, stringResource(Res.string.settings_sources_named_on, entry.displayName), tag = "source-switch-${entry.id}")
            }
        }
        HudCaption(stringResource(Res.string.settings_sources_ways_to_connect))
        if (routes.isEmpty()) Text(stringResource(Res.string.settings_sources_nothing_reaches), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
        routes.forEach { route ->
            // Each way in is one row that is its own button and says where it stands (OptionRow).
            SectionItem {
                when (route.kind) {
                    SourceRouteKind.Keyless -> OptionRow(
                        route.title, stringResource(if (linked) Res.string.option_connected else Res.string.option_connect),
                        if (linked) OptionState.On else OptionState.Off, "source-connect-${entry.id}",
                        if (linked) null else { { actions.connectFree?.invoke(entry.id) } }, route.say,
                    )
                    SourceRouteKind.AccountSignIn -> {
                        val signIn = actions.accountSignIn
                        val save = actions.saveKey
                        // A keyless link counts as linked too, so a Source that also answers without an account is never said to be signed in.
                        if (signIn != null && save != null) SourceAccountRow(entry, signIn, connected = linked && !entry.keyOptional, rejected = linked && failure == ErrorKind.KeyRejected, save = save)
                    }
                    SourceRouteKind.ApiKey -> {
                        val step = sourceSteps(entry, linked, failure, actions.saveKey != null, actions.connectFree != null)
                        val saved = linked && takesKey(entry)
                        val rejected = saved && failure == ErrorKind.KeyRejected
                        OptionRow(
                            route.title,
                            stringResource(if (rejected) Res.string.option_key_rejected else if (saved) Res.string.option_key_saved else Res.string.option_no_key),
                            if (rejected) OptionState.Failed else if (saved) OptionState.On else OptionState.Off,
                            "source-key-${entry.id}", { editing = !editing }, route.say,
                        )
                        if (SourceStep.AddCredit in step) HudAction(stringResource(Res.string.settings_sources_add_credit), { runCatching { uri.openUri(entry.apiKeyUrl) } }, glyph = HudGlyph.Arrow, tag = "source-credit-${entry.id}")
                        if (editing && actions.saveKey != null) KeyField(entry, actions.saveKey) { editing = false }
                    }
                    SourceRouteKind.LocalAgent -> statuses.firstOrNull { it.spec.id == route.agentId }?.let { status ->
                        if (host != null) CliAgentEntry(status, host, route.title, route.say) { reloadNow() }
                    }
                    SourceRouteKind.WebSession -> if (webPlatform != null) WebAccountRow(entry, route, webPlatform, actions, switch = false)
                    // The vendor's signed-in account is a way in on this page: its sign-in, its switch and its failure are here, not on a page of its own.
                    SourceRouteKind.WebAccountLink -> route.targetId?.let { target ->
                        ProviderCatalog.entry(target)?.let { member -> if (webPlatform != null) WebAccountRow(member, route, webPlatform, actions, switch = true) }
                    }
                    SourceRouteKind.KeylessMember -> route.targetId?.let { target ->
                        ProviderCatalog.entry(target)?.let { member ->
                            val on = target in actions.linked
                            var open by remember(target) { mutableStateOf(false) }
                            val failed = actions.failed[target]
                            OptionRow(
                                route.title,
                                failed?.let { stringResource(failureLabelFor(member, it)) }
                                    ?: stringResource(if (!on) Res.string.option_connect else if (ProviderEnablement.isEnabled(target)) Res.string.option_connected else Res.string.option_connected_off),
                                if (failed != null) OptionState.Failed else if (!on) OptionState.Off else if (ProviderEnablement.isEnabled(target)) OptionState.On else OptionState.Paused,
                                "source-connect-$target",
                                { if (on) open = !open else actions.connectFree?.invoke(target) }, route.say,
                            )
                            if (on && open) {
                                MemberSwitch(member)
                                ModelChoiceRows(target)
                                ConfirmAction(stringResource(Res.string.settings_sources_remove_this), stringResource(Res.string.confirm_remove_source, member.displayName), "source-disconnect-$target", glyph = HudGlyph.Close) { ProviderEnablement.set(target, true); ModelChoices.clear(target); actions.disconnect(target) }
                            }
                        }
                    }
                }
            }
        }
        // Once for the Source, whichever way in answers through its API. An agent's and a web account's stand in their own rows.
        if (linked && modelChoiceKind(entry.id) == ModelChoiceKind.Api) SectionItem { ModelChoiceRows(entry.id) }
        if (linked) ConfirmAction(
            stringResource(Res.string.settings_sources_remove_this), stringResource(Res.string.confirm_remove_source, entry.displayName),
            "source-disconnect-${entry.id}", glyph = HudGlyph.Close,
        ) {
            ProviderEnablement.set(entry.id, true)
            ModelChoices.clear(entry.id)
            // A web account's kept session goes with it.
            WebVendor.byProviderId(entry.id)?.let { vendor -> webPlatform?.signOut(vendor) }
            actions.disconnect(entry.id)
            onBack()
        }
    }
}

/**
 * A web account as one row that is its own button: tapped when signed out (or expired) it opens the site's own sign-in page (Aive never sees the
 * password) and connects the Source; tapped when signed in it opens its switch, sign in again and sign out. What went wrong is said in words.
 */
@Composable
private fun WebAccountRow(
    entry: ProviderCatalogEntry,
    route: SourceRoute,
    platform: WebSessionAccounts,
    actions: SourcesActions,
    switch: Boolean,
) {
    val vendor = WebVendor.byProviderId(entry.id) ?: return
    val linked = entry.id in actions.linked
    val scope = rememberLoggedScope()
    var working by remember(entry.id) { mutableStateOf(false) }
    var open by remember(entry.id) { mutableStateOf(false) }
    var said by remember(entry.id) { mutableStateOf<String?>(null) }
    var code by remember(entry.id) { mutableStateOf<String?>(null) }
    val keep = { attempt: suspend () -> WebSignInResult ->
        if (!working) {
            working = true
            said = null
            scope.launch {
                val result = runCatching { attempt() }.getOrElse { WebSignInResult(false, it.message?.let { raw -> if (isPlainReason(raw)) raw else null } ?: getString(Res.string.settings_sources_signin_window_failed)) }
                working = false
                code = null
                if (result.signedIn) {
                    actions.connectFree?.invoke(entry.id)
                    ProviderEnablement.set(entry.id, true)
                } else {
                    said = result.message
                }
            }
        }
    }
    val signIn: () -> Unit = { keep { platform.signIn(vendor) } }
    val fromBrowser: () -> Unit = { keep { platform.signInFromBrowser(vendor) { code = it } } }
    val failure = actions.failed[entry.id]
    val expired = linked && failure == ErrorKind.KeyRejected
    val enabled = ProviderEnablement.isEnabled(entry.id)
    val words = when {
        // A pairing code means the sign-in is coming from the keeper's own browser: there is no window to close.
        working && code == null && platform.signInEndsWhenClosed -> stringResource(Res.string.option_sign_in_then_close)
        working -> stringResource(Res.string.option_signing_in)
        expired -> stringResource(Res.string.option_session_expired)
        failure != null -> stringResource(failureLabelFor(entry, failure))
        !linked -> stringResource(Res.string.option_sign_in)
        else -> stringResource(if (enabled) Res.string.option_signed_in else Res.string.option_signed_in_off)
    }
    val mark = when {
        working -> OptionState.Working
        failure != null || said != null -> OptionState.Failed
        !linked -> OptionState.Off
        else -> if (enabled) OptionState.On else OptionState.Paused
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OptionRow(route.title, words, mark, "source-signin-${entry.id}", { if (linked && !expired) open = !open else signIn() }, route.say)
        said?.let { Text(it, style = hudCaps(10)) }
        code?.let { SelectionContainer { Text(stringResource(Res.string.settings_sources_pairing_code, it), style = hudCaps(10)) } }
        if (platform.takesBrowserSession && !working && (!linked || expired || open)) {
            HudAction(stringResource(Res.string.settings_sources_use_browser), fromBrowser, glyph = HudGlyph.Link, tag = "source-browser-${entry.id}")
        }
        // An expired session's row signs in, so its switch and sign out are drawn without being asked for.
        if (linked && (open || expired)) {
            if (switch) MemberSwitch(entry)
            ModelChoiceRows(entry.id)
            if (!expired) HudAction(stringResource(Res.string.settings_sources_sign_in_again), signIn, glyph = HudGlyph.Link, tag = "source-resignin-${entry.id}")
            ConfirmAction(stringResource(Res.string.settings_sources_sign_out), stringResource(Res.string.confirm_sign_out_source, vendor.displayName), "source-signout-${entry.id}", glyph = HudGlyph.Close) { platform.signOut(vendor); ModelChoices.clear(entry.id); actions.disconnect(entry.id) }
        }
    }
}

/** A field for the key (hidden as it is typed, never kept past the row). Save is drawn once there is something to save. */
@Composable
private fun KeyField(entry: ProviderCatalogEntry, save: (String, String) -> Boolean, onSaved: () -> Unit) {
    var text by remember(entry.id) { mutableStateOf("") }
    var couldNotSave by remember(entry.id) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val submit = {
        if (text.isNotBlank()) {
            if (save(entry.id, text.trim())) {
                text = ""
                onSaved()
            } else {
                couldNotSave = true
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        HudField(
            text, { text = it; couldNotSave = false }, entry.credentialLabelText(), entry.credentialLabelText(), hidden = true, onSend = submit,
            trailing = { if (text.isNotBlank()) HudIconButton(HudGlyph.Send, stringResource(Res.string.settings_sources_save_key), submit, tag = "source-key-save-${entry.id}") },
        )
        if (couldNotSave) Text(stringResource(Res.string.settings_sources_no_safe_place), style = hudCaps(10))
        if (entry.apiKeyUrl.startsWith("http")) HudAction(stringResource(Res.string.settings_sources_get_key), { runCatching { uri.openUri(entry.apiKeyUrl) } }, glyph = HudGlyph.Arrow, tag = "source-site-${entry.id}")
    }
}

/** The Sources a launch failed with, read from the exception's cause chain; empty when it was not a failure of every Source. */
internal fun Throwable.failedSources(): Map<String, ErrorKind> =
    generateSequence(this) { it.cause }.take(8)
        .filterIsInstance<com.hereliesaz.geministrator.workflow.AllProvidersFailedException>().firstOrNull()
        ?.failures?.associate { it.providerId to it.kind }.orEmpty()

/** What each Source said when the launch failed with it: [failureStatusDetail] of its raw reply. Empty when it was not a failure of every Source. */
internal fun Throwable.failedSourceDetails(): Map<String, String> =
    generateSequence(this) { it.cause }.take(8)
        .filterIsInstance<com.hereliesaz.geministrator.workflow.AllProvidersFailedException>().firstOrNull()
        ?.failures?.mapNotNull { f -> failureStatusDetail(f.raw)?.let { f.providerId to it } }?.toMap().orEmpty()

/** How long each Source asked to be left alone, by id, read from its failure text; empty when none did. */
internal fun Throwable.failedSourceWaits(): Map<String, Long> =
    generateSequence(this) { it.cause }.take(8)
        .filterIsInstance<com.hereliesaz.geministrator.workflow.AllProvidersFailedException>().firstOrNull()
        ?.failures?.mapNotNull { f -> com.hereliesaz.geministrator.workflow.ProviderFailover.retryAfterMillisIn(f.raw)?.let { f.providerId to it } }?.toMap().orEmpty()

/** Whether a launch failure is one the keeper mends under Sources: every Source failed, or a key was rejected or credit spent. */
internal fun launchFailureIsSourceProblem(failure: Throwable, raw: String?): Boolean =
    failure.failedSources().isNotEmpty() ||
        raw?.startsWith(com.hereliesaz.geministrator.workflow.ProviderFailover.ALL_FAILED_PREFIX) == true ||
        classifyError(raw) in setOf(ErrorKind.KeyRejected, ErrorKind.OutOfCredit, ErrorKind.RateLimited)

/** The on / off switch of one way in to a vendor (its signed-in account, its free link), drawn on the vendor's page. */
@Composable
private fun MemberSwitch(member: ProviderCatalogEntry) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.mcp_elicit_on), style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk), modifier = Modifier.weight(1f))
        HudSwitch(ProviderEnablement.isEnabled(member.id), { ProviderEnablement.set(member.id, it) }, stringResource(Res.string.settings_sources_named_on, member.displayName), tag = "source-switch-${member.id}")
    }
}

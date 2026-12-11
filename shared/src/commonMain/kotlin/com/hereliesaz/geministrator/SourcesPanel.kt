package com.hereliesaz.geministrator

import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hud_cd_source_down
import com.hereliesaz.geministrator.resources.hud_cd_source_up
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

/** What a failure said, in a few words for a Source's row. */
internal fun failureLabel(kind: ErrorKind): String = when (kind) {
    ErrorKind.OutOfCredit -> "Out of credit"
    ErrorKind.KeyRejected -> "Key rejected"
    ErrorKind.RateLimited -> "Rate limited"
    ErrorKind.Offline -> "Could not be reached"
    ErrorKind.TimedOut -> "Took too long"
    ErrorKind.ServerError -> "Having trouble"
    ErrorKind.NoAgent, ErrorKind.OutputTooLong, ErrorKind.InputTooLong, ErrorKind.BadRequest, ErrorKind.Other -> "Failed"
}

/** What a failure of [entry] says: an expired web session is a sign-in to redo, not a key to replace. */
internal fun failureLabelFor(entry: ProviderCatalogEntry, kind: ErrorKind): String =
    if (ProviderCatalog.isWebSession(entry.id) && kind == ErrorKind.KeyRejected) "Sign in again" else failureLabel(kind)

/** Whether the Source can take a key the keeper types (it has a label for one, and is not a CLI, local or browser Source). */
internal fun takesKey(entry: ProviderCatalogEntry): Boolean = entry.credentialLabel.isNotBlank()

/** The Sources in three groups: the ones that are on, the ones kept but switched off, and the ones not yet set up. */
internal enum class SourceTab(val title: String) { Enabled("Enabled"), Saved("Saved"), Available("Available") }

/** Which group a Source is in: linked and on is Enabled, linked and switched off is Saved (its key or link is kept), and the rest are Available. */
internal fun sourceTab(linked: Boolean, enabled: Boolean): SourceTab = when {
    linked && enabled -> SourceTab.Enabled
    linked -> SourceTab.Saved
    else -> SourceTab.Available
}

/** What a group says when it is empty, and where to go. */
private fun emptySourceTab(tab: SourceTab): String = when (tab) {
    SourceTab.Enabled -> "Nothing is switched on. Connect one under Available, or switch a saved one on."
    SourceTab.Saved -> "No Source is kept switched off. A Source you switch off, or one you removed with its key kept, waits here."
    SourceTab.Available -> "Every Source is set up."
}

/** One row per Source, in three tabs (Enabled, Saved, Available), failed ones first in each. */
@Composable
internal fun SourcesList(actions: SourcesActions, modifier: Modifier = Modifier) {
    val endpointsNow by com.hereliesaz.geministrator.providers.MyEndpoints.endpoints.collectAsState()
    // A tap on a Source opens its page: every way there is to hook into it.
    var detailId by remember { mutableStateOf<String?>(null) }
    // Command-line agents with no vendor Source are Sources of their own; read again whenever a page closes, since its controls change them.
    val cliRows = standaloneCliAgents(rememberCliStatuses(com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost.current, detailId).first)
    val cliOn = cliRows.filter { it.enabled }.map { it.spec.id }.toSet()
    val linkedAll = actions.linked + cliOn
    val cliIds = cliRows.map { it.spec.id }
    val entries = remember(actions.linked, actions.failed, endpointsNow, cliIds, cliOn) {
        orderedSources(ProviderCatalog.listed() + cliIds.mapNotNull(ProviderCatalog::entry), linkedAll, actions.failed.keys)
    }
    // Read in composition: switching a Source off moves it from Enabled to Saved at once. A command-line agent is on or off in its own page.
    val grouped = entries.groupBy { sourceTab(it.id in linkedAll, it.id in cliIds || ProviderEnablement.isEnabled(it.id)) }
    val detail = detailId?.let { id -> entries.firstOrNull { it.id == id } }
    if (detail != null) {
        SourceDetail(detail, actions, onBack = { detailId = null }, onOpen = { detailId = it }, modifier = modifier)
        return
    }
    var chosen by remember { mutableStateOf<SourceTab?>(null) }
    val shown = chosen ?: if (grouped[SourceTab.Enabled].orEmpty().isNotEmpty()) SourceTab.Enabled else SourceTab.Available
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (actions.listed) {
            val rows = grouped[shown].orEmpty()
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                SideTabRail(SourceTab.entries, shown, { it.title + " " + grouped[it].orEmpty().size }) { chosen = it }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (rows.isEmpty()) Text(emptySourceTab(shown), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
                    if (shown == SourceTab.Enabled) {
                        EnabledSourceRows(SourceOrder.ordered(rows) { it.id }, actions) { detailId = it }
                    } else {
                        rows.forEach { entry -> SourceRow(entry, actions) { detailId = entry.id } }
                    }
                    // Adding one of your own is making a new Source available.
                    if (shown == SourceTab.Available) MyEndpointsBlock(actions)
                }
            }
        }
        actions.spend?.let { SpendCapsRows(it) }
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
        HudCaption("Spend caps")
        Text(
            "A run stops when what it has cost reaches the cap. Sources that are free never count.",
            style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim),
        )
        HudField(run, { run = it }, "Per run, dollars (none)", "Cap per run in dollars")
        HudField(hour, { hour = it }, "Per hour, dollars (none)", "Cap per hour in dollars")
        // Offered only for numbers that are caps (or blanks that clear one), and only once something changed.
        if (changed && runCap.isSuccess && hourCap.isSuccess) {
            HudAction("Keep", {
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
        if (order.size > 1) Text("Tried in this order. Press and hold a Source, then drag it.", style = hudCaps(10))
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

/** One line of the list: the Source's name, what is wrong with it if anything, its switch when it is connected, and a way in to its page. */
@Composable
private fun SourceRow(entry: ProviderCatalogEntry, actions: SourcesActions, onOpen: () -> Unit) {
    val linked = entry.id in actions.linked
    val enabled = ProviderEnablement.isEnabled(entry.id)
    val failure = actions.failed[entry.id]
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "Open ${entry.displayName}", role = Role.Button) { onOpen() }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(entry.displayName, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
            // Said only when something went wrong: a connected Source's state is its switch, a missing one's is its page.
            if (failure != null) Text(failureLabelFor(entry, failure), style = hudCaps(10))
        }
        if (linked) HudSwitch(enabled, { ProviderEnablement.set(entry.id, it) }, "${entry.displayName} on", tag = "source-switch-${entry.id}")
        Text("›", style = TextStyle(fontFamily = hudSerif(), fontSize = 22.sp, color = HudDim), modifier = Modifier.padding(start = 10.dp))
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
    val failure = actions.failed[entry.id]
    val host = com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost.current
    val (statuses, reloadNow) = rememberCliStatuses(host)
    val webPlatform = WebSessionAccountsHost.accounts
    val routes = sourceRoutes(entry, actions.saveKey != null, actions.connectFree != null, statuses.associate { it.spec.id to it.spec.displayName }, canSignIn = webPlatform != null)
    var editing by remember(entry.id) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HudAction("Sources", onBack, tag = "source-back")
        Text(entry.displayName, style = TextStyle(fontFamily = hudSerif(), fontSize = 24.sp, color = HudInk))
        Text(entry.description, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
        if (failure != null) Text(failureLabelFor(entry, failure), style = hudCaps(10))
        if (linked) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("On", style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk), modifier = Modifier.weight(1f))
                HudSwitch(enabled, { ProviderEnablement.set(entry.id, it) }, "${entry.displayName} on", tag = "source-switch-${entry.id}")
            }
        }
        HudCaption("Ways to connect")
        if (routes.isEmpty()) Text("Nothing on this device can reach it yet.", style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
        routes.forEach { route ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(route.title, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk))
                Text(route.say, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
                when (route.kind) {
                    SourceRouteKind.Keyless -> if (!linked) HudAction("Connect", { actions.connectFree?.invoke(entry.id) }, glyph = HudGlyph.Link, tag = "source-connect-${entry.id}")
                    SourceRouteKind.ApiKey -> {
                        val step = sourceSteps(entry, linked, failure, actions.saveKey != null, actions.connectFree != null)
                        HudAction(if (linked && takesKey(entry)) "Replace key" else "Add a key", { editing = !editing }, glyph = HudGlyph.Link, tag = "source-key-${entry.id}")
                        if (SourceStep.AddCredit in step) HudAction("Add credit", { runCatching { uri.openUri(entry.apiKeyUrl) } }, glyph = HudGlyph.Arrow, tag = "source-credit-${entry.id}")
                        if (editing && actions.saveKey != null) KeyField(entry, actions.saveKey) { editing = false }
                    }
                    SourceRouteKind.LocalAgent -> statuses.firstOrNull { it.spec.id == route.agentId }?.let { status ->
                        if (host != null) CliAgentEntry(status, host) { reloadNow() }
                    }
                    SourceRouteKind.WebSession -> if (webPlatform != null) WebSignInControls(entry, linked, webPlatform, actions)
                    SourceRouteKind.WebAccountLink -> route.targetId?.let { target ->
                        HudAction("Open ${route.title}", { onOpen(target) }, glyph = HudGlyph.Arrow, tag = "source-open-$target")
                    }
                }
            }
        }
        if (linked) HudAction("Remove this Source", {
            ProviderEnablement.set(entry.id, true)
            // A web account's kept session goes with it.
            WebVendor.byProviderId(entry.id)?.let { vendor -> webPlatform?.signOut(vendor) }
            actions.disconnect(entry.id)
            onBack()
        }, glyph = HudGlyph.Close, tag = "source-disconnect-${entry.id}")
    }
}

/**
 * The sign-in controls of a web account: a window on the site's own sign-in page (Aive never sees the password), then the Source is connected.
 * A signed-in account can sign in again (a session that expired) or sign out (forgets the kept session). What went wrong is said in words.
 */
@Composable
private fun WebSignInControls(
    entry: ProviderCatalogEntry,
    linked: Boolean,
    platform: WebSessionAccounts,
    actions: SourcesActions,
) {
    val vendor = WebVendor.byProviderId(entry.id) ?: return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var working by remember(entry.id) { mutableStateOf(false) }
    var said by remember(entry.id) { mutableStateOf<String?>(null) }
    val signIn = {
        if (!working) {
            working = true
            said = null
            scope.launch {
                val result = runCatching { platform.signIn(vendor) }.getOrElse { WebSignInResult(false, it.message ?: "The sign-in window could not open.") }
                working = false
                if (result.signedIn) {
                    actions.connectFree?.invoke(entry.id)
                    ProviderEnablement.set(entry.id, true)
                } else {
                    said = result.message
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HudAction(
            if (working) "Waiting for the sign-in window" else if (linked) "Sign in again" else "Sign in to ${vendor.displayName}",
            signIn, glyph = HudGlyph.Link, tag = "source-signin-${entry.id}",
        )
        if (linked) HudAction("Sign out", { platform.signOut(vendor); actions.disconnect(entry.id) }, glyph = HudGlyph.Close, tag = "source-signout-${entry.id}")
        said?.let { Text(it, style = hudCaps(10)) }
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
            text, { text = it; couldNotSave = false }, entry.credentialLabel, entry.credentialLabel, hidden = true, onSend = submit,
            trailing = { if (text.isNotBlank()) HudIconButton(HudGlyph.Send, "Save key", submit, tag = "source-key-save-${entry.id}") },
        )
        if (couldNotSave) Text("This computer has no safe place to keep a key, so it was not saved.", style = hudCaps(10))
        if (entry.apiKeyUrl.startsWith("http")) HudAction("Get a key", { runCatching { uri.openUri(entry.apiKeyUrl) } }, glyph = HudGlyph.Arrow, tag = "source-site-${entry.id}")
    }
}

/** The Sources a launch failed with, read from the exception's cause chain; empty when it was not a failure of every Source. */
internal fun Throwable.failedSources(): Map<String, ErrorKind> =
    generateSequence(this) { it.cause }.take(8)
        .filterIsInstance<com.hereliesaz.geministrator.workflow.AllProvidersFailedException>().firstOrNull()
        ?.failures?.associate { it.providerId to it.kind }.orEmpty()

/** Whether a launch failure is one the keeper mends under Sources: every Source failed, or a key was rejected or credit spent. */
internal fun launchFailureIsSourceProblem(failure: Throwable, raw: String?): Boolean =
    failure.failedSources().isNotEmpty() ||
        raw?.startsWith(com.hereliesaz.geministrator.workflow.ProviderFailover.ALL_FAILED_PREFIX) == true ||
        classifyError(raw) in setOf(ErrorKind.KeyRejected, ErrorKind.OutOfCredit, ErrorKind.RateLimited)

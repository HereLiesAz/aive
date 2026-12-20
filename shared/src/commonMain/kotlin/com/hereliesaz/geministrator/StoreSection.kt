package com.hereliesaz.geministrator

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.azphalt.AzphaltPackageImportRequest
import com.hereliesaz.geministrator.azphalt.AzphaltPackageSummary
import com.hereliesaz.geministrator.azphalt.AzphaltPreparedModelInstall
import com.hereliesaz.geministrator.azphalt.AzphaltPreparedInstall
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.azphalt.isTextAssetPackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.common_remove
import com.hereliesaz.geministrator.resources.common_yes
import com.hereliesaz.geministrator.resources.hive_stop_run
import com.hereliesaz.geministrator.resources.lineage_cancel_continue
import com.hereliesaz.geministrator.resources.mcp_add
import com.hereliesaz.geministrator.resources.queen_takeover_decline
import com.hereliesaz.geministrator.resources.settings_store_accept_publisher
import com.hereliesaz.geministrator.resources.settings_store_add_anyway
import com.hereliesaz.geministrator.resources.settings_store_added_needs_key
import com.hereliesaz.geministrator.resources.settings_store_added_no_key
import com.hereliesaz.geministrator.resources.settings_store_address_https
import com.hereliesaz.geministrator.resources.settings_store_adds_fragments
import com.hereliesaz.geministrator.resources.settings_store_adds_hives
import com.hereliesaz.geministrator.resources.settings_store_adds_roles
import com.hereliesaz.geministrator.resources.settings_store_also_asks_for
import com.hereliesaz.geministrator.resources.settings_store_answers_as
import com.hereliesaz.geministrator.resources.settings_store_are_you_sure
import com.hereliesaz.geministrator.resources.settings_store_brings_files
import com.hereliesaz.geministrator.resources.settings_store_brings_files_size
import com.hereliesaz.geministrator.resources.settings_store_could_not_remove
import com.hereliesaz.geministrator.resources.settings_store_could_not_run
import com.hereliesaz.geministrator.resources.settings_store_from_file
import com.hereliesaz.geministrator.resources.settings_store_hives_deleted
import com.hereliesaz.geministrator.resources.settings_store_install
import com.hereliesaz.geministrator.resources.settings_store_install_anyway
import com.hereliesaz.geministrator.resources.settings_store_installed
import com.hereliesaz.geministrator.resources.settings_store_installed_package
import com.hereliesaz.geministrator.resources.settings_store_installing_lets_use
import com.hereliesaz.geministrator.resources.settings_store_it_adds
import com.hereliesaz.geministrator.resources.settings_store_keep_it
import com.hereliesaz.geministrator.resources.settings_store_language_model
import com.hereliesaz.geministrator.resources.settings_store_language_model_address
import com.hereliesaz.geministrator.resources.settings_store_listing_not_prepared
import com.hereliesaz.geministrator.resources.settings_store_listing_not_removed
import com.hereliesaz.geministrator.resources.settings_store_data_package
import com.hereliesaz.geministrator.resources.settings_store_model
import com.hereliesaz.geministrator.resources.settings_store_needs_first
import com.hereliesaz.geministrator.resources.settings_store_not_a_package
import com.hereliesaz.geministrator.resources.settings_store_not_added
import com.hereliesaz.geministrator.resources.settings_store_not_installed
import com.hereliesaz.geministrator.resources.settings_store_not_signed
import com.hereliesaz.geministrator.resources.settings_store_nothing_found
import com.hereliesaz.geministrator.resources.settings_store_search_failed
import com.hereliesaz.geministrator.resources.settings_store_package_unreadable
import com.hereliesaz.geministrator.resources.settings_store_prompts_go_to
import com.hereliesaz.geministrator.resources.settings_store_publisher_changed_add
import com.hereliesaz.geministrator.resources.settings_store_publisher_changed_install
import com.hereliesaz.geministrator.resources.settings_store_remove_it
import com.hereliesaz.geministrator.resources.settings_store_remove_named
import com.hereliesaz.geministrator.resources.settings_store_remove_named_hives
import com.hereliesaz.geministrator.resources.settings_store_removed
import com.hereliesaz.geministrator.resources.settings_store_removed_hives
import com.hereliesaz.geministrator.resources.settings_store_run_on_phone
import com.hereliesaz.geministrator.resources.settings_store_running
import com.hereliesaz.geministrator.resources.settings_store_running_now
import com.hereliesaz.geministrator.resources.settings_store_search
import com.hereliesaz.geministrator.resources.settings_store_search_for
import com.hereliesaz.geministrator.resources.settings_store_signed_trusted
import com.hereliesaz.geministrator.resources.settings_store_signed_untrusted
import com.hereliesaz.geministrator.resources.settings_store_stopped
import com.hereliesaz.geministrator.resources.settings_store_terms
import com.hereliesaz.geministrator.resources.settings_store_the_address_you_give
import com.hereliesaz.geministrator.resources.settings_store_working
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The Azphalt store, as a section of Settings: workflow and role packages a keeper can search, read the terms of and install. Nothing is
 * installed on a tap of the package: it is *prepared* (downloaded, verified, read) and the keeper reads who signed it, what it asks the
 * host for and what it needs first, and only then installs. A package that is not from a trusted publisher, or whose publisher changed,
 * needs a second, plainly worded tap. A package file the platform hands over (opened with the app) is prepared as soon as the section opens.
 */
internal class StoreActions(
    val service: AzphaltStoreService,
    val now: () -> Long = ::currentEpochMillis,
    /** A package file the platform handed over, to prepare as the section opens; null when none waits. */
    val pendingImport: AzphaltPackageImportRequest? = null,
    /** Told the id of an import once it has been taken up, so the platform does not hand it over again. */
    val importHandled: (Long) -> Unit = {},
)

/** The host permissions the keeper approves by installing: what the package asks for that this app can grant. */
internal fun approvedPermissions(prepared: AzphaltPreparedInstall): Set<String> =
    prepared.plan.requestedHostPermissions - prepared.plan.unsupportedHostPermissions

@Composable
internal fun StoreSection(store: StoreActions, sources: SourcesActions? = null) {
    var query by remember { mutableStateOf("") }
    var prepared by remember { mutableStateOf<AzphaltPreparedInstall?>(null) }
    var preparedModel by remember { mutableStateOf<AzphaltPreparedModelInstall?>(null) }
    var preparedText by remember { mutableStateOf<AzphaltStoreService.PreparedTextAsset?>(null) }
    var preparedLlm by remember { mutableStateOf<com.hereliesaz.geministrator.azphalt.AzphaltPreparedLlmInstall?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberLoggedScope()
    val installed by produceState<List<Pair<String, String>>>(emptyList(), reload) {
        value = runCatching { store.service.installed().map { it.packageId to it.version } }.getOrDefault(emptyList())
    }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    // A listing the keeper tapped while installed: asked "Are you sure?" before it is removed.
    var confirmListing by remember { mutableStateOf<AzphaltPackageSummary?>(null) }
    // Where this device can run a GGUF model (docs/Local-GGUF.md), the installed packages that hold one and what each run is doing.
    val runner = com.hereliesaz.geministrator.providers.gguf.LocalModelRunnerHost.runner
    val noRuns = remember { kotlinx.coroutines.flow.MutableStateFlow<Map<String, com.hereliesaz.geministrator.providers.gguf.GgufRunState>>(emptyMap()) }
    val runStates by (runner?.states ?: noRuns).collectAsState()
    val modelPackages by produceState<List<com.hereliesaz.geministrator.azphalt.InstalledAzphaltModelPackage>>(emptyList(), reload) {
        value = if (runner == null) emptyList() else runCatching { store.service.installedModels() }.getOrDefault(emptyList())
    }
    val installedLlms by produceState<List<com.hereliesaz.geministrator.azphalt.InstalledStoreLlm>>(emptyList(), reload) { value = store.service.installedLlms() }
    val installedTexts by produceState<Set<String>>(emptySet(), reload) {
        value = runCatching { store.service.installedTextAssets().map { it.first }.toSet() }.getOrDefault(emptySet())
    }
    val installedModels by produceState<List<Pair<String, String>>>(emptyList(), reload) {
        value = runCatching { store.service.installedModels().map { it.packageId to it.version } }.getOrDefault(emptyList())
    }
    // Why the last search failed, or null: a search that could not be made is said so, not read as "Nothing found."
    var searchFailure by remember(query) { mutableStateOf<String?>(null) }
    val results by produceState<List<AzphaltPackageSummary>?>(null, query) {
        delay(if (query.isEmpty()) 0 else 300)
        searchFailure = null
        value = try {
            // Workflow and role packages, models (an `asset` of the model domain) and language models the app can call directly (kind llm).
            store.service.search(query.trim()).packages.filter { it.kind == "workflow" || it.kind == "role" || it.kind == "llm" || (it.kind == "asset" && "model" in it.mediaDomains) || it.isTextAssetPackage() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            searchFailure = plainFailureLineOutsideComposition(failure.message)
            emptyList()
        }
    }
    // A package file handed to the app: read, verified and set before the keeper to approve, like any other.
    LaunchedEffect(store.pendingImport?.requestId) {
        val request = store.pendingImport ?: return@LaunchedEffect
        busy = true
        prepared = try {
            store.service.prepareLocalInstall(request.bytes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            said = getString(Res.string.settings_store_package_unreadable, failure.message?.let { plainFailureLineOutsideComposition(it) } ?: getString(Res.string.settings_store_not_a_package))
            null
        }
        busy = false
        store.importHandled(request.requestId)
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // What a tap did is said first: under a long list (a sheet that scrolls as a whole does not cap it) it would sit out of sight, and a
        // tap that failed or is still working would look like a tap that did nothing.
        StoreStatus(busy, said)
        val ready = prepared
        val readyModel = preparedModel
        val readyText = preparedText
        val readyLlm = preparedLlm
        if (readyLlm != null) PreparedLlm(readyLlm, busy, onCancel = { preparedLlm = null }) { inputs, untrusted, publisherChanged ->
            scope.launch {
                busy = true
                said = try {
                    val done = store.service.installLlm(readyLlm, store.now(), inputs, allowUntrustedSigner = untrusted, allowPublisherChange = publisherChanged)
                    preparedLlm = null
                    reload++
                    if (done.keyOptional) getString(Res.string.settings_store_added_no_key, done.name) else getString(Res.string.settings_store_added_needs_key, done.name)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    getString(Res.string.settings_store_not_added, plainFailureLineOutsideComposition(failure.message))
                }
                busy = false
            }
        } else if (readyText != null) PreparedTextAsset(readyText, busy, onCancel = { preparedText = null }) { untrusted, publisherChanged ->
            scope.launch {
                busy = true
                said = try {
                    val id = store.service.installTextAsset(readyText, allowUntrusted = untrusted, allowPublisherChange = publisherChanged)
                    preparedText = null
                    reload++
                    getString(Res.string.settings_store_installed_package, id, readyText.version)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    getString(Res.string.settings_store_not_installed, plainFailureLineOutsideComposition(failure.message))
                }
                busy = false
            }
        } else if (readyModel != null) PreparedModel(readyModel, busy, onCancel = { preparedModel = null }) { untrusted, publisherChanged ->
            scope.launch {
                busy = true
                said = try {
                    val done = store.service.installModel(readyModel, store.now(), allowUntrustedSigner = untrusted, allowPublisherChange = publisherChanged)
                    preparedModel = null
                    reload++
                    getString(Res.string.settings_store_installed_package, done.packageId, done.version)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    getString(Res.string.settings_store_not_installed, plainFailureLineOutsideComposition(failure.message))
                }
                busy = false
            }
        } else if (ready != null) PreparedInstall(ready, busy, onCancel = { prepared = null }, onInstall = { untrusted, publisherChanged ->
            scope.launch {
                busy = true
                said = try {
                    val done = store.service.install(ready, approvedPermissions(ready), store.now(), allowUntrustedSigner = untrusted, allowPublisherChange = publisherChanged)
                    prepared = null
                    reload++
                    getString(Res.string.settings_store_installed_package, done.packageId, done.version)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    getString(Res.string.settings_store_not_installed, plainFailureLineOutsideComposition(failure.message))
                }
                busy = false
            }
        }) else {
            val asked = confirmListing
            if (asked != null) {
                Text(stringResource(Res.string.settings_store_are_you_sure), style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                Text(
                    if (asked.kind == "workflow" || asked.kind == "role") stringResource(Res.string.settings_store_remove_named_hives, asked.name)
                    else stringResource(Res.string.settings_store_remove_named, asked.name),
                    style = storeDim,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HudAction(stringResource(Res.string.common_yes), {
                        confirmListing = null
                        scope.launch {
                            busy = true; said = null
                            try {
                            // A tap on what is installed takes it away, by the same paths as Remove below.
                            said = when (asked.kind) {
                                "llm" -> { store.service.removeLlm(asked.id); getString(Res.string.settings_store_removed, asked.name) }
                                "asset" -> if (asked.isTextAssetPackage()) {
                                    store.service.removeTextAsset(asked.id); getString(Res.string.settings_store_removed, asked.name)
                                } else {
                                    (runStates[asked.id] as? com.hereliesaz.geministrator.providers.gguf.GgufRunState.Running)?.let { running ->
                                        runner?.stop(asked.id)
                                        sources?.let { it.disconnect(running.endpoint.providerId) }
                                    }
                                    store.service.removeModel(asked.id); getString(Res.string.settings_store_removed, asked.name)
                                }
                                else -> { val hives = store.service.uninstall(asked.id); getPluralString(Res.plurals.settings_store_removed_hives, hives, asked.name, hives) }
                            }
                            reload++
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                said = getString(Res.string.settings_store_listing_not_removed, asked.name, plainFailureLineOutsideComposition(failure.message))
                            }
                            busy = false
                        }
                    }, glyph = HudGlyph.Check, tag = "store-listing-remove-yes")
                    HudAction(stringResource(Res.string.queen_takeover_decline), { confirmListing = null }, tag = "store-listing-remove-no")
                }
            } else {
            HudField(query, { query = it }, stringResource(Res.string.settings_store_search), stringResource(Res.string.settings_store_search))
            Column(Modifier.listScroll(260.dp)) {
                for (pkg in results.orEmpty()) {
                    val isInstalled = if (pkg.isTextAssetPackage()) pkg.id in installedTexts else storeListingInstalled(pkg.kind, pkg.id, installed.map { it.first }.toSet(), installedModels.map { it.first }.toSet(), installedLlms.map { it.packageId }.toSet())
                    val installedLabel = stringResource(Res.string.settings_store_installed)
                    Column(
                        Modifier.fillMaxWidth().clickable(enabled = !busy, role = Role.Button) {
                            scope.launch {
                                busy = true; said = null
                                try {
                                    if (storeTap(isInstalled) == StoreTap.ConfirmRemove) {
                                        confirmListing = pkg
                                    } else if (pkg.kind == "llm") preparedLlm = store.service.prepareLlmInstall(pkg.id, pkg.latest)
                                    else if (pkg.isTextAssetPackage()) preparedText = store.service.prepareTextAssetInstall(pkg.id, pkg.latest)
                                    else if (pkg.kind == "asset") preparedModel = store.service.prepareModelInstall(pkg.id, pkg.latest)
                                    else prepared = store.service.prepareInstall(pkg.id, pkg.latest)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    said = getString(
                                        if (isInstalled) Res.string.settings_store_listing_not_removed else Res.string.settings_store_listing_not_prepared,
                                        pkg.name, plainFailureLineOutsideComposition(failure.message),
                                    )
                                }
                                busy = false
                            }
                        }.padding(vertical = 7.dp),
                    ) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(pkg.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (isInstalled) Text("✓", style = TextStyle(fontSize = 18.sp, color = HudInk), modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = installedLabel }.testTag("store-installed-${pkg.id}"))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(pkg.kind.uppercase(), style = hudCaps(9), maxLines = 1)
                            // The publisher is a link: it searches the store for what that publisher offers.
                            pkg.author?.let { who ->
                                Text("  ·  ", style = hudCaps(9))
                                Text(who.uppercase(), style = hudCaps(9, HudInk).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.heightIn(min = 48.dp).clickable(onClickLabel = stringResource(Res.string.settings_store_search_for, who), role = Role.Button) { query = who })
                            }
                            pkg.priceStatus.takeIf { it != "free" }?.let { Text("  ·  " + it.uppercase(), style = hudCaps(9), maxLines = 1) }
                        }
                        pkg.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = storeDim, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
                if (results != null && results.orEmpty().isEmpty()) {
                    val why = searchFailure
                    Text(if (why == null) stringResource(Res.string.settings_store_nothing_found) else stringResource(Res.string.settings_store_search_failed, why), style = storeDim)
                }
            }
            }
            if (installed.isNotEmpty() || installedModels.isNotEmpty() || installedLlms.isNotEmpty()) {
                HudCaption(stringResource(Res.string.settings_store_installed))
                installed.forEach { (id, version) ->
                    Column(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("$id $version", style = storeDim, modifier = Modifier.weight(1f))
                            if (confirmRemove != id) HudAction(stringResource(Res.string.common_remove), { confirmRemove = id }, tag = "store-remove-package-$id")
                        }
                        if (confirmRemove == id) {
                            Text(stringResource(Res.string.settings_store_hives_deleted), style = storeDim)
                            Row {
                                HudAction(stringResource(Res.string.settings_store_remove_it), {
                                    scope.launch {
                                        said = try {
                                            val hives = store.service.uninstall(id)
                                            getPluralString(Res.plurals.settings_store_removed_hives, hives, id, hives)
                                        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { getString(Res.string.settings_store_could_not_remove, plainFailureLineOutsideComposition(failure.message)) }
                                        confirmRemove = null
                                        reload++
                                    }
                                }, tag = "store-remove-package-confirm-$id")
                                HudAction(stringResource(Res.string.settings_store_keep_it), { confirmRemove = null }, tag = "store-remove-package-keep-$id")
                            }
                        }
                    }
                }
                installedLlms.forEach { llm ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("${llm.name} ${llm.version}", style = storeDim, modifier = Modifier.weight(1f))
                        HudAction(stringResource(Res.string.common_remove), { store.service.removeLlm(llm.packageId); reload++ }, tag = "store-remove-llm-${llm.packageId}")
                    }
                }
                installedModels.forEach { (id, version) ->
                    Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("$id $version", style = storeDim, modifier = Modifier.weight(1f))
                        HudAction(stringResource(Res.string.common_remove), {
                            scope.launch {
                                // A model that is running is stopped first, and its endpoint goes with it.
                                (runStates[id] as? com.hereliesaz.geministrator.providers.gguf.GgufRunState.Running)?.let { running ->
                                    runner?.stop(id)
                                    sources?.let { it.disconnect(running.endpoint.providerId) }
                                }
                                said = try { store.service.removeModel(id); reload++; getString(Res.string.settings_store_removed, id) } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { getString(Res.string.settings_store_could_not_remove, plainFailureLineOutsideComposition(failure.message)) }
                            }
                        }, tag = "store-remove-$id")
                    }
                    // A GGUF model can be run on this phone: llama.cpp in the hidden Linux runtime, answering as a free endpoint of your own.
                    val gguf = modelPackages.firstOrNull { it.packageId == id }?.let { runner?.runnable(it) }
                    if (runner != null && gguf != null) when (val state = runStates[id]) {
                        is com.hereliesaz.geministrator.providers.gguf.GgufRunState.Working -> Text(state.stage.uppercase(), style = hudCaps(9))
                        is com.hereliesaz.geministrator.providers.gguf.GgufRunState.Running -> {
                            Text(stringResource(Res.string.settings_store_running) + "  ·  " + stringResource(Res.string.settings_store_answers_as, state.endpoint.name), style = hudCaps(9))
                            HudAction(stringResource(Res.string.hive_stop_run), {
                                scope.launch {
                                    runner.stop(id)
                                    sources?.let { it.disconnect(state.endpoint.providerId) }
                                    said = getString(Res.string.settings_store_stopped, gguf.name)
                                }
                            }, tag = "store-gguf-stop-$id")
                        }
                        else -> {
                            (state as? com.hereliesaz.geministrator.providers.gguf.GgufRunState.Failed)?.let { Text(plainFailureLine(it.reason), style = storeDim) }
                            val blocked = runner.unavailableReason()
                            if (blocked != null) Text(blocked, style = storeDim) else HudAction(stringResource(Res.string.settings_store_run_on_phone), {
                                scope.launch {
                                    said = try {
                                        val started = runner.start(gguf)
                                        // The server's key is this run's own; the Source is linked with it, and switched on.
                                        sources?.saveKey?.invoke(started.endpoint.providerId, started.apiKey)
                                        ProviderEnablement.set(started.endpoint.providerId, true)
                                        getString(Res.string.settings_store_running_now, gguf.name)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        getString(Res.string.settings_store_could_not_run, gguf.name, plainFailureLineOutsideComposition(failure.message))
                                    }
                                }
                            }, glyph = HudGlyph.Check, tag = "store-gguf-run-$id")
                        }
                    }
                    }
                }
            }
        }
    }
}

/** Whether a store listing of [kind] and [id] is installed, given the ids installed as workflows or roles, as models and as language models. */
internal fun storeListingInstalled(kind: String, id: String, workflows: Set<String>, models: Set<String>, llms: Set<String>): Boolean = when (kind) {
    "llm" -> id in llms
    "asset" -> id in models
    else -> id in workflows
}

/** What a tap on a listing leads to: an installed one is asked about first, an uninstalled one is prepared for review. */
internal enum class StoreTap { ConfirmRemove, Prepare }

internal fun storeTap(installed: Boolean): StoreTap = if (installed) StoreTap.ConfirmRemove else StoreTap.Prepare

/** The store's one line of news: working, or what the last tap came to. Kept above the list so it is never scrolled out of sight. */
@Composable
internal fun StoreStatus(busy: Boolean, said: String?) {
    if (busy) Text(stringResource(Res.string.settings_store_working), style = hudCaps(9))
    said?.let { Text(it, style = storeDim) }
}

private val storeDim: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)

/** What a prepared package says, and the verbs that install it or let it go. */
@Composable
private fun PreparedInstall(prepared: AzphaltPreparedInstall, busy: Boolean, onCancel: () -> Unit, onInstall: (untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit) {
    val plan = prepared.plan
    Row(verticalAlignment = Alignment.CenterVertically) { BackFromHere(onCancel); HudBackButton(onCancel, tag = "store-back"); Text("${plan.name} ${plan.version}", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk)) }
    Text(plan.packageKind.uppercase() + if (prepared.localImport) "  ·  " + stringResource(Res.string.settings_store_from_file) else "", style = hudCaps(9))
    Text(
        when {
            !plan.signed -> stringResource(Res.string.settings_store_not_signed, plan.trustReason)
            plan.trusted -> stringResource(Res.string.settings_store_signed_trusted)
            else -> stringResource(Res.string.settings_store_signed_untrusted, plan.trustReason)
        },
        style = storeDim,
    )
    if (plan.publisherChanged) Text(stringResource(Res.string.settings_store_publisher_changed_install), style = storeDim)
    val contents = listOfNotNull(
        plan.definitions.size.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.settings_store_adds_hives, it, it) },
        plan.roles.size.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.settings_store_adds_roles, it, it) },
        plan.fragments.size.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.settings_store_adds_fragments, it, it) },
    )
    if (contents.isNotEmpty()) Text(stringResource(Res.string.settings_store_it_adds, contents.joinToString(", ")), style = storeDim)
    val asks = approvedPermissions(prepared)
    if (asks.isNotEmpty()) Text(stringResource(Res.string.settings_store_installing_lets_use, asks.sorted().joinToString(", ")), style = storeDim)
    if (plan.unsupportedHostPermissions.isNotEmpty()) Text(stringResource(Res.string.settings_store_also_asks_for, plan.unsupportedHostPermissions.sorted().joinToString(", ")), style = storeDim)
    prepared.blockingDependencies.forEach { Text(stringResource(Res.string.settings_store_needs_first, it.dependency.id, it.status.name.lowercase()), style = storeDim) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val blocked = prepared.blockingDependencies.isNotEmpty() || busy
        val install = when {
            !plan.trusted -> stringResource(Res.string.settings_store_install_anyway) to { onInstall(true, plan.publisherChanged) }
            plan.publisherChanged -> stringResource(Res.string.settings_store_accept_publisher) to { onInstall(false, true) }
            else -> stringResource(Res.string.settings_store_install) to { onInstall(false, false) }
        }
        if (!blocked) HudAction(install.first, install.second, glyph = HudGlyph.Check, tag = "store-install")
        HudAction(stringResource(Res.string.lineage_cancel_continue), onCancel, tag = "store-cancel")
    }
}

/** A model package prepared: who signed it, what it brings and how big, and the verbs that install it or let it go. */
@Composable
private fun PreparedModel(prepared: AzphaltPreparedModelInstall, busy: Boolean, onCancel: () -> Unit, onInstall: (untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit) {
    val trust = prepared.verification
    Row(verticalAlignment = Alignment.CenterVertically) { BackFromHere(onCancel); HudBackButton(onCancel, tag = "store-back"); Text("${prepared.detail.name} ${prepared.version}", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk)) }
    Text(stringResource(Res.string.settings_store_model) + if (prepared.localImport) "  ·  " + stringResource(Res.string.settings_store_from_file) else "", style = hudCaps(9))
    Text(
        when {
            !trust.packageContents.signed -> stringResource(Res.string.settings_store_not_signed, trust.trustReason)
            trust.trusted -> stringResource(Res.string.settings_store_signed_trusted)
            else -> stringResource(Res.string.settings_store_signed_untrusted, trust.trustReason)
        },
        style = storeDim,
    )
    if (trust.publisherChanged) Text(stringResource(Res.string.settings_store_publisher_changed_install), style = storeDim)
    val size = prepared.assets.sumOf { it.byteSize ?: 0L }
    Text(
        if (size > 0) pluralStringResource(Res.plurals.settings_store_brings_files_size, prepared.assets.size, prepared.assets.size, size / 1_000_000)
        else pluralStringResource(Res.plurals.settings_store_brings_files, prepared.assets.size, prepared.assets.size),
        style = storeDim,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val install = when {
            !trust.trusted -> stringResource(Res.string.settings_store_install_anyway) to { onInstall(true, trust.publisherChanged) }
            trust.publisherChanged -> stringResource(Res.string.settings_store_accept_publisher) to { onInstall(false, true) }
            else -> stringResource(Res.string.settings_store_install) to { onInstall(false, false) }
        }
        if (!busy) HudAction(install.first, install.second, glyph = HudGlyph.Check, tag = "store-install-model")
        HudAction(stringResource(Res.string.lineage_cancel_continue), onCancel, tag = "store-cancel")
    }
}

/** A text data package prepared: who signed it, and the verbs that add it or let it go. Nothing is stored until the Keeper chooses. */
@Composable
private fun PreparedTextAsset(prepared: AzphaltStoreService.PreparedTextAsset, busy: Boolean, onCancel: () -> Unit, onInstall: (untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit) {
    val trust = prepared.verification
    Text("${prepared.detail.name} ${prepared.version}", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
    Text(stringResource(Res.string.settings_store_data_package), style = hudCaps(9))
    Text(
        when {
            !trust.packageContents.signed -> stringResource(Res.string.settings_store_not_signed, trust.trustReason)
            trust.trusted -> stringResource(Res.string.settings_store_signed_trusted)
            else -> stringResource(Res.string.settings_store_signed_untrusted, trust.trustReason)
        },
        style = storeDim,
    )
    if (trust.publisherChanged) Text(stringResource(Res.string.settings_store_publisher_changed_install), style = storeDim)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val install = when {
            !trust.trusted -> stringResource(Res.string.settings_store_install_anyway) to { onInstall(true, trust.publisherChanged) }
            trust.publisherChanged -> stringResource(Res.string.settings_store_accept_publisher) to { onInstall(false, true) }
            else -> stringResource(Res.string.settings_store_install) to { onInstall(false, false) }
        }
        if (!busy) HudAction(install.first, install.second, glyph = HudGlyph.Check, tag = "store-install-data")
        HudAction(stringResource(Res.string.lineage_cancel_continue), onCancel, tag = "store-cancel")
    }
}

/** A language model package prepared: who runs it and what they do with prompts, who signed it, and the verbs that add it or let it go. */
@Composable
private fun PreparedLlm(
    prepared: com.hereliesaz.geministrator.azphalt.AzphaltPreparedLlmInstall, busy: Boolean, onCancel: () -> Unit,
    onInstall: (inputs: Map<String, String>, untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit,
) {
    val trust = prepared.verification
    val handling = prepared.llm.dataHandling
    var address by remember { mutableStateOf("") }
    val addressInput = prepared.endpointUrlInput
    Row(verticalAlignment = Alignment.CenterVertically) { BackFromHere(onCancel); HudBackButton(onCancel, tag = "store-back"); Text("${prepared.detail.name} ${prepared.version}", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk)) }
    Text(stringResource(Res.string.settings_store_language_model), style = hudCaps(9))
    Text(
        when {
            !trust.packageContents.signed -> stringResource(Res.string.settings_store_not_signed, trust.trustReason)
            trust.trusted -> stringResource(Res.string.settings_store_signed_trusted)
            else -> stringResource(Res.string.settings_store_signed_untrusted, trust.trustReason)
        },
        style = storeDim,
    )
    if (trust.publisherChanged) Text(stringResource(Res.string.settings_store_publisher_changed_add), style = storeDim)
    Text(stringResource(Res.string.settings_store_prompts_go_to, addressInput?.let { stringResource(Res.string.settings_store_the_address_you_give) } ?: prepared.endpoint.baseUrl.orEmpty()), style = storeDim)
    handling?.let { Text(com.hereliesaz.geministrator.azphalt.describePromptHandling(it.operator, it.prompts, it.modelPinned), style = storeDim) }
    handling?.terms?.takeIf { it.isNotBlank() }?.let { Text(stringResource(Res.string.settings_store_terms, it), style = storeDim) }
    if (addressInput != null) HudField(address, { address = it }, addressInput.description ?: stringResource(Res.string.settings_store_address_https), stringResource(Res.string.settings_store_language_model_address))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val inputs = addressInput?.let { mapOf(it.id to address) }.orEmpty()
        val ready = !busy && (addressInput == null || addressInput.optional || address.isNotBlank())
        val install = when {
            !trust.trusted -> stringResource(Res.string.settings_store_add_anyway) to { onInstall(inputs, true, trust.publisherChanged) }
            trust.publisherChanged -> stringResource(Res.string.settings_store_accept_publisher) to { onInstall(inputs, false, true) }
            else -> stringResource(Res.string.mcp_add) to { onInstall(inputs, false, false) }
        }
        if (ready) HudAction(install.first, install.second, glyph = HudGlyph.Check, tag = "store-install-llm")
        HudAction(stringResource(Res.string.lineage_cancel_continue), onCancel, tag = "store-cancel")
    }
}

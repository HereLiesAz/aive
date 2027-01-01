package com.hereliesaz.geministrator

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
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
import com.hereliesaz.geministrator.azphalt.AzphaltPackageVerification
import com.hereliesaz.geministrator.azphalt.AzphaltPreparedModelInstall
import com.hereliesaz.geministrator.azphalt.AzphaltPreparedInstall
import com.hereliesaz.geministrator.azphalt.AzphaltStoreKeyChange
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.azphalt.AzphaltTrustedPublisher
import com.hereliesaz.geministrator.azphalt.azphaltKeyFingerprint
import com.hereliesaz.geministrator.azphalt.DeviceModel
import com.hereliesaz.geministrator.azphalt.DeviceModelFit
import com.hereliesaz.geministrator.azphalt.DeviceModelRuntime
import com.hereliesaz.geministrator.azphalt.fit
import com.hereliesaz.geministrator.azphalt.gigabytes
import com.hereliesaz.geministrator.azphalt.isTextAssetPackage
import com.hereliesaz.geministrator.azphalt.license
import com.hereliesaz.geministrator.azphalt.runnableHere
import com.hereliesaz.geministrator.providers.gguf.LocalModelRunnerHost
import com.hereliesaz.geministrator.providers.lfm.LocalLiteRtLmHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.common_remove
import com.hereliesaz.geministrator.resources.hive_stop_run
import com.hereliesaz.geministrator.resources.lineage_cancel_continue
import com.hereliesaz.geministrator.resources.mcp_add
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
import com.hereliesaz.geministrator.resources.settings_store_could_not_run
import com.hereliesaz.geministrator.resources.settings_store_from_file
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
import com.hereliesaz.geministrator.resources.settings_store_skill_detail
import com.hereliesaz.geministrator.resources.settings_store_skill_package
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
import com.hereliesaz.geministrator.resources.settings_store_run_on_device
import com.hereliesaz.geministrator.resources.settings_store_model_license
import com.hereliesaz.geministrator.resources.settings_store_model_license_accept
import com.hereliesaz.geministrator.resources.settings_store_model_license_none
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
import com.hereliesaz.geministrator.resources.store_device_fits
import com.hereliesaz.geministrator.resources.store_device_free
import com.hereliesaz.geministrator.resources.store_device_needs
import com.hereliesaz.geministrator.resources.store_device_none
import com.hereliesaz.geministrator.resources.store_device_reading
import com.hereliesaz.geministrator.resources.store_device_too_big
import com.hereliesaz.geministrator.resources.store_menu_device
import com.hereliesaz.geministrator.resources.store_menu_device_summary
import com.hereliesaz.geministrator.resources.store_menu_installed_count
import com.hereliesaz.geministrator.resources.store_menu_nothing_installed
import com.hereliesaz.geministrator.resources.store_menu_search
import com.hereliesaz.geministrator.resources.store_menu_search_summary
import com.hereliesaz.geministrator.resources.store_nothing_installed
import com.hereliesaz.geministrator.resources.store_forget_publisher
import com.hereliesaz.geministrator.resources.store_forget_publisher_question
import com.hereliesaz.geministrator.resources.store_keys_accept
import com.hereliesaz.geministrator.resources.store_keys_added
import com.hereliesaz.geministrator.resources.store_keys_need_update
import com.hereliesaz.geministrator.resources.store_publisher_key
import com.hereliesaz.geministrator.resources.store_publishers
import com.hereliesaz.geministrator.resources.store_trust_publisher
import com.hereliesaz.geministrator.resources.store_group_hives
import com.hereliesaz.geministrator.resources.store_group_roles
import com.hereliesaz.geministrator.resources.store_group_models
import com.hereliesaz.geministrator.resources.store_group_llms
import com.hereliesaz.geministrator.resources.store_group_data
import com.hereliesaz.geministrator.resources.store_group_servers
import com.hereliesaz.geministrator.resources.settings_store_added_servers
import com.hereliesaz.geministrator.resources.settings_store_mcp_connects_to
import com.hereliesaz.geministrator.resources.settings_store_mcp_server
import org.jetbrains.compose.resources.StringResource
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
    /** What was filled in on the screens packages bring. */
    val addonValues: AddonValueStore = AddonValueStore(),
    /** Starts an installed hive by its ID, with what a package's screen was filled in with; false when it could not be started. */
    val startHive: suspend (hiveId: String, filledIn: String?) -> Boolean = { _, _ -> false },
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
    var preparedMcp by remember { mutableStateOf<com.hereliesaz.geministrator.azphalt.AzphaltPreparedMcpInstall?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberLoggedScope()
    val installed by produceState<List<Pair<String, String>>>(emptyList(), reload) {
        value = runCatching { store.service.installed().map { it.packageId to it.version } }.getOrDefault(emptyList())
    }
    // Which of those are roles: the two share an installer, and each has its own tab.
    val installedKinds by produceState<Map<String, String>>(emptyMap(), reload) {
        value = runCatching { store.service.installed().associate { it.packageId to it.kind } }.getOrDefault(emptyMap())
    }
    // The screens those packages bring and may show, and the one that is open.
    val addons by produceState<Map<String, AddonScreenHost>>(emptyMap(), reload) {
        value = runCatching { store.service.installed().associate { it.packageId to AddonScreenHost(it, store.addonValues) } }.getOrDefault(emptyMap())
    }
    var openAddon by remember { mutableStateOf<Pair<String, String>?>(null) }
    // What is to be removed, from a listing or from Installed: asked about once, on one view, before anything goes.
    var asked by remember { mutableStateOf<StoreRemoval?>(null) }
    val openScreen = remember { mutableStateOf<String?>(null) }
    // What a tap came to, and a question not answered, are the screen's own: neither follows the keeper to another.
    var lastScreen by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(openScreen.value) {
        if (openScreen.value != lastScreen) { lastScreen = openScreen.value; said = null; asked = null; openAddon = null }
    }
    // Where this device can run a GGUF model (docs/Local-GGUF.md), the installed packages that hold one and what each run is doing.
    val runner = com.hereliesaz.geministrator.providers.gguf.LocalModelRunnerHost.runner
    val noRuns = remember { kotlinx.coroutines.flow.MutableStateFlow<Map<String, com.hereliesaz.geministrator.providers.gguf.GgufRunState>>(emptyMap()) }
    val runStates by (runner?.states ?: noRuns).collectAsState()
    val modelPackages by produceState<List<com.hereliesaz.geministrator.azphalt.InstalledAzphaltModelPackage>>(emptyList(), reload) {
        value = if (runner == null) emptyList() else runCatching { store.service.installedModels() }.getOrDefault(emptyList())
    }
    val installedLlms by produceState<List<com.hereliesaz.geministrator.azphalt.InstalledStoreLlm>>(emptyList(), reload) { value = store.service.installedLlms() }
    val installedMcp by produceState<List<Pair<String, String>>>(emptyList(), reload) { value = store.service.installedMcp() }
    val textAssets by produceState<List<Pair<String, String>>>(emptyList(), reload) {
        value = runCatching { store.service.installedTextAssets() }.getOrDefault(emptyList())
    }
    val installedTexts = textAssets.map { it.first }.toSet()
    val installedModels by produceState<List<Pair<String, String>>>(emptyList(), reload) {
        value = runCatching { store.service.installedModels().map { it.packageId to it.version } }.getOrDefault(emptyList())
    }
    // Keys the store vouches with that this device does not hold to: said before anything else. The official store's come with an update of
    // the app; another repository's are accepted by the keeper or not at all.
    val keyChange by produceState<AzphaltStoreKeyChange?>(null, reload) { value = runCatching { store.service.storeKeyChange() }.getOrNull() }
    val publishers by produceState<List<AzphaltTrustedPublisher>>(emptyList(), reload) {
        value = runCatching { store.service.trustedPublishers() }.getOrDefault(emptyList())
    }
    // Why the last search failed, or null: a search that could not be made is said so, not read as "Nothing found."
    var searchFailure by remember(query) { mutableStateOf<String?>(null) }
    val results by produceState<List<AzphaltPackageSummary>?>(null, query) {
        delay(if (query.isEmpty()) 0 else 300)
        searchFailure = null
        value = try {
            // Workflow and role packages, models (an `asset` of the model domain) and language models the app can call directly (kind llm).
            store.service.search(query.trim()).packages.filter { it.kind == "workflow" || it.kind == "role" || it.kind == "llm" || it.kind == "mcp" || (it.kind == "asset" && "model" in it.mediaDomains) || it.isTextAssetPackage() }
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
    fun remove(target: StoreRemoval) {
        asked = null
        scope.launch {
            busy = true; said = null
            said = try {
                val words = when (target.kind) {
                    StoreRemovalKind.Llm -> { store.service.removeLlm(target.id); getString(Res.string.settings_store_removed, target.name) }
                    StoreRemovalKind.Mcp -> { store.service.removeMcp(target.id); getString(Res.string.settings_store_removed, target.name) }
                    StoreRemovalKind.Text -> { store.service.removeTextAsset(target.id); getString(Res.string.settings_store_removed, target.name) }
                    StoreRemovalKind.Model -> {
                        // A model that is running is stopped first, and its endpoint goes with it.
                        (runStates[target.id] as? com.hereliesaz.geministrator.providers.gguf.GgufRunState.Running)?.let { running ->
                            runner?.stop(target.id)
                            sources?.let { it.disconnect(running.endpoint.providerId) }
                        }
                        store.service.removeModel(target.id); getString(Res.string.settings_store_removed, target.name)
                    }
                    StoreRemovalKind.Workflow -> {
                        val hives = store.service.uninstall(target.id)
                        store.addonValues.forget(target.id)
                        getPluralString(Res.plurals.settings_store_removed_hives, hives, target.name, hives)
                    }
                }
                reload++
                words
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                getString(Res.string.settings_store_listing_not_removed, target.name, plainFailureLineOutsideComposition(failure.message))
            }
            busy = false
        }
    }
    // Trusts the publisher of the package on show, and shows it again as it then stands. The keeper still installs it, or not.
    fun trustPublisher(trust: suspend () -> Unit) {
        scope.launch {
            busy = true
            said = try {
                trust()
                reload++
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                plainFailureLineOutsideComposition(failure.message)
            }
            busy = false
        }
    }
    // A listing tapped: an installed one is asked about, any other is prepared for the keeper to read before it is installed.
    fun tapped(kind: String, textAsset: Boolean, id: String, name: String, version: String, isInstalled: Boolean) {
        if (storeTap(isInstalled) == StoreTap.ConfirmRemove) {
            said = null
            asked = StoreRemoval(storeRemovalKind(kind, textAsset), id, name)
            return
        }
        scope.launch {
            busy = true; said = null
            try {
                if (kind == "llm") preparedLlm = store.service.prepareLlmInstall(id, version)
                else if (kind == "mcp") preparedMcp = store.service.prepareMcpInstall(id, version)
                else if (textAsset) preparedText = store.service.prepareTextAssetInstall(id, version)
                else if (kind == "asset") preparedModel = store.service.prepareModelInstall(id, version)
                else prepared = store.service.prepareInstall(id, version)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                said = getString(Res.string.settings_store_listing_not_prepared, name, plainFailureLineOutsideComposition(failure.message))
            }
            busy = false
        }
    }
    // Each screen remembers its own side.
    var searchGroup by remember { mutableStateOf<StoreGroup?>(null) }
    var installedGroup by remember { mutableStateOf<StoreGroup?>(null) }
    val StoreSearch: @Composable () -> Unit = {
        HudField(query, { query = it }, stringResource(Res.string.settings_store_search), stringResource(Res.string.settings_store_search))
        val grouped = results.orEmpty().groupBy { storeGroupOf(it.kind, it.isTextAssetPackage()) }
        StoreTabs(searchGroup, grouped.mapValues { it.value.size }, "store-search-tab", { searchGroup = it }) { group ->
        Column(Modifier.listScroll(260.dp)) {
            val rows = grouped[group].orEmpty()
            for (pkg in rows) {
                val isInstalled = if (pkg.isTextAssetPackage()) pkg.id in installedTexts else storeListingInstalled(pkg.kind, pkg.id, installed.map { it.first }.toSet(), installedModels.map { it.first }.toSet(), installedLlms.map { it.packageId }.toSet(), installedMcp.map { it.first }.toSet())
                val installedLabel = stringResource(Res.string.settings_store_installed)
                TapItem(
                    {
                        tapped(pkg.kind, pkg.isTextAssetPackage(), pkg.id, pkg.name, pkg.latest, isInstalled)
                    }, pkg.name, enabled = !busy, tag = "store-listing-${pkg.id}",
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
                                modifier = Modifier.tappable({ query = who }, label = stringResource(Res.string.settings_store_search_for, who)).padding(vertical = 10.dp))
                        }
                        pkg.priceStatus.takeIf { it != "free" }?.let { Text("  ·  " + it.uppercase(), style = hudCaps(9), maxLines = 1) }
                    }
                    pkg.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = storeDim, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
            if (results != null && rows.isEmpty()) {
                val why = searchFailure
                Text(if (why == null) stringResource(Res.string.settings_store_nothing_found) else stringResource(Res.string.settings_store_search_failed, why), style = storeDim)
            }
        }
        }
    }
    val StoreInstalled: @Composable (Int) -> Unit = installedList@{ total ->
        if (total == 0) {
            Text(stringResource(Res.string.store_nothing_installed), style = storeDim)
            return@installedList
        }
        val counts = installed.groupingBy { storeGroupOf(installedKinds[it.first] ?: "workflow", false) }.eachCount() +
            mapOf(StoreGroup.Llms to installedLlms.size, StoreGroup.Servers to installedMcp.size, StoreGroup.Data to textAssets.size, StoreGroup.Models to installedModels.size)
        StoreTabs(installedGroup, counts, "store-installed-tab", { installedGroup = it }) { group ->
        if ((counts[group] ?: 0) == 0) Text(stringResource(Res.string.store_nothing_installed), style = storeDim)
        installed.filter { storeGroupOf(installedKinds[it.first] ?: "workflow", false) == group }.forEach { (id, version) ->
            SectionItem {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$id $version", style = storeDim, modifier = Modifier.weight(1f))
                    HudAction(stringResource(Res.string.common_remove), { said = null; asked = StoreRemoval(StoreRemovalKind.Workflow, id, id) }, tag = "store-remove-package-$id")
                }
                addons[id]?.screens.orEmpty().forEach { screen ->
                    HudAction(screen.name ?: screen.id, { said = null; openAddon = id to screen.id }, tag = "store-screen-$id-${screen.id}")
                }
            }
        }
        installedLlms.takeIf { group == StoreGroup.Llms }.orEmpty().forEach { llm ->
            SectionItem {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${llm.name} ${llm.version}", style = storeDim, modifier = Modifier.weight(1f))
                    HudAction(stringResource(Res.string.common_remove), { said = null; asked = StoreRemoval(StoreRemovalKind.Llm, llm.packageId, llm.name) }, tag = "store-remove-llm-${llm.packageId}")
                }
            }
        }
        installedMcp.takeIf { group == StoreGroup.Servers }.orEmpty().forEach { (id, version) ->
            SectionItem {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$id $version", style = storeDim, modifier = Modifier.weight(1f))
                    HudAction(stringResource(Res.string.common_remove), { said = null; asked = StoreRemoval(StoreRemovalKind.Mcp, id, id) }, tag = "store-remove-mcp-$id")
                }
            }
        }
        textAssets.takeIf { group == StoreGroup.Data }.orEmpty().forEach { (id, version) ->
            SectionItem {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$id $version", style = storeDim, modifier = Modifier.weight(1f))
                    HudAction(stringResource(Res.string.common_remove), { said = null; asked = StoreRemoval(StoreRemovalKind.Text, id, id) }, tag = "store-remove-data-$id")
                }
            }
        }
        installedModels.takeIf { group == StoreGroup.Models }.orEmpty().forEach { (id, version) ->
            SectionItem {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("$id $version", style = storeDim, modifier = Modifier.weight(1f))
                HudAction(stringResource(Res.string.common_remove), { said = null; asked = StoreRemoval(StoreRemovalKind.Model, id, id) }, tag = "store-remove-$id")
            }
            // A GGUF model can be run on this device: llama.cpp, answering as a free endpoint of your own.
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
                    val blocked by produceState<String?>(null, id, state) { value = withContext(Dispatchers.Default) { runner.unavailableReason() } }
                    val why = blocked
                    if (why != null) Text(why, style = storeDim) else HudAction(stringResource(Res.string.settings_store_run_on_device), {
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
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // What a tap did is said first: under a long list (a sheet that scrolls as a whole does not cap it) it would sit out of sight, and a
        // tap that failed or is still working would look like a tap that did nothing.
        StoreStatus(busy, said)
        val ready = prepared
        val readyModel = preparedModel
        val readyText = preparedText
        val readyLlm = preparedLlm
        val readyMcp = preparedMcp
        if (readyMcp != null) PreparedMcp(readyMcp, busy, onCancel = { preparedMcp = null }, onTrust = {
            trustPublisher { preparedMcp = readyMcp.copy(verification = store.service.trustPublisher(readyMcp.verification)) }
        }) { inputs, untrusted, publisherChanged ->
            scope.launch {
                busy = true
                said = try {
                    store.service.installMcp(readyMcp, inputs, allowUntrustedSigner = untrusted, allowPublisherChange = publisherChanged)
                    preparedMcp = null
                    reload++
                    getString(Res.string.settings_store_added_servers, readyMcp.detail.name)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    getString(Res.string.settings_store_not_added, plainFailureLineOutsideComposition(failure.message))
                }
                busy = false
            }
        } else if (readyLlm != null) PreparedLlm(readyLlm, busy, onCancel = { preparedLlm = null }, onTrust = {
            trustPublisher { preparedLlm = readyLlm.copy(verification = store.service.trustPublisher(readyLlm.verification)) }
        }) { inputs, untrusted, publisherChanged ->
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
        } else if (readyText != null) PreparedTextAsset(readyText, busy, onCancel = { preparedText = null }, onTrust = {
            trustPublisher {
                val trusted = store.service.trustPublisher(readyText.verification)
                preparedText = AzphaltStoreService.PreparedTextAsset(readyText.detail, readyText.version, readyText.bytes, trusted)
            }
        }) { untrusted, publisherChanged ->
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
        } else if (readyModel != null) PreparedModel(readyModel, busy, onCancel = { preparedModel = null }, onTrust = {
            trustPublisher {
                preparedModel = readyModel.copy(verification = store.service.trustPublisher(readyModel.verification, readyModel.revocationStatusVerified))
            }
        }) { untrusted, publisherChanged ->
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
        } else if (ready != null) PreparedInstall(ready, busy, onCancel = { prepared = null }, onTrust = {
            trustPublisher {
                val trusted = store.service.trustPublisher(ready.verification, ready.revocationStatusVerified)
                prepared = ready.copy(verification = trusted, plan = ready.plan.copy(trusted = trusted.trusted, trustReason = trusted.trustReason))
            }
        }, onInstall = { untrusted, publisherChanged ->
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
            val total = installed.size + installedModels.size + installedLlms.size + installedMcp.size + textAssets.size
            keyChange?.let { change ->
                if (change.needsAppUpdate) {
                    Text(stringResource(Res.string.store_keys_need_update), style = storeDim)
                } else {
                    Text(stringResource(Res.string.store_keys_added, change.added.joinToString(", ") { azphaltKeyFingerprint(it.publicKey) }), style = storeDim)
                    if (!busy) HudAction(stringResource(Res.string.store_keys_accept), { trustPublisher { store.service.acceptStoreKeys(change) } }, tag = "store-accept-keys")
                }
            }
            SubScreens(
                listOfNotNull(
                    MenuScreen(stringResource(Res.string.store_menu_search), stringResource(Res.string.store_menu_search_summary), "store-open-search") {
                        val question = asked
                        if (question != null) RemoveQuestion(question, onKeep = { asked = null }, onRemove = { remove(question) })
                        else StoreSearch()
                    },
                    MenuScreen(stringResource(Res.string.store_menu_device), stringResource(Res.string.store_menu_device_summary), "store-open-device") {
                        val question = asked
                        if (question != null) RemoveQuestion(question, onKeep = { asked = null }, onRemove = { remove(question) })
                        else DeviceModels(store.service, busy, installedModels.map { it.first }.toSet()) { model, isInstalled ->
                            tapped("asset", false, model.id, model.name, model.version, isInstalled)
                        }
                    },
                    MenuScreen(
                        stringResource(Res.string.settings_store_installed),
                        if (total == 0) stringResource(Res.string.store_menu_nothing_installed) else stringResource(Res.string.store_menu_installed_count, total),
                        "store-open-installed",
                    ) {
                        val question = asked
                        val addon = openAddon?.let { addons[it.first] }
                        val addonScreen = addon?.screens?.firstOrNull { it.id == openAddon?.second }
                        if (question != null) RemoveQuestion(question, onKeep = { asked = null }, onRemove = { remove(question) })
                        else if (addon != null && addonScreen != null) AddonScreenPage(addon, addonScreen, onBack = { openAddon = null }, startHive = store.startHive)
                        else StoreInstalled(total)
                    },
                    if (publishers.isEmpty()) null
                    else MenuScreen(stringResource(Res.string.store_publishers), publishers.joinToString(", ") { it.name }, "store-open-publishers") {
                        publishers.forEachIndexed { index, publisher ->
                            SectionItem {
                                Text(publisher.name, style = storeDim)
                                Text(azphaltKeyFingerprint(publisher.publicKey), style = hudCaps(9))
                                ConfirmAction(
                                    stringResource(Res.string.store_forget_publisher),
                                    stringResource(Res.string.store_forget_publisher_question, publisher.name),
                                    "store-forget-publisher-$index",
                                ) { trustPublisher { store.service.forgetPublisher(publisher.publicKey) } }
                            }
                        }
                    },
                ),
                openTag = openScreen,
            )
        }
    }
}

/** What this device can run Store models with, how much memory it has free, and why its GGUF models cannot be started, when they cannot. */
private class DeviceMeans(val runtimes: Set<DeviceModelRuntime>, val freeBytes: Long?, val ggufProblem: String?) {
    companion object {
        fun read(): DeviceMeans {
            val runner = LocalModelRunnerHost.runner
            val liteRtLm = LocalLiteRtLmHost.runtime
            return DeviceMeans(
                runtimes = setOfNotNull(DeviceModelRuntime.LlamaCpp.takeIf { runner != null }, DeviceModelRuntime.LiteRtLm.takeIf { liteRtLm != null }),
                freeBytes = runCatching { liteRtLm?.resources?.snapshot()?.availableMemoryBytes ?: runner?.availableMemoryBytes() }.getOrNull(),
                ggufProblem = runner?.unavailableReason(),
            )
        }
    }
}

/** The Store's language models for this device: what each takes, and whether that fits in the memory that is free. */
@Composable
private fun DeviceModels(service: AzphaltStoreService, busy: Boolean, installed: Set<String>, onTap: (DeviceModel, installed: Boolean) -> Unit) {
    var failure by remember { mutableStateOf<String?>(null) }
    val means by produceState<DeviceMeans?>(null) { value = withContext(Dispatchers.Default) { DeviceMeans.read() } }
    val models by produceState<List<DeviceModel>?>(null) {
        value = try {
            service.deviceModels()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            failure = plainFailureLineOutsideComposition(problem.message)
            emptyList()
        }
    }
    val here = means
    val rows = models?.let { found -> here?.let { found.runnableHere(it.runtimes, it.freeBytes) } }
    here?.freeBytes?.let { Text(stringResource(Res.string.store_device_free, gigabytes(it)), style = storeDim) }
    if (rows == null) {
        Text(stringResource(Res.string.store_device_reading), style = hudCaps(9))
        return
    }
    if (rows.any { it.runtime == DeviceModelRuntime.LlamaCpp }) here?.ggufProblem?.let { Text(it, style = storeDim, modifier = Modifier.testTag("store-device-problem")) }
    if (rows.isEmpty()) {
        val why = failure
        Text(if (why == null) stringResource(Res.string.store_device_none) else stringResource(Res.string.settings_store_search_failed, why), style = storeDim)
        return
    }
    val installedLabel = stringResource(Res.string.settings_store_installed)
    Column(Modifier.listScroll(260.dp)) {
        rows.forEach { model ->
            val isInstalled = model.id in installed
            TapItem({ onTap(model, isInstalled) }, model.name, enabled = !busy, tag = "store-device-${model.id}") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(model.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (isInstalled) Text("✓", style = TextStyle(fontSize = 18.sp, color = HudInk), modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = installedLabel })
                }
                val takes = when (model.fit(here?.freeBytes)) {
                    DeviceModelFit.Fits -> Res.string.store_device_fits
                    DeviceModelFit.TooBig -> Res.string.store_device_too_big
                    DeviceModelFit.Unknown -> Res.string.store_device_needs
                }
                Text(stringResource(takes, gigabytes(model.downloadBytes), gigabytes(model.neededBytes)), style = storeDim)
                model.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = storeDim, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** Whether a store listing of [kind] and [id] is installed, given the ids installed as workflows or roles, as models, as language models and as MCP servers. */
internal fun storeListingInstalled(kind: String, id: String, workflows: Set<String>, models: Set<String>, llms: Set<String>, servers: Set<String> = emptySet()): Boolean = when (kind) {
    "mcp" -> id in servers
    "llm" -> id in llms
    "asset" -> id in models
    else -> id in workflows
}

/** The sides of the Store's lists: what a package adds. */
internal enum class StoreGroup(val title: StringResource) {
    Hives(Res.string.store_group_hives),
    Roles(Res.string.store_group_roles),
    Models(Res.string.store_group_models),
    Llms(Res.string.store_group_llms),
    Servers(Res.string.store_group_servers),
    Data(Res.string.store_group_data),
}

internal fun storeGroupOf(kind: String, textAsset: Boolean): StoreGroup = when {
    kind == "llm" -> StoreGroup.Llms
    kind == "mcp" -> StoreGroup.Servers
    textAsset -> StoreGroup.Data
    kind == "asset" -> StoreGroup.Models
    kind == "role" -> StoreGroup.Roles
    else -> StoreGroup.Hives
}

/** The side tabs and, beside them, the list of the group shown. Until one is picked it opens on the first that holds anything. */
@Composable
private fun StoreTabs(picked: StoreGroup?, counts: Map<StoreGroup, Int>, tag: String, onPick: (StoreGroup) -> Unit, list: @Composable (StoreGroup) -> Unit) {
    val shown = picked ?: StoreGroup.entries.firstOrNull { (counts[it] ?: 0) > 0 } ?: StoreGroup.Hives
    Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        SideTabRail(StoreGroup.entries, shown, { stringResource(it.title) + " " + (counts[it] ?: 0) }, tag = { "$tag-${it.name.lowercase()}" }, onPick = onPick)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { list(shown) }
    }
}

/** What a tap on a listing leads to: an installed one is asked about first, an uninstalled one is prepared for review. */
internal enum class StoreTap { ConfirmRemove, Prepare }

internal fun storeTap(installed: Boolean): StoreTap = if (installed) StoreTap.ConfirmRemove else StoreTap.Prepare

/** Which of the store's installers takes a package away again. */
internal enum class StoreRemovalKind { Workflow, Llm, Model, Mcp, Text }

/** One thing the keeper asked to remove. */
internal data class StoreRemoval(val kind: StoreRemovalKind, val id: String, val name: String)

/** How a listing of [kind] is removed; [textAsset] is an `asset` that is text data, not a model. */
internal fun storeRemovalKind(kind: String, textAsset: Boolean): StoreRemovalKind = when {
    kind == "llm" -> StoreRemovalKind.Llm
    kind == "mcp" -> StoreRemovalKind.Mcp
    textAsset -> StoreRemovalKind.Text
    kind == "asset" -> StoreRemovalKind.Model
    else -> StoreRemovalKind.Workflow
}

/** The one question before anything is removed. */
@Composable
private fun RemoveQuestion(target: StoreRemoval, onKeep: () -> Unit, onRemove: () -> Unit) {
    PageHeader(stringResource(Res.string.settings_store_are_you_sure), tag = "store-back", onBack = onKeep)
    Text(
        if (target.kind == StoreRemovalKind.Workflow) stringResource(Res.string.settings_store_remove_named_hives, target.name)
        else stringResource(Res.string.settings_store_remove_named, target.name),
        style = storeDim,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        HudAction(stringResource(Res.string.settings_store_remove_it), onRemove, glyph = HudGlyph.Check, tag = "store-remove-confirm")
        HudAction(stringResource(Res.string.settings_store_keep_it), onKeep, tag = "store-remove-keep")
    }
}

/** The store's one line of news: working, or what the last tap came to. Kept above the list so it is never scrolled out of sight. */
@Composable
internal fun StoreStatus(busy: Boolean, said: String?) {
    if (busy) Text(stringResource(Res.string.settings_store_working), style = hudCaps(9))
    said?.let { Text(it, style = storeDim) }
}

private val storeDim: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)

/** For a genuine signature nobody vouches for: whose key it is, and the verb that trusts that publisher from now on. */
@Composable
private fun UnknownPublisher(trust: AzphaltPackageVerification, busy: Boolean, onTrust: () -> Unit) {
    val key = trust.packageContents.signerPublicKey
    if (key == null || trust.signerTrusted) return
    Text(stringResource(Res.string.store_publisher_key, azphaltKeyFingerprint(key)), style = storeDim)
    if (!busy) HudAction(stringResource(Res.string.store_trust_publisher), onTrust, tag = "store-trust-publisher")
}

/** What a prepared package says, and the verbs that install it or let it go. */
@Composable
private fun PreparedInstall(prepared: AzphaltPreparedInstall, busy: Boolean, onCancel: () -> Unit, onTrust: () -> Unit, onInstall: (untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit) {
    val plan = prepared.plan
    PageHeader("${plan.name} ${plan.version}", tag = "store-back", onBack = onCancel)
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
    UnknownPublisher(prepared.verification, busy, onTrust)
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
internal fun PreparedModel(prepared: AzphaltPreparedModelInstall, busy: Boolean, onCancel: () -> Unit, onTrust: () -> Unit, onInstall: (untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit) {
    val trust = prepared.verification
    PageHeader("${prepared.detail.name} ${prepared.version}", tag = "store-back", onBack = onCancel)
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
    UnknownPublisher(trust, busy, onTrust)
    val size = prepared.assets.sumOf { it.byteSize ?: 0L }
    Text(
        if (size > 0) pluralStringResource(Res.plurals.settings_store_brings_files_size, prepared.assets.size, prepared.assets.size, size / 1_000_000)
        else pluralStringResource(Res.plurals.settings_store_brings_files, prepared.assets.size, prepared.assets.size),
        style = storeDim,
    )
    // The licence is the model's own, not the package's: the keeper decides whether their use of it is allowed.
    val licenses = prepared.assets.map { it.license() }
    licenses.filterNotNull().distinct().forEach { license ->
        license.summary().takeIf { it.isNotBlank() }?.let { Text(stringResource(Res.string.settings_store_model_license, it), style = storeDim) }
    }
    if (licenses.any { it == null }) Text(stringResource(Res.string.settings_store_model_license_none), style = storeDim)
    if (licenses.any { it?.needsAcceptance == true }) Text(stringResource(Res.string.settings_store_model_license_accept), style = storeDim)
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
private fun PreparedTextAsset(prepared: AzphaltStoreService.PreparedTextAsset, busy: Boolean, onCancel: () -> Unit, onTrust: () -> Unit, onInstall: (untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit) {
    val trust = prepared.verification
    PageHeader("${prepared.detail.name} ${prepared.version}", tag = "store-back", onBack = onCancel)
    val skills = prepared.detail.kind == "skill"
    Text(stringResource(if (skills) Res.string.settings_store_skill_package else Res.string.settings_store_data_package), style = hudCaps(9))
    if (skills) Text(stringResource(Res.string.settings_store_skill_detail), style = storeDim)
    Text(
        when {
            !trust.packageContents.signed -> stringResource(Res.string.settings_store_not_signed, trust.trustReason)
            trust.trusted -> stringResource(Res.string.settings_store_signed_trusted)
            else -> stringResource(Res.string.settings_store_signed_untrusted, trust.trustReason)
        },
        style = storeDim,
    )
    if (trust.publisherChanged) Text(stringResource(Res.string.settings_store_publisher_changed_install), style = storeDim)
    UnknownPublisher(trust, busy, onTrust)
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
    prepared: com.hereliesaz.geministrator.azphalt.AzphaltPreparedLlmInstall, busy: Boolean, onCancel: () -> Unit, onTrust: () -> Unit,
    onInstall: (inputs: Map<String, String>, untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit,
) {
    val trust = prepared.verification
    val handling = prepared.llm.dataHandling
    var address by remember { mutableStateOf("") }
    val addressInput = prepared.endpointUrlInput
    PageHeader("${prepared.detail.name} ${prepared.version}", tag = "store-back", onBack = onCancel)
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
    UnknownPublisher(trust, busy, onTrust)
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

/** An MCP server package prepared: who signed it, every address it would connect to and the tokens it asks for, and the verbs that add it or let it go. */
@Composable
private fun PreparedMcp(
    prepared: com.hereliesaz.geministrator.azphalt.AzphaltPreparedMcpInstall, busy: Boolean, onCancel: () -> Unit, onTrust: () -> Unit,
    onInstall: (inputs: Map<String, String>, untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit,
) {
    val trust = prepared.verification
    var typed by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    PageHeader("${prepared.detail.name} ${prepared.version}", tag = "store-back", onBack = onCancel)
    Text(stringResource(Res.string.settings_store_mcp_server), style = hudCaps(9))
    Text(
        when {
            !trust.packageContents.signed -> stringResource(Res.string.settings_store_not_signed, trust.trustReason)
            trust.trusted -> stringResource(Res.string.settings_store_signed_trusted)
            else -> stringResource(Res.string.settings_store_signed_untrusted, trust.trustReason)
        },
        style = storeDim,
    )
    if (trust.publisherChanged) Text(stringResource(Res.string.settings_store_publisher_changed_add), style = storeDim)
    UnknownPublisher(trust, busy, onTrust)
    prepared.connections.forEach { Text(stringResource(Res.string.settings_store_mcp_connects_to, it.url), style = storeDim) }
    prepared.tokenInputs.forEach { input ->
        val label = input.description ?: input.id
        HudField(typed[input.id].orEmpty(), { typed = typed + (input.id to it) }, label, label, hidden = true)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val ready = !busy && prepared.tokenInputs.all { it.optional || !typed[it.id].isNullOrBlank() }
        val install = when {
            !trust.trusted -> stringResource(Res.string.settings_store_add_anyway) to { onInstall(typed, true, trust.publisherChanged) }
            trust.publisherChanged -> stringResource(Res.string.settings_store_accept_publisher) to { onInstall(typed, false, true) }
            else -> stringResource(Res.string.mcp_add) to { onInstall(typed, false, false) }
        }
        if (ready) HudAction(install.first, install.second, glyph = HudGlyph.Check, tag = "store-install-mcp")
        HudAction(stringResource(Res.string.lineage_cancel_continue), onCancel, tag = "store-cancel")
    }
}

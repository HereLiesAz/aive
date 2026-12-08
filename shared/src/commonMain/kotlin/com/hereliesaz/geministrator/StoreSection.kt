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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    var preparedLlm by remember { mutableStateOf<com.hereliesaz.geministrator.azphalt.AzphaltPreparedLlmInstall?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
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
    val installedModels by produceState<List<Pair<String, String>>>(emptyList(), reload) {
        value = runCatching { store.service.installedModels().map { it.packageId to it.version } }.getOrDefault(emptyList())
    }
    val results by produceState<List<AzphaltPackageSummary>?>(null, query) {
        delay(if (query.isEmpty()) 0 else 300)
        value = try {
            // Workflow and role packages, models (an `asset` of the model domain) and language models the app can call directly (kind llm).
            store.service.search(query.trim()).packages.filter { it.kind == "workflow" || it.kind == "role" || it.kind == "llm" || (it.kind == "asset" && "model" in it.mediaDomains) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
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
            said = "The package could not be read: ${failure.message ?: "it is not a package"}"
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
        val readyLlm = preparedLlm
        if (readyLlm != null) PreparedLlm(readyLlm, busy, onCancel = { preparedLlm = null }) { inputs, untrusted, publisherChanged ->
            scope.launch {
                busy = true
                said = try {
                    val done = store.service.installLlm(readyLlm, store.now(), inputs, allowUntrustedSigner = untrusted, allowPublisherChange = publisherChanged)
                    preparedLlm = null
                    reload++
                    "Added ${done.name} to your sources." + if (done.keyOptional) " It works without a key." else " Give it a key under Sources."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    "It was not added: ${failure.message ?: failure::class.simpleName}"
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
                    "Installed ${done.packageId} ${done.version}."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    "It was not installed: ${failure.message ?: failure::class.simpleName}"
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
                    "Installed ${done.packageId} ${done.version}."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    "It was not installed: ${failure.message ?: failure::class.simpleName}"
                }
                busy = false
            }
        }) else {
            val asked = confirmListing
            if (asked != null) {
                Text("Are you sure?", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                Text("Remove ${asked.name}." + if (asked.kind == "workflow" || asked.kind == "role") " Its hives are deleted; its roles stay." else "", style = storeDim)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HudAction("Yes", {
                        confirmListing = null
                        scope.launch {
                            busy = true; said = null
                            try {
                            // A tap on what is installed takes it away, by the same paths as Remove below.
                            said = when (asked.kind) {
                                "llm" -> { store.service.removeLlm(asked.id); "Removed ${asked.name}." }
                                "asset" -> {
                                    (runStates[asked.id] as? com.hereliesaz.geministrator.providers.gguf.GgufRunState.Running)?.let { running ->
                                        runner?.stop(asked.id)
                                        sources?.let { it.disconnect(running.endpoint.providerId) }
                                    }
                                    store.service.removeModel(asked.id); "Removed ${asked.name}."
                                }
                                else -> { val hives = store.service.uninstall(asked.id); "Removed ${asked.name} ($hives ${if (hives == 1) "hive" else "hives"})." }
                            }
                            reload++
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                said = "${asked.name} could not be removed: ${failure.message ?: failure::class.simpleName}"
                            }
                            busy = false
                        }
                    }, glyph = HudGlyph.Check, tag = "store-listing-remove-yes")
                    HudAction("No", { confirmListing = null }, tag = "store-listing-remove-no")
                }
            } else {
            HudField(query, { query = it }, "Search the store", "Search the store")
            Column(Modifier.listScroll(260.dp)) {
                for (pkg in results.orEmpty()) {
                    val isInstalled = storeListingInstalled(pkg.kind, pkg.id, installed.map { it.first }.toSet(), installedModels.map { it.first }.toSet(), installedLlms.map { it.packageId }.toSet())
                    Column(
                        Modifier.fillMaxWidth().clickable(enabled = !busy) {
                            scope.launch {
                                busy = true; said = null
                                try {
                                    if (storeTap(isInstalled) == StoreTap.ConfirmRemove) {
                                        confirmListing = pkg
                                    } else if (pkg.kind == "llm") preparedLlm = store.service.prepareLlmInstall(pkg.id, pkg.latest)
                                    else if (pkg.kind == "asset") preparedModel = store.service.prepareModelInstall(pkg.id, pkg.latest)
                                    else prepared = store.service.prepareInstall(pkg.id, pkg.latest)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    said = "${pkg.name} could not be ${if (isInstalled) "removed" else "prepared"}: ${failure.message ?: failure::class.simpleName}"
                                }
                                busy = false
                            }
                        }.padding(vertical = 7.dp),
                    ) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(pkg.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (isInstalled) Text("✓", style = TextStyle(fontSize = 18.sp, color = HudInk), modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = "Installed" }.testTag("store-installed-${pkg.id}"))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(pkg.kind.uppercase(), style = hudCaps(9), maxLines = 1)
                            // The publisher is a link: it searches the store for what that publisher offers.
                            pkg.author?.let { who ->
                                Text("  ·  ", style = hudCaps(9))
                                Text(who.uppercase(), style = hudCaps(9, HudInk).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.heightIn(min = 32.dp).clickable(onClickLabel = "Search the store for $who", role = Role.Button) { query = who })
                            }
                            pkg.priceStatus.takeIf { it != "free" }?.let { Text("  ·  " + it.uppercase(), style = hudCaps(9), maxLines = 1) }
                        }
                        pkg.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = storeDim, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
                if (results != null && results.orEmpty().isEmpty()) Text("Nothing found.", style = storeDim)
            }
            }
            if (installed.isNotEmpty() || installedModels.isNotEmpty() || installedLlms.isNotEmpty()) {
                HudCaption("Installed")
                installed.forEach { (id, version) ->
                    Column(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("$id $version", style = storeDim, modifier = Modifier.weight(1f))
                            if (confirmRemove != id) HudAction("Remove", { confirmRemove = id }, tag = "store-remove-package-$id")
                        }
                        if (confirmRemove == id) {
                            Text("Its hives are deleted; its roles stay.", style = storeDim)
                            Row {
                                HudAction("Remove it", {
                                    scope.launch {
                                        said = try {
                                            val hives = store.service.uninstall(id)
                                            "Removed $id ($hives ${if (hives == 1) "hive" else "hives"})."
                                        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { "It could not be removed: ${failure.message ?: failure::class.simpleName}" }
                                        confirmRemove = null
                                        reload++
                                    }
                                }, tag = "store-remove-package-confirm-$id")
                                HudAction("Keep it", { confirmRemove = null }, tag = "store-remove-package-keep-$id")
                            }
                        }
                    }
                }
                installedLlms.forEach { llm ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("${llm.name} ${llm.version}", style = storeDim, modifier = Modifier.weight(1f))
                        HudAction("Remove", { store.service.removeLlm(llm.packageId); reload++ }, tag = "store-remove-llm-${llm.packageId}")
                    }
                }
                installedModels.forEach { (id, version) ->
                    Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("$id $version", style = storeDim, modifier = Modifier.weight(1f))
                        HudAction("Remove", {
                            scope.launch {
                                // A model that is running is stopped first, and its endpoint goes with it.
                                (runStates[id] as? com.hereliesaz.geministrator.providers.gguf.GgufRunState.Running)?.let { running ->
                                    runner?.stop(id)
                                    sources?.let { it.disconnect(running.endpoint.providerId) }
                                }
                                said = try { store.service.removeModel(id); reload++; "Removed $id." } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { "It could not be removed: ${failure.message ?: failure::class.simpleName}" }
                            }
                        }, tag = "store-remove-$id")
                    }
                    // A GGUF model can be run on this phone: llama.cpp in the hidden Linux runtime, answering as a free endpoint of your own.
                    val gguf = modelPackages.firstOrNull { it.packageId == id }?.let { runner?.runnable(it) }
                    if (runner != null && gguf != null) when (val state = runStates[id]) {
                        is com.hereliesaz.geministrator.providers.gguf.GgufRunState.Working -> Text(state.stage.uppercase(), style = hudCaps(9))
                        is com.hereliesaz.geministrator.providers.gguf.GgufRunState.Running -> {
                            Text("RUNNING  ·  ANSWERS AS \"${state.endpoint.name}\"", style = hudCaps(9))
                            HudAction("Stop", {
                                scope.launch {
                                    runner.stop(id)
                                    sources?.let { it.disconnect(state.endpoint.providerId) }
                                    said = "Stopped ${gguf.name}."
                                }
                            }, tag = "store-gguf-stop-$id")
                        }
                        else -> {
                            (state as? com.hereliesaz.geministrator.providers.gguf.GgufRunState.Failed)?.let { Text(it.reason, style = storeDim) }
                            val blocked = runner.unavailableReason()
                            if (blocked != null) Text(blocked, style = storeDim) else HudAction("Run on this phone", {
                                scope.launch {
                                    said = try {
                                        val started = runner.start(gguf)
                                        // The server's key is this run's own; the Source is linked with it, and switched on.
                                        sources?.saveKey?.invoke(started.endpoint.providerId, started.apiKey)
                                        ProviderEnablement.set(started.endpoint.providerId, true)
                                        "${gguf.name} is running. It is now a Source under Evolve › Sources."
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        "${gguf.name} could not be run: ${failure.message ?: failure::class.simpleName}"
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
    if (busy) Text("Working…", style = hudCaps(9))
    said?.let { Text(it, style = storeDim) }
}

private val storeDim: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)

/** What a prepared package says, and the verbs that install it or let it go. */
@Composable
private fun PreparedInstall(prepared: AzphaltPreparedInstall, busy: Boolean, onCancel: () -> Unit, onInstall: (untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit) {
    val plan = prepared.plan
    Text("${plan.name} ${plan.version}", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
    Text(plan.packageKind.uppercase() + if (prepared.localImport) "  ·  FROM A FILE" else "", style = hudCaps(9))
    Text(
        when {
            !plan.signed -> "Not signed. ${plan.trustReason}"
            plan.trusted -> "Signed by a publisher this app trusts."
            else -> "Signed, but not by a publisher this app trusts. ${plan.trustReason}"
        },
        style = storeDim,
    )
    if (plan.publisherChanged) Text("The publisher is not the one this package had before. Install it only if you meant to change who you trust.", style = storeDim)
    val contents = listOfNotNull(
        plan.definitions.size.takeIf { it > 0 }?.let { "$it hive${if (it == 1) "" else "s"}" },
        plan.roles.size.takeIf { it > 0 }?.let { "$it role${if (it == 1) "" else "s"}" },
        plan.fragments.size.takeIf { it > 0 }?.let { "$it fragment${if (it == 1) "" else "s"}" },
    )
    if (contents.isNotEmpty()) Text("It adds: ${contents.joinToString(", ")}.", style = storeDim)
    val asks = approvedPermissions(prepared)
    if (asks.isNotEmpty()) Text("Installing lets it use: ${asks.sorted().joinToString(", ")}.", style = storeDim)
    if (plan.unsupportedHostPermissions.isNotEmpty()) Text("It also asks for ${plan.unsupportedHostPermissions.sorted().joinToString(", ")}, which this app does not grant.", style = storeDim)
    prepared.blockingDependencies.forEach { Text("Needs ${it.dependency.id} first (${it.status.name.lowercase()}).", style = storeDim) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val blocked = prepared.blockingDependencies.isNotEmpty() || busy
        val install = when {
            !plan.trusted -> "Install anyway" to { onInstall(true, plan.publisherChanged) }
            plan.publisherChanged -> "Accept the new publisher" to { onInstall(false, true) }
            else -> "Install" to { onInstall(false, false) }
        }
        if (!blocked) HudAction(install.first, install.second, glyph = HudGlyph.Check, tag = "store-install")
        HudAction("Not now", onCancel, tag = "store-cancel")
    }
}

/** A model package prepared: who signed it, what it brings and how big, and the verbs that install it or let it go. */
@Composable
private fun PreparedModel(prepared: AzphaltPreparedModelInstall, busy: Boolean, onCancel: () -> Unit, onInstall: (untrustedSigner: Boolean, publisherChanged: Boolean) -> Unit) {
    val trust = prepared.verification
    Text("${prepared.detail.name} ${prepared.version}", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
    Text("MODEL" + if (prepared.localImport) "  ·  FROM A FILE" else "", style = hudCaps(9))
    Text(
        when {
            !trust.packageContents.signed -> "Not signed. ${trust.trustReason}"
            trust.trusted -> "Signed by a publisher this app trusts."
            else -> "Signed, but not by a publisher this app trusts. ${trust.trustReason}"
        },
        style = storeDim,
    )
    if (trust.publisherChanged) Text("The publisher is not the one this package had before. Install it only if you meant to change who you trust.", style = storeDim)
    val size = prepared.assets.sumOf { it.byteSize ?: 0L }
    Text("It brings ${prepared.assets.size} file${if (prepared.assets.size == 1) "" else "s"}" + if (size > 0) ", about ${size / 1_000_000} MB." else ".", style = storeDim)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val install = when {
            !trust.trusted -> "Install anyway" to { onInstall(true, trust.publisherChanged) }
            trust.publisherChanged -> "Accept the new publisher" to { onInstall(false, true) }
            else -> "Install" to { onInstall(false, false) }
        }
        if (!busy) HudAction(install.first, install.second, glyph = HudGlyph.Check, tag = "store-install-model")
        HudAction("Not now", onCancel, tag = "store-cancel")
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
    Text("${prepared.detail.name} ${prepared.version}", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
    Text("LANGUAGE MODEL", style = hudCaps(9))
    Text(
        when {
            !trust.packageContents.signed -> "Not signed. ${trust.trustReason}"
            trust.trusted -> "Signed by a publisher this app trusts."
            else -> "Signed, but not by a publisher this app trusts. ${trust.trustReason}"
        },
        style = storeDim,
    )
    if (trust.publisherChanged) Text("The publisher is not the one this package had before. Add it only if you meant to change who you trust.", style = storeDim)
    Text("Your prompts go to ${addressInput?.let { "the address you give" } ?: prepared.endpoint.baseUrl.orEmpty()}.", style = storeDim)
    handling?.let { Text(com.hereliesaz.geministrator.azphalt.describePromptHandling(it.operator, it.prompts, it.modelPinned), style = storeDim) }
    handling?.terms?.takeIf { it.isNotBlank() }?.let { Text("Terms: $it", style = storeDim) }
    if (addressInput != null) HudField(address, { address = it }, addressInput.description ?: "Address (https)", "Language model address")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val inputs = addressInput?.let { mapOf(it.id to address) }.orEmpty()
        val ready = !busy && (addressInput == null || addressInput.optional || address.isNotBlank())
        val install = when {
            !trust.trusted -> "Add anyway" to { onInstall(inputs, true, trust.publisherChanged) }
            trust.publisherChanged -> "Accept the new publisher" to { onInstall(inputs, false, true) }
            else -> "Add" to { onInstall(inputs, false, false) }
        }
        if (ready) HudAction(install.first, install.second, glyph = HudGlyph.Check, tag = "store-install-llm")
        HudAction("Not now", onCancel, tag = "store-cancel")
    }
}

package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpPackageServer
import com.hereliesaz.geministrator.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How many model packages' pages are read at once, and how many pages of listings at most. */
private const val MODEL_READS_AT_ONCE = 6
private const val MAX_MODEL_PAGES = 10

data class AzphaltStoreSnapshot(
    val repository: AzphaltRepositoryIndex,
    val packages: List<AzphaltPackageSummary>,
    val installed: List<InstalledAzphaltWorkflowPackage>,
    val installedModels: List<InstalledAzphaltModelPackage>,
    val updates: List<AzphaltPackageUpdate>,
    val revocations: List<AzphaltRevocation>,
    val installedLlms: List<InstalledStoreLlm> = emptyList(),
)

/** A `kind: "mcp"` package whose servers The Aive can connect to, ready to show what it would connect. */
data class AzphaltPreparedMcpInstall(
    val detail: AzphaltPackageDetail,
    val version: String,
    val verification: AzphaltPackageVerification,
    val connections: List<AzphaltMcpConnection>,
) {
    /** What the keeper is asked to type, each once. */
    val tokenInputs: List<AzphaltLlmInput> get() = connections.mapNotNull(AzphaltMcpConnection::tokenInput).distinctBy(AzphaltLlmInput::id)
}

enum class AzphaltDependencyStatus {
    Satisfied,
    InstallRequired,
    OptionalNotInstalled,
    VersionUnavailable,
    UnsupportedRequiredKind,
    Unavailable,
}

data class AzphaltResolvedDependency(
    val dependency: AzphaltWorkflowDependency,
    val status: AzphaltDependencyStatus,
    val installedVersion: String? = null,
    val selectedVersion: String? = null,
    val packageName: String? = null,
    val packageKind: String? = null,
    val detail: String? = null,
) {
    val blocksInstall: Boolean
        get() = dependency.required && status != AzphaltDependencyStatus.Satisfied
}

data class AzphaltPreparedModelInstall(
    val repositoryUrl: String,
    val detail: AzphaltPackageDetail,
    val version: String,
    val verification: AzphaltPackageVerification,
    val assets: List<AzphaltAssetEntry>,
    val revocationStatusVerified: Boolean = true,
    val localImport: Boolean = false,
)

/** A verified `kind: "llm"` package Aive can call directly, ready to show its disclosure. */
data class AzphaltPreparedLlmInstall(
    val repositoryUrl: String,
    val detail: AzphaltPackageDetail,
    val version: String,
    val verification: AzphaltPackageVerification,
    val llm: AzphaltLlm,
) {
    val endpoint: AzphaltLlmEndpoint get() = requireNotNull(llm.endpoint)
    val keyInput: AzphaltLlmInput? get() = llm.inputs.firstOrNull { it.id == endpoint.authInput }
    val endpointUrlInput: AzphaltLlmInput? get() = llm.endpointUrlInput()
    val connectionCredentialInput: AzphaltLlmInput?
        get() = keyInput ?: llm.inputs.firstOrNull { it.password }
}

data class AzphaltPreparedInstall(
    val repositoryUrl: String,
    val detail: AzphaltPackageDetail,
    val version: String,
    val verification: AzphaltPackageVerification,
    val plan: AzphaltWorkflowInstallPlan,
    val dependencies: List<AzphaltResolvedDependency>,
    val revocationStatusVerified: Boolean = true,
    val localImport: Boolean = false,
) {
    val blockingDependencies: List<AzphaltResolvedDependency>
        get() = dependencies.filter(AzphaltResolvedDependency::blocksInstall)
}

/**
 * Stateful Aive host for the public Azphalt Repository API. Package acquisition, integrity/trust,
 * Aive semantic inspection and persistence remain distinct phases so UI confirmation can sit between
 * them without weakening any check.
 */
class AzphaltStoreService(
    private val repository: AzphaltRepositoryClient,
    private val verifier: AzphaltPackageVerifier,
    private val installer: AzphaltWorkflowPackageInstaller,
    private val installStore: AzphaltInstallStore,
    /** Whose signatures count here: the store's keys (shipped, or as first seen), and the publishers the person trusts. */
    private val trust: AzphaltTrustStore,
    private val modelInstaller: AzphaltModelPackageInstaller? = null,
    private val llmRegistry: StoreLlmProviders = StoreLlmProviders,
    /** Where installed text data packages (the Bisociation seed pack, lexicon) are kept; the device settings when none is given. */
    textAssetStoreOverride: AzphaltTextAssetStore? = null,
    /** Where the servers of an installed `mcp` package are added; null where this host has none, and such packages are then not offered. */
    private val mcpHost: McpHost? = null,
    /** Whether this host can put a `skill` package to use (it runs vendor command-line agents); such packages are not offered where it cannot. */
    private val usesSkills: Boolean = false,
) {
    val textAssetStore: AzphaltTextAssetStore by lazy {
        textAssetStoreOverride ?: SettingsAzphaltTextAssetStore(runCatching { com.russhwolf.settings.Settings() }.getOrElse { com.hereliesaz.geministrator.persistence.InMemorySettings() })
    }
    private val textAssets by lazy { AzphaltTextAssetInstaller(verifier, textAssetStore) }

    /** The keys that came with the app for this repository; null where its keys are kept on first use. */
    private val pinnedKeys = azphaltPinnedKeys(repository.repositoryUrl)

    private var cachedIndex: AzphaltRepositoryIndex? = null
    private val indexMutex = Mutex()

    suspend fun repositoryIndex(refresh: Boolean = false): AzphaltRepositoryIndex {
        return indexMutex.withLock {
            if (!refresh) cachedIndex?.let { return@withLock it }
            repository.index().also { cachedIndex = it }
        }
    }

    /** Checks [bytes] against the keys that count on this device, not against whatever the store names today. */
    private suspend fun verify(bytes: ByteArray): AzphaltPackageVerification =
        verifier.verify(bytes, countedStoreKeys(), trustedPublisherKeys())

    /** Like [verify], for a file opened from the device: with the store out of reach only the person's own publishers count. */
    private suspend fun verifyLocal(bytes: ByteArray): AzphaltPackageVerification =
        verifier.verify(bytes, runCatchingCancellable { countedStoreKeys() }.getOrDefault(emptyList()), trustedPublisherKeys())

    private suspend fun trustedPublisherKeys(): Set<String> = trust.publishers().map(AzphaltTrustedPublisher::publicKey).toSet()

    /**
     * The store's signing keys that count: those it names now and this device holds to. For the official store those are the keys
     * shipped with the app that are for packages; what was kept or accepted on this device is not read. For another repository they are
     * the keys kept when it first named any, or accepted since. A key the store has withdrawn stops counting at once.
     */
    private suspend fun countedStoreKeys(): List<AzphaltSigningKey> {
        val named = repositoryIndex().signingKeys
        if (pinnedKeys != null) {
            val namedKeys = named.map(AzphaltSigningKey::publicKey).toSet()
            return pinnedKeys.filter { it.purpose == AZPHALT_PACKAGE_KEY_PURPOSE && it.publicKey in namedKeys }
        }
        val kept = trust.repositoryKeys(repository.repositoryUrl)
        if (kept == null) {
            if (named.isNotEmpty()) trust.keepRepositoryKeys(repository.repositoryUrl, named)
            return named
        }
        val keptKeys = kept.map(AzphaltSigningKey::publicKey).toSet()
        return named.filter { it.publicKey in keptKeys }
    }

    /** The keys the store names that this device does not hold to, or null when there are none. */
    suspend fun storeKeyChange(): AzphaltStoreKeyChange? {
        val named = repositoryIndex().signingKeys
        val added = if (pinnedKeys != null) {
            // Only a key for packages is worth an update: the app checks nothing with any other.
            val shipped = pinnedKeys.map(AzphaltSigningKey::publicKey).toSet()
            named.filter { it.publicKey !in shipped && (it.purpose == null || it.purpose == AZPHALT_PACKAGE_KEY_PURPOSE) }
        } else {
            val counted = countedStoreKeys().map(AzphaltSigningKey::publicKey).toSet()
            named.filterNot { it.publicKey in counted }
        }
        return added.takeIf { it.isNotEmpty() }?.let { AzphaltStoreKeyChange(it, needsAppUpdate = pinnedKeys != null) }
    }

    /** The person accepts exactly the keys they were shown. Never for the official store, whose keys come with the app. */
    suspend fun acceptStoreKeys(change: AzphaltStoreKeyChange) {
        require(pinnedKeys == null) { "The Azphalt Store's keys come with the app; update the app to get a new one" }
        val kept = trust.repositoryKeys(repository.repositoryUrl).orEmpty()
        trust.keepRepositoryKeys(repository.repositoryUrl, (kept + change.added).distinctBy(AzphaltSigningKey::publicKey))
    }

    suspend fun trustedPublishers(): List<AzphaltTrustedPublisher> = trust.publishers()

    suspend fun forgetPublisher(publicKey: String) = trust.forgetPublisher(publicKey)

    /**
     * Trusts the signer of [verification] from now on, under the name the package gives, and returns the verification as it then stands.
     * [revocationStatusVerified] false keeps the package itself untrusted: who signed it does not say whether it was withdrawn.
     */
    suspend fun trustPublisher(
        verification: AzphaltPackageVerification,
        revocationStatusVerified: Boolean = true,
    ): AzphaltPackageVerification {
        val contents = verification.packageContents
        val key = requireNotNull(contents.signerPublicKey) { "This add-on is not signed, so there is no publisher to trust" }
        trust.trustPublisher(AzphaltTrustedPublisher(key, contents.manifest.author?.takeIf(String::isNotBlank) ?: contents.manifest.name))
        return if (revocationStatusVerified) {
            verification.copy(trusted = true, trustReason = "Signed by a publisher you trust", signerTrusted = true)
        } else {
            verification.copy(signerTrusted = true)
        }
    }

    suspend fun search(
        query: String = "",
        page: Int = 1,
    ): AzphaltPackageSearchResponse {
        val orchestration = repository.search(
            query = query,
            kinds = setOf("workflow", "role"),
            page = page,
        )
        val models = repository.search(
            query = query,
            kinds = setOf("asset"),
            mediaDomains = setOf("model"),
            page = page,
        )
        // Only language models Aive can call directly (§ Direct use); sandbox-only ones are left out.
        val llms = runCatchingCancellable { repository.search(query = query, kinds = setOf("llm"), page = page) }
            .getOrNull()?.packages.orEmpty()
        val servers = if (mcpHost == null) emptyList() else runCatchingCancellable { repository.search(query = query, kinds = setOf("mcp"), page = page) }
            .getOrNull()?.packages.orEmpty()
        val skills = if (!usesSkills) emptyList() else runCatchingCancellable { repository.search(query = query, kinds = setOf("skill"), page = page) }
            .getOrNull()?.packages.orEmpty()
        val packages = (orchestration.packages + models.packages + llms + servers + skills)
            .forShop()
            .distinctBy(AzphaltPackageSummary::id)
        // total and pages are derived from the deduplicated merged list.
        // Summing the two individual totals would overcount packages that appear in both result sets.
        // Pagination is not fully supported for merged results; pages is set to 1 as a safe default.
        return AzphaltPackageSearchResponse(
            packages = packages,
            total = packages.size,
            page = page,
            pages = 1,
        )
    }

    /**
     * The Store's language models that a device can run, each with what it takes. A listing does not say that, so each model package's own page
     * is read; one that cannot be read is left out, and when none can the first failure is thrown.
     */
    suspend fun deviceModels(): List<DeviceModel> {
        val listed = mutableListOf<AzphaltPackageSummary>()
        var page = 1
        do {
            val found = repository.search(kinds = setOf("asset"), mediaDomains = setOf("model"), page = page)
            listed += found.packages
            page++
        } while (page <= found.pages.coerceAtMost(MAX_MODEL_PAGES) && found.packages.isNotEmpty())
        val read = listed.forShop().distinctBy(AzphaltPackageSummary::id).chunked(MODEL_READS_AT_ONCE).flatMap { some ->
            coroutineScope { some.map { async { runCatchingCancellable { repository.detail(it.id) } } }.awaitAll() }
        }
        if (read.isNotEmpty() && read.all { it.isFailure }) read.first().getOrThrow()
        return read.mapNotNull { it.getOrNull()?.let(::deviceModelOf) }
    }

    suspend fun installed(): List<InstalledAzphaltWorkflowPackage> = installStore.all()

    suspend fun installedModels(): List<InstalledAzphaltModelPackage> =
        modelInstaller?.installed().orEmpty()

    fun supportedModelAssetTypes(): Set<String> = modelInstaller?.supportedAssetTypes.orEmpty()

    suspend fun updates(): List<AzphaltPackageUpdate> {
        val local = buildList {
            addAll(
                installStore.all()
                    .filter { it.repositoryUrl == repository.repositoryUrl }
                    .map { AzphaltInstalledPackageRef(it.packageId, it.version) },
            )
            addAll(
                installedModels()
                    .filter { it.repositoryUrl == repository.repositoryUrl }
                    .map { AzphaltInstalledPackageRef(it.packageId, it.version) },
            )
            addAll(
                installedLlms()
                    .filter { it.repositoryUrl == repository.repositoryUrl }
                    .map { AzphaltInstalledPackageRef(it.packageId, it.version) },
            )
            addAll(installedMcp().map { (id, version) -> AzphaltInstalledPackageRef(id, version) })
        }.distinctBy(AzphaltInstalledPackageRef::id)
        return repository.updates(local)
    }

    suspend fun revocations(): List<AzphaltRevocation> = repository.revocations()

    /**
     * Loads everything the Store screen shows. Each phase runs under [storeStep], so a failure is
     * logged with its class and stack and surfaces as an [AzphaltStoreStepException] that names the
     * phase (index, search, installed, revocations) and keeps the original cause.
     */
    suspend fun snapshot(query: String = ""): AzphaltStoreSnapshot {
        val index = storeStep(AzphaltStoreStep.Index) { repositoryIndex() }
        val search = storeStep(AzphaltStoreStep.Search) { search(query) }
        val (localWorkflows, localModels, localLlms) = storeStep(AzphaltStoreStep.Installed) {
            Triple(installed(), installedModels(), installedLlms())
        }
        // Update hints are decoration: a failure is logged by storeStep and the list stays empty.
        val updates = try {
            storeStep(AzphaltStoreStep.Updates) { updates() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: AzphaltStoreStepException) {
            emptyList()
        }
        // Revocations are security state, not optional decoration. Propagate lookup failures instead
        // of rendering a dangerously reassuring empty list.
        val revocations = storeStep(AzphaltStoreStep.Revocations) { revocations() }
        return AzphaltStoreSnapshot(index, search.packages, localWorkflows, localModels, updates, revocations, localLlms)
    }

    /** A text data package downloaded and verified, waiting for the Keeper's choice. Nothing is stored until [installTextAsset]. */
    class PreparedTextAsset(val detail: AzphaltPackageDetail, val version: String, val bytes: ByteArray, val verification: AzphaltPackageVerification)

    suspend fun prepareTextAssetInstall(packageId: String, requestedVersion: String? = null): PreparedTextAsset {
        val detail = repository.detail(packageId)
        require(detail.kind == "asset" || detail.kind == "skill") { "Package ${detail.id} is not an asset or skill package" }
        requireTargetsAive(detail.id, detail.targetApps)
        val version = requestedVersion?.let(AzphaltRepositoryClient::requireVersion) ?: detail.latest ?: detail.version
        requireNotRevoked(detail.id, version)
        val bytes = repository.download(detail.id, version, null)
        val verification = verify(bytes)
        require(verification.packageContents.manifest.id == detail.id) { "Downloaded package id does not match ${detail.id}" }
        require(verification.packageContents.manifest.version == version) { "Downloaded package version does not match $version" }
        return PreparedTextAsset(detail, version, bytes, verification)
    }

    suspend fun installTextAsset(prepared: PreparedTextAsset, allowUntrusted: Boolean = false, allowPublisherChange: Boolean = false): String {
        // Re-checked at the mutation boundary, like every other kind.
        requireNotRevoked(prepared.detail.id, prepared.version)
        return textAssets.install(prepared.bytes, countedStoreKeys(), trustedPublisherKeys(), allowUntrusted, allowPublisherChange)
    }

    suspend fun installedTextAssets(): List<Pair<String, String>> = textAssetStore.installed()

    suspend fun removeTextAsset(packageId: String) = textAssetStore.remove(packageId)

    suspend fun prepareModelInstall(
        packageId: String,
        requestedVersion: String? = null,
        entitlementToken: String? = null,
    ): AzphaltPreparedModelInstall {
        val host = requireNotNull(modelInstaller) { "Model installation is unavailable on this host" }
        val detail = repository.detail(packageId)
        require(detail.kind == "asset") { "Azphalt model package ${detail.id} must be kind asset" }
        requireTargetsAive(detail.id, detail.targetApps)
        val version = requestedVersion?.let(AzphaltRepositoryClient::requireVersion)
            ?: detail.latest
            ?: detail.version
        requireNotRevoked(detail.id, version)
        val bytes = repository.download(detail.id, version, entitlementToken)
        val verification = verify(bytes)
        val manifest = verification.packageContents.manifest
        require(manifest.id == detail.id) { "Downloaded package id ${manifest.id} does not match repository package ${detail.id}" }
        require(manifest.kind == "asset") { "Downloaded model package ${manifest.id} is kind ${manifest.kind}" }
        requireNotDowngrade(manifest.id, host.installed().firstOrNull { it.packageId == manifest.id }?.version, manifest.version)
        require(manifest.version == version) { "Downloaded package version ${manifest.version} does not match requested version $version" }
        requireTargetsAive(manifest.id, manifest.targetApps)
        val compat = azphaltCompatSatisfies(manifest.compat)
        require(compat != null) { "Package ${manifest.id} has invalid Azphalt compat expression ${manifest.compat}" }
        require(compat) { "Package ${manifest.id} requires Azphalt host ${manifest.compat}; Aive implements $AIVE_AZPHALT_API_VERSION" }

        val assets = manifest.assets.orEmpty().filter(AzphaltAssetEntry::isModelAsset)
        require(assets.isNotEmpty()) { "Package ${manifest.id} contains no model assets" }
        val unsupported = assets.map { it.type }.filterNot { supported ->
            host.supportedAssetTypes.any { it.equals(supported, ignoreCase = true) }
        }.distinct()
        require(unsupported.isEmpty()) {
            "This device cannot install model format${if (unsupported.size == 1) "" else "s"} ${unsupported.joinToString()}"
        }
        assets.forEach { validateModelAsset(it, verification.packageContents) }
        return AzphaltPreparedModelInstall(
            repositoryUrl = repository.repositoryUrl,
            detail = detail,
            version = version,
            verification = verification,
            assets = assets,
        )
    }

    suspend fun prepareLocalModelInstall(bytes: ByteArray): AzphaltPreparedModelInstall {
        val verified = verifyLocal(bytes)
        val manifest = verified.packageContents.manifest
        require(manifest.kind == "asset") { "Imported package ${manifest.id} is not a model asset package" }
        requireNotDowngrade(
            manifest.id,
            modelInstaller?.installed()?.firstOrNull { it.packageId == manifest.id }?.version,
            manifest.version,
        )
        requireTargetsAive(manifest.id, manifest.targetApps)

        val revocationResult = runCatchingCancellable { revocations() }
        revocationResult.getOrNull()?.let { known ->
            requireNotRevoked(manifest.id, manifest.version, known)
        }
        val revocationStatusVerified = revocationResult.isSuccess
        val verification = if (revocationStatusVerified) {
            verified
        } else {
            verified.copy(
                trusted = false,
                trustReason = "${verified.trustReason}; could not check whether the Store has withdrawn this version",
            )
        }

        val compat = azphaltCompatSatisfies(manifest.compat)
        require(compat != null) { "Package ${manifest.id} has invalid Azphalt compat expression ${manifest.compat}" }
        require(compat) { "Package ${manifest.id} requires Azphalt host ${manifest.compat}; Aive implements $AIVE_AZPHALT_API_VERSION" }
        val assets = manifest.assets.orEmpty().filter(AzphaltAssetEntry::isModelAsset)
        require(assets.isNotEmpty()) { "Package ${manifest.id} contains no model assets" }
        val host = requireNotNull(modelInstaller) { "Model installation is unavailable on this host" }
        val unsupported = assets.map(AzphaltAssetEntry::type).filterNot { type ->
            host.supportedAssetTypes.any { it.equals(type, ignoreCase = true) }
        }.distinct()
        require(unsupported.isEmpty()) { "This device cannot install model formats ${unsupported.joinToString()}" }
        assets.forEach { validateModelAsset(it, verification.packageContents) }

        val detail = AzphaltPackageDetail(
            id = manifest.id,
            name = manifest.name,
            author = manifest.author,
            description = manifest.description,
            version = manifest.version,
            latest = manifest.version,
            kind = manifest.kind,
            targetApps = manifest.targetApps,
            manifest = manifest,
            versions = listOf(AzphaltPackageVersion(version = manifest.version, size = bytes.size.toLong())),
        )
        return AzphaltPreparedModelInstall(
            repositoryUrl = repository.repositoryUrl,
            detail = detail,
            version = manifest.version,
            verification = verification,
            assets = assets,
            revocationStatusVerified = revocationStatusVerified,
            localImport = true,
        )
    }

    suspend fun installModel(
        prepared: AzphaltPreparedModelInstall,
        nowEpochMillis: Long,
        allowUntrustedSigner: Boolean = false,
        allowPublisherChange: Boolean = false,
    ): InstalledAzphaltModelPackage {
        val host = requireNotNull(modelInstaller) { "Model installation is unavailable on this host" }
        if (prepared.revocationStatusVerified) {
            requireNotRevoked(prepared.detail.id, prepared.version)
        } else {
            require(prepared.localImport && allowUntrustedSigner) {
                "Repository revocation status is unavailable; explicit offline/untrusted approval is required"
            }
        }
        val verification = prepared.verification
        require(!verification.publisherChanged || allowPublisherChange) {
            "Publisher key changed for ${prepared.detail.id}; explicit publisher-change approval is required"
        }
        requireTrustApproved(prepared.detail.id, verification, allowUntrustedSigner)
        val installed = host.install(prepared, nowEpochMillis)
        if (verification.packageContents.signerPublicKey != null &&
            (verification.pinnedPublisherKey == null || allowPublisherChange)
        ) {
            verifier.approvePublisher(verification)
        }
        return installed
    }

    /** Lets an installed workflow or role package go: its hives are deleted, its roles stay; the number of hives deleted. */
    suspend fun uninstall(packageId: String): Int = installer.uninstall(packageId)

    suspend fun removeModel(packageId: String) {
        requireNotNull(modelInstaller) { "Model installation is unavailable on this host" }.remove(packageId)
    }

    fun installedLlms(): List<InstalledStoreLlm> = llmRegistry.all()

    /**
     * Download and verify a `kind: "llm"` package and check that Aive can call it directly: the
     * `endpoint` tier over `openai-chat`. Its setup script is never run.
     */
    suspend fun prepareLlmInstall(
        packageId: String,
        requestedVersion: String? = null,
        entitlementToken: String? = null,
    ): AzphaltPreparedLlmInstall {
        val detail = repository.detail(packageId)
        require(detail.kind == "llm") { "Azphalt language model package ${detail.id} must be kind llm" }
        requireTargetsAive(detail.id, detail.targetApps)
        val version = requestedVersion?.let(AzphaltRepositoryClient::requireVersion)
            ?: detail.latest
            ?: detail.version
        requireNotRevoked(detail.id, version)
        val bytes = repository.download(detail.id, version, entitlementToken)
        val verification = verify(bytes)
        val manifest = verification.packageContents.manifest
        require(manifest.id == detail.id) { "Downloaded package id ${manifest.id} does not match repository package ${detail.id}" }
        require(manifest.kind == "llm") { "Downloaded package ${manifest.id} is kind ${manifest.kind}" }
        requireNotDowngrade(manifest.id, llmRegistry.all().firstOrNull { it.packageId == manifest.id }?.version, manifest.version)
        require(manifest.version == version) { "Downloaded package version ${manifest.version} does not match requested version $version" }
        requireTargetsAive(manifest.id, manifest.targetApps)
        val compat = azphaltCompatSatisfies(manifest.compat)
        require(compat != null) { "Package ${manifest.id} has invalid Azphalt compat expression ${manifest.compat}" }
        require(compat) { "Package ${manifest.id} requires Azphalt host ${manifest.compat}; Aive implements $AIVE_AZPHALT_API_VERSION" }
        require(listOf(manifest.entry, manifest.runtime, manifest.capabilities, manifest.app, manifest.mcp).all { it == null } &&
            manifest.assets.isNullOrEmpty()) { "Language model package ${manifest.id} carries blocks an llm package must not" }
        // The signed manifest decides, not the repository's summary of it.
        val llm = requireNotNull(manifest.llm) { "Package ${manifest.id} has no llm block" }
        llm.directUseProblem()?.let { problem -> throw IllegalArgumentException("${manifest.name} $problem") }
        return AzphaltPreparedLlmInstall(
            repositoryUrl = repository.repositoryUrl,
            detail = detail,
            version = version,
            verification = verification,
            llm = llm,
        )
    }

    /** Record a prepared language model as a provider; linking it (with or without a key) is separate. */
    suspend fun installLlm(
        prepared: AzphaltPreparedLlmInstall,
        nowEpochMillis: Long,
        inputValues: Map<String, String> = emptyMap(),
        allowUntrustedSigner: Boolean = false,
        allowPublisherChange: Boolean = false,
    ): InstalledStoreLlm {
        requireNotRevoked(prepared.detail.id, prepared.version)
        val verification = prepared.verification
        require(!verification.publisherChanged || allowPublisherChange) {
            "Publisher key changed for ${prepared.detail.id}; explicit publisher-change approval is required"
        }
        // An llm package's baseUrl later receives the user's API key: an unsigned or untrusted
        // manifest must never get there without explicit approval.
        requireTrustApproved(prepared.detail.id, verification, allowUntrustedSigner)
        val manifest = verification.packageContents.manifest
        val endpoint = prepared.endpoint
        val handling = requireNotNull(prepared.llm.dataHandling)
        val endpointUrl = resolveDirectEndpointUrl(prepared, inputValues)
        val installed = InstalledStoreLlm(
            packageId = manifest.id,
            version = manifest.version,
            repositoryUrl = prepared.repositoryUrl,
            name = manifest.name,
            description = manifest.description,
            baseUrl = endpointUrl,
            defaultModel = endpoint.defaultModel.orEmpty(),
            protocols = endpoint.protocols,
            auth = endpoint.auth,
            keyLabel = prepared.connectionCredentialInput?.description,
            prompts = handling.prompts,
            modelPinned = handling.modelPinned,
            operator = handling.operator,
            terms = handling.terms,
            installedAtEpochMillis = nowEpochMillis,
        )
        llmRegistry.put(installed)
        if (verification.packageContents.signerPublicKey != null &&
            (verification.pinnedPublisherKey == null || allowPublisherChange)
        ) {
            verifier.approvePublisher(verification)
        }
        return installed
    }

    fun removeLlm(packageId: String) = llmRegistry.remove(packageId)

    /** The installed `mcp` packages, id and version, read from the servers they brought. */
    fun installedMcp(): List<Pair<String, String>> =
        mcpHost?.servers?.value.orEmpty().mapNotNull { server -> server.packageId?.let { id -> server.packageVersion?.let { id to it } } }.distinctBy { it.first }

    /** Downloads and verifies a `kind: "mcp"` package and reads what it would connect. Nothing is contacted or added until [installMcp]. */
    suspend fun prepareMcpInstall(packageId: String, requestedVersion: String? = null): AzphaltPreparedMcpInstall {
        requireNotNull(mcpHost) { "MCP servers are unavailable on this host" }
        val detail = repository.detail(packageId)
        require(detail.kind == "mcp") { "Azphalt package ${detail.id} must be kind mcp" }
        requireTargetsAive(detail.id, detail.targetApps)
        val version = requestedVersion?.let(AzphaltRepositoryClient::requireVersion) ?: detail.latest ?: detail.version
        requireNotRevoked(detail.id, version)
        val verification = verify(repository.download(detail.id, version, null))
        val manifest = verification.packageContents.manifest
        require(manifest.id == detail.id) { "Downloaded package id ${manifest.id} does not match repository package ${detail.id}" }
        require(manifest.version == version) { "Downloaded package version ${manifest.version} does not match requested version $version" }
        requireNotDowngrade(manifest.id, installedMcp().firstOrNull { it.first == manifest.id }?.second, manifest.version)
        requireTargetsAive(manifest.id, manifest.targetApps)
        require(azphaltCompatSatisfies(manifest.compat) == true) {
            "Package ${manifest.id} requires Azphalt host ${manifest.compat}; Aive implements $AIVE_AZPHALT_API_VERSION"
        }
        return AzphaltPreparedMcpInstall(detail, version, verification, AzphaltMcpPackages.connections(manifest))
    }

    /** Adds the prepared package's servers, with the tokens typed for its inputs. Each still asks before its tools run. */
    suspend fun installMcp(
        prepared: AzphaltPreparedMcpInstall,
        inputValues: Map<String, String> = emptyMap(),
        allowUntrustedSigner: Boolean = false,
        allowPublisherChange: Boolean = false,
    ) {
        val host = requireNotNull(mcpHost) { "MCP servers are unavailable on this host" }
        requireNotRevoked(prepared.detail.id, prepared.version)
        val verification = prepared.verification
        require(!verification.publisherChanged || allowPublisherChange) {
            "Publisher key changed for ${prepared.detail.id}; explicit publisher-change approval is required"
        }
        requireTrustApproved(prepared.detail.id, verification, allowUntrustedSigner)
        val manifest = verification.packageContents.manifest
        val servers = prepared.connections.map { connection ->
            val token = connection.tokenInput?.let { input ->
                inputValues[input.id]?.trim().orEmpty().also { require(it.isNotEmpty() || input.optional) { "${input.description ?: input.id} is required" } }
            }
            val name = if (prepared.connections.size == 1) manifest.name else "${manifest.name} (${connection.id})"
            McpPackageServer(name.take(80), connection.url, token)
        }
        host.addPackageServers(manifest.id, manifest.version, servers)
        if (verification.packageContents.signerPublicKey != null && (verification.pinnedPublisherKey == null || allowPublisherChange)) {
            verifier.approvePublisher(verification)
        }
    }

    suspend fun removeMcp(packageId: String) {
        requireNotNull(mcpHost) { "MCP servers are unavailable on this host" }.removePackageServers(packageId)
    }

    private fun requireTrustApproved(
        packageId: String,
        verification: AzphaltPackageVerification,
        allowUntrustedSigner: Boolean,
    ) {
        require(verification.trusted || allowUntrustedSigner) {
            if (verification.packageContents.signed) {
                "Signed package publisher is not trusted: ${verification.trustReason}"
            } else {
                "Package $packageId is unsigned; explicit untrusted-install approval is required"
            }
        }
    }

    private fun resolveDirectEndpointUrl(
        prepared: AzphaltPreparedLlmInstall,
        inputValues: Map<String, String>,
    ): String {
        val endpoint = prepared.endpoint
        val raw = prepared.endpointUrlInput?.let { input ->
            inputValues[input.id]?.trim().orEmpty().also { value ->
                require(value.isNotBlank() || input.optional) { "${input.description ?: input.id} is required" }
            }
        }?.takeIf(String::isNotBlank) ?: endpoint.baseUrl.orEmpty().trim()
        require(raw.startsWith("https://", ignoreCase = true)) {
            "Language model endpoint must use HTTPS"
        }
        require('@' !in raw.substringAfter("https://").substringBefore('/')) {
            "Language model endpoint URL must not contain embedded credentials"
        }
        return raw.trimEnd('/')
    }

    suspend fun prepareInstall(
        packageId: String,
        requestedVersion: String? = null,
        entitlementToken: String? = null,
        allowDowngrade: Boolean = false,
    ): AzphaltPreparedInstall {
        val detail = repository.detail(packageId)
        require(detail.kind == "workflow" || detail.kind == "role") {
            "Aive Store installs workflow and role packages; ${detail.id} is kind ${detail.kind}"
        }
        requireTargetsAive(detail.id, detail.targetApps)
        val version = requestedVersion?.let(AzphaltRepositoryClient::requireVersion)
            ?: detail.latest
            ?: detail.version
        requireNotRevoked(detail.id, version)
        val bytes = repository.download(detail.id, version, entitlementToken)
        val verification = verify(bytes)
        val manifest = verification.packageContents.manifest
        require(manifest.id == detail.id) {
            "Downloaded package id ${manifest.id} does not match repository package ${detail.id}"
        }
        require(manifest.kind == detail.kind) {
            "Downloaded package kind ${manifest.kind} does not match repository package kind ${detail.kind}"
        }
        require(manifest.version == version) {
            "Downloaded package version ${manifest.version} does not match requested version $version"
        }
        val compat = azphaltCompatSatisfies(manifest.compat)
        require(compat != null) { "Package ${manifest.id} has invalid Azphalt compat expression ${manifest.compat}" }
        require(compat) {
            "Package ${manifest.id} requires Azphalt host ${manifest.compat}; Aive implements $AIVE_AZPHALT_API_VERSION"
        }
        if (!allowDowngrade) requireNotDowngrade(manifest.id, installStore.get(manifest.id)?.version, manifest.version)
        val plan = installer.inspect(verification)
        val dependencies = resolveDependencies(plan.dependencies)
        return AzphaltPreparedInstall(
            repositoryUrl = repository.repositoryUrl,
            detail = detail,
            version = version,
            verification = verification,
            plan = plan,
            dependencies = dependencies,
        )
    }

    /**
     * Prepare a package supplied by the host (for example Android ACTION_VIEW/ACTION_SEND) without
     * bypassing Store verification. The store's signing keys are used when reachable; an offline
     * import remains cryptographically verified but is presented as untrusted for explicit approval.
     */
    suspend fun prepareLocalInstall(bytes: ByteArray): AzphaltPreparedInstall {
        val verified = verifyLocal(bytes)
        val manifest = verified.packageContents.manifest
        requireNotDowngrade(manifest.id, installStore.get(manifest.id)?.version, manifest.version)
        val revocationResult = runCatchingCancellable { revocations() }
        revocationResult.getOrNull()?.let { known ->
            requireNotRevoked(manifest.id, manifest.version, known)
        }
        val revocationStatusVerified = revocationResult.isSuccess
        val verification = if (revocationStatusVerified) {
            verified
        } else {
            verified.copy(
                trusted = false,
                trustReason = "${verified.trustReason}; could not check whether the Store has withdrawn this version",
            )
        }
        require(manifest.kind == "workflow" || manifest.kind == "role") {
            "Aive Store installs workflow and role packages; ${manifest.id} is kind ${manifest.kind}"
        }
        requireTargetsAive(manifest.id, manifest.targetApps)
        val compat = azphaltCompatSatisfies(manifest.compat)
        require(compat != null) { "Package ${manifest.id} has invalid Azphalt compat expression ${manifest.compat}" }
        require(compat) {
            "Package ${manifest.id} requires Azphalt host ${manifest.compat}; Aive implements $AIVE_AZPHALT_API_VERSION"
        }
        val plan = installer.inspect(verification)
        val dependencies = resolveDependencies(plan.dependencies)
        val detail = AzphaltPackageDetail(
            id = manifest.id,
            name = manifest.name,
            author = manifest.author,
            description = manifest.description,
            version = manifest.version,
            latest = manifest.version,
            kind = manifest.kind,
            targetApps = manifest.targetApps,
            manifest = manifest,
            versions = listOf(
                AzphaltPackageVersion(
                    version = manifest.version,
                    size = bytes.size.toLong(),
                ),
            ),
        )
        return AzphaltPreparedInstall(
            repositoryUrl = repository.repositoryUrl,
            detail = detail,
            version = manifest.version,
            verification = verification,
            plan = plan,
            dependencies = dependencies,
            revocationStatusVerified = revocationStatusVerified,
            localImport = true,
        )
    }

    suspend fun install(
        prepared: AzphaltPreparedInstall,
        approvedHostPermissions: Set<String>,
        nowEpochMillis: Long,
        allowUntrustedSigner: Boolean = false,
        allowPublisherChange: Boolean = false,
    ): InstalledAzphaltWorkflowPackage {
        if (prepared.revocationStatusVerified) {
            // Re-check at the mutation boundary so a revocation published after preparation wins.
            requireNotRevoked(prepared.plan.packageId, prepared.version)
        } else {
            require(prepared.localImport && allowUntrustedSigner) {
                "Repository revocation status is unavailable; explicit offline/untrusted approval is required"
            }
        }
        val currentDependencies = resolveDependencies(prepared.plan.dependencies)
        val blockers = currentDependencies.filter(AzphaltResolvedDependency::blocksInstall)
        require(blockers.isEmpty()) {
            "Required Azphalt dependencies are unresolved: " + blockers.joinToString { dependency ->
                val range = dependency.dependency.version?.let { " $it" }.orEmpty()
                "${dependency.dependency.id}$range (${dependency.status.name})"
            }
        }
        return installer.install(
            plan = prepared.plan,
            repositoryUrl = prepared.repositoryUrl,
            approvedHostPermissions = approvedHostPermissions,
            nowEpochMillis = nowEpochMillis,
            allowUntrustedSigner = allowUntrustedSigner,
            allowPublisherChange = allowPublisherChange,
        )
    }

    suspend fun resolveDependencies(
        dependencies: List<AzphaltWorkflowDependency>,
    ): List<AzphaltResolvedDependency> {
        if (dependencies.isEmpty()) return emptyList()
        val installedById = installStore.all().associateBy(InstalledAzphaltWorkflowPackage::packageId)
        return dependencies.map { dependency ->
            val local = installedById[dependency.id]
            if (local != null && dependencyVersionSatisfies(local.version, dependency.version)) {
                return@map AzphaltResolvedDependency(
                    dependency = dependency,
                    status = AzphaltDependencyStatus.Satisfied,
                    installedVersion = local.version,
                    selectedVersion = local.version,
                )
            }

            val detail = runCatchingCancellable { repository.detail(dependency.id) }.getOrElse { failure ->
                return@map AzphaltResolvedDependency(
                    dependency = dependency,
                    status = if (dependency.required) AzphaltDependencyStatus.Unavailable else AzphaltDependencyStatus.OptionalNotInstalled,
                    installedVersion = local?.version,
                    detail = failure.message,
                )
            }
            val candidate = selectDependencyVersion(detail, dependency.version)
            if (candidate == null) {
                return@map AzphaltResolvedDependency(
                    dependency = dependency,
                    status = if (dependency.required) AzphaltDependencyStatus.VersionUnavailable else AzphaltDependencyStatus.OptionalNotInstalled,
                    installedVersion = local?.version,
                    packageName = detail.name,
                    packageKind = detail.kind,
                    detail = "No repository version satisfies ${dependency.version ?: "the requested version"}",
                )
            }
            if (detail.kind != "workflow") {
                return@map AzphaltResolvedDependency(
                    dependency = dependency,
                    status = if (dependency.required) AzphaltDependencyStatus.UnsupportedRequiredKind else AzphaltDependencyStatus.OptionalNotInstalled,
                    installedVersion = local?.version,
                    selectedVersion = candidate,
                    packageName = detail.name,
                    packageKind = detail.kind,
                    detail = "Dependency retains its own ${detail.kind} host lifecycle and cannot be folded into a workflow install",
                )
            }
            AzphaltResolvedDependency(
                dependency = dependency,
                status = if (dependency.required) AzphaltDependencyStatus.InstallRequired else AzphaltDependencyStatus.OptionalNotInstalled,
                installedVersion = local?.version,
                selectedVersion = candidate,
                packageName = detail.name,
                packageKind = detail.kind,
            )
        }
    }

    private fun requireTargetsAive(packageId: String, targetApps: List<String>) {
        require(targetApps.isEmpty() || AIVE_AZPHALT_HOST_ID in targetApps) {
            "Package $packageId does not target The Aive"
        }
    }

    private fun validateModelAsset(asset: AzphaltAssetEntry, pkg: VerifiedAzphaltPackage) {
        require(asset.type.isNotBlank()) { "Model asset type must not be blank" }
        if (asset.files.isNotEmpty()) {
            asset.files.forEach { member ->
                val bundled = member.path?.takeIf(String::isNotBlank)
                val remote = member.remoteUrl?.takeIf(String::isNotBlank)
                require((bundled == null) != (remote == null)) {
                    "Model member ${member.name} must declare exactly one of path or remoteUrl"
                }
                if (bundled != null) {
                    require(bundled in pkg.payload) { "Bundled model member $bundled is missing" }
                } else {
                    require(remote!!.startsWith("https://", ignoreCase = true)) { "Remote model member must use HTTPS" }
                    requireSha256(member.checksum, member.name)
                }
            }
        } else {
            val bundled = asset.path.takeIf(String::isNotBlank)
            val remote = asset.remoteUrl?.takeIf(String::isNotBlank)
            require((bundled == null) != (remote == null)) {
                "Model asset ${asset.role ?: asset.type} must declare exactly one of path or remoteUrl"
            }
            if (bundled != null) {
                require(bundled in pkg.payload) { "Bundled model asset $bundled is missing" }
            } else {
                require(remote!!.startsWith("https://", ignoreCase = true)) { "Remote model asset must use HTTPS" }
                requireSha256(asset.checksum, asset.role ?: asset.type)
            }
        }
    }

    private fun requireSha256(value: String?, label: String) {
        require(azphaltSha256Hex(value) != null) {
            "Remote model $label requires a sha256-<hex> checksum"
        }
    }

    private suspend fun requireNotRevoked(packageId: String, version: String) {
        requireNotRevoked(packageId, version, revocations())
    }

    private fun requireNotRevoked(
        packageId: String,
        version: String,
        knownRevocations: List<AzphaltRevocation>,
    ) {
        val revocation = knownRevocations.firstOrNull { it.id == packageId && it.version == version }
        require(revocation == null) {
            buildString {
                append("Azphalt package ")
                append(packageId)
                append('@')
                append(version)
                append(" is revoked")
                revocation?.reason?.takeIf(String::isNotBlank)?.let { append(": ").append(it) }
            }
        }
    }

    private fun selectDependencyVersion(detail: AzphaltPackageDetail, requirement: String?): String? {
        val versions = buildList {
            detail.latest?.let(::add)
            add(detail.version)
            detail.versions.filterNot(AzphaltPackageVersion::yanked).forEach { add(it.version) }
        }.distinct()
        return versions
            .mapNotNull { version -> ParsedSemVer.parse(version)?.let { parsed -> version to parsed } }
            .filter { (version, _) -> dependencyVersionSatisfies(version, requirement) }
            .maxByOrNull { it.second }
            ?.first
    }
}

private data class ParsedSemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<ParsedSemVer> {
    override fun compareTo(other: ParsedSemVer): Int =
        compareValuesBy(this, other, ParsedSemVer::major, ParsedSemVer::minor, ParsedSemVer::patch)

    companion object {
        fun parse(raw: String): ParsedSemVer? {
            val numeric = raw.trim().substringBefore('-').substringBefore('+')
            val parts = numeric.split('.')
            if (parts.isEmpty() || parts.size > 3) return null
            val values = parts.map { it.toIntOrNull() ?: return null }
            return ParsedSemVer(values[0], values.getOrElse(1) { 0 }, values.getOrElse(2) { 0 })
        }
    }
}

/** Small dependency matcher: exact/bare semver plus single comparator requirements used by Azphalt workflows. */
internal fun dependencyVersionSatisfies(version: String, requirement: String?): Boolean {
    if (requirement.isNullOrBlank()) return true
    val actual = ParsedSemVer.parse(version) ?: return false
    val expression = requirement.trim()
    val match = Regex("^(>=|>|<=|<|=)?\\s*([0-9]+(?:\\.[0-9]+){0,2})$").matchEntire(expression) ?: return false
    val required = ParsedSemVer.parse(match.groupValues[2]) ?: return false
    val comparison = actual.compareTo(required)
    return when (match.groupValues[1].ifEmpty { "=" }) {
        ">=" -> comparison >= 0
        ">" -> comparison > 0
        "<=" -> comparison <= 0
        "<" -> comparison < 0
        "=" -> comparison == 0
        else -> false
    }
}

/** Dotted numeric core of a version ("1.2.3-rc1+b" -> [1,2,3]), or null when it is not numeric. */
internal fun azphaltVersionCore(version: String): List<Int>? =
    version.substringBefore('+').substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }

/**
 * Orders two versions: the numeric core first, then a pre-release ("1.0.0-rc1") ranks below the plain
 * release, and pre-release identifiers compare numerically when both are numbers, else as text.
 * Null when either is not a dotted numeric version.
 */
internal fun compareAzphaltVersions(a: String, b: String): Int? {
    val left = azphaltVersionCore(a) ?: return null
    val right = azphaltVersionCore(b) ?: return null
    for (i in 0 until maxOf(left.size, right.size)) {
        val c = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
        if (c != 0) return c
    }
    val preA = a.substringBefore('+').substringAfter('-', "")
    val preB = b.substringBefore('+').substringAfter('-', "")
    if (preA.isEmpty() || preB.isEmpty()) return preA.isEmpty().compareTo(preB.isEmpty())
    val ia = preA.split('.')
    val ib = preB.split('.')
    for (i in 0 until minOf(ia.size, ib.size)) {
        val x = ia[i]
        val y = ib[i]
        val nx = x.toIntOrNull()
        val ny = y.toIntOrNull()
        val c = when {
            nx != null && ny != null -> nx.compareTo(ny)
            nx != null -> -1
            ny != null -> 1
            else -> x.compareTo(y)
        }
        if (c != 0) return c
    }
    return ia.size.compareTo(ib.size)
}

/**
 * An older package must not silently replace a newer installed one (a replayed old signed package would
 * reinstate a fixed vulnerability). A version that cannot be read as a version is not an upgrade of an
 * installed one; when the installed version itself cannot be read there is nothing to compare against.
 */
internal fun requireNotDowngrade(packageId: String, installed: String?, incoming: String) {
    if (installed == null) return
    if (azphaltVersionCore(installed) == null) return
    val order = compareAzphaltVersions(installed, incoming)
        ?: throw IllegalArgumentException("$packageId $incoming is not a readable version, so it cannot replace the installed $installed")
    if (order > 0) throw IllegalArgumentException("$packageId $incoming is older than the installed $installed; downgrades need explicit approval")
}

package com.hereliesaz.geministrator.azphalt

import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Installed text of a non-model `asset` package (the Bisociation seed pack and lexicon, docs/Bisociation.md): plain TSV or Markdown that the
 * app reads as data, never runs. Kept per package id as path -> text on the device.
 */
interface AzphaltTextAssetStore {
    suspend fun put(packageId: String, version: String, files: Map<String, String>)
    suspend fun files(packageId: String): Map<String, String>
    suspend fun version(packageId: String): String?
    suspend fun remove(packageId: String)
    /** Every installed package id with its version. */
    suspend fun installed(): List<Pair<String, String>>
}

class SettingsAzphaltTextAssetStore(private val settings: Settings) : AzphaltTextAssetStore {
    private val mutex = Mutex()
    private val json = Json
    private val serializer = MapSerializer(String.serializer(), String.serializer())

    override suspend fun put(packageId: String, version: String, files: Map<String, String>) = mutex.withLock {
        settings.putString("$PREFIX$packageId.files", json.encodeToString(serializer, files))
        settings.putString("$PREFIX$packageId.version", version)
        indexPut(packageId, version)
    }

    override suspend fun files(packageId: String): Map<String, String> = mutex.withLock {
        settings.getStringOrNull("$PREFIX$packageId.files")?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
    }

    override suspend fun version(packageId: String): String? = mutex.withLock { settings.getStringOrNull("$PREFIX$packageId.version") }

    override suspend fun remove(packageId: String) = mutex.withLock {
        settings.remove("$PREFIX$packageId.files")
        settings.remove("$PREFIX$packageId.version")
        indexPut(packageId, null)
    }

    override suspend fun installed(): List<Pair<String, String>> = mutex.withLock {
        (settings.getStringOrNull(INDEX)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()).toList()
    }

    private fun indexPut(packageId: String, version: String?) {
        val now = settings.getStringOrNull(INDEX)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty().toMutableMap()
        if (version == null) now.remove(packageId) else now[packageId] = version
        settings.putString(INDEX, json.encodeToString(serializer, now))
    }

    private companion object { const val INDEX = "azphalt.textasset.index"; const val PREFIX = "azphalt.textasset." }
}

/**
 * Installs a verified non-model `asset` package, or a `skill` package ([AzphaltSkillPackages]), as text. Integrity and signature are the existing verifier's ([AzphaltPackageVerifier.verify]:
 * every file's digest, no unlisted payload, the Ed25519 signature and the trust chain); a mismatch throws and nothing is stored. Beyond that:
 * the package targets The Aive and its compat is satisfied, every listed asset is a bundled text file (`.tsv`, `.md`, `.txt`) within the size
 * bounds, a model package is refused (it has its own installer), an older version never replaces a newer one, and a package that is not
 * signed by a trusted publisher is refused unless the caller says it is allowed.
 */
class AzphaltTextAssetInstaller(
    private val verifier: AzphaltPackageVerifier,
    private val store: AzphaltTextAssetStore,
) {
    suspend fun install(
        bytes: ByteArray,
        trustedKeys: Collection<AzphaltSigningKey> = emptyList(),
        allowUntrusted: Boolean = false,
        allowPublisherChange: Boolean = false,
    ): String {
        val verification = verifier.verify(bytes, trustedKeys)
        val manifest = verification.packageContents.manifest
        require(manifest.kind == "asset" || manifest.kind == "skill") { "Package ${manifest.id} is not an asset or skill package" }
        require(manifest.targetApps.isEmpty() || AIVE_AZPHALT_HOST_ID in manifest.targetApps) { "Package ${manifest.id} does not target The Aive" }
        val compat = azphaltCompatSatisfies(manifest.compat)
        require(compat == true) { "Package ${manifest.id} has an unusable compat expression or needs a newer host" }
        require(verification.trusted || allowUntrusted) { "Package ${manifest.id} is not signed by a trusted publisher: ${verification.trustReason}" }
        require(!verification.publisherChanged || allowPublisherChange) { "Package ${manifest.id} is signed by a different publisher than before" }
        val files = if (manifest.kind == "skill") AzphaltSkillPackages.files(verification.packageContents) else assetFiles(verification.packageContents)
        val installed = store.version(manifest.id)
        require(installed == null || compareVersions(manifest.version, installed) >= 0) { "Package ${manifest.id} $installed is already installed and newer" }
        store.put(manifest.id, manifest.version, files)
        if (allowPublisherChange) verifier.approvePublisher(verification)
        return manifest.id
    }

    private fun assetFiles(contents: VerifiedAzphaltPackage): Map<String, String> {
        val manifest = contents.manifest
        val assets = manifest.assets.orEmpty()
        require(assets.isNotEmpty() && assets.size <= MAX_FILES) { "Package ${manifest.id} lists no assets or too many" }
        val files = LinkedHashMap<String, String>()
        for (asset in assets) {
            require(asset.type.isBlank() || asset.type.lowercase() in AZPHALT_TEXT_ASSET_TYPES) {
                "Asset ${asset.path} has type ${asset.type}; only text data is installed here"
            }
            require(asset.remoteUrl == null && asset.files.isEmpty() && asset.path.isNotBlank()) { "Asset ${asset.path} must be one bundled file" }
            require(TEXT_EXTENSIONS.any { asset.path.endsWith(it, ignoreCase = true) }) { "Asset ${asset.path} is not a text file" }
            val data = requireNotNull(contents.payload[asset.path]) { "Asset ${asset.path} is missing" }
            require(data.size <= MAX_FILE_BYTES) { "Asset ${asset.path} is larger than $MAX_FILE_BYTES bytes" }
            files[asset.path] = data.decodeToString()
        }
        return files
    }

    private fun compareVersions(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    companion object {
        const val MAX_FILES = 16
        const val MAX_FILE_BYTES = 512 * 1024
        private val TEXT_EXTENSIONS = listOf(".tsv", ".md", ".txt")
    }
}

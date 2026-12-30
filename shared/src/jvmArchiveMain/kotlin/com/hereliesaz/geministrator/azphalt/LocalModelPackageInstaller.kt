package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.inference.InferenceModelDescriptor
import com.hereliesaz.geministrator.inference.LiteRtLmContainer
import com.hereliesaz.geministrator.inference.SettingsInferenceStateStore
import com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlm
import com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlms
import com.hereliesaz.geministrator.providers.lfm.LfmModelProfile
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Where the list of installed model packages is kept, as one text; the installer reads and writes it. */
interface InstalledModelRecords {
    fun read(): String?

    /** False when it could not be saved. */
    fun write(text: String): Boolean

    /** Keeps [text], a list that could not be read, beside the list: overwriting it would orphan every installed model. */
    fun setAside(text: String)
}

/** The list in a file of its own, replaced whole. */
class FileInstalledModelRecords(private val file: File) : InstalledModelRecords {
    override fun read(): String? = file.takeIf(File::isFile)?.readText()

    override fun write(text: String): Boolean = runCatching {
        file.absoluteFile.parentFile.mkdirs()
        val next = File(file.path + ".new")
        next.writeText(text)
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }.isSuccess

    override fun setAside(text: String) {
        runCatching { File(file.path + ".corrupt").writeText(text) }
    }
}

/** Fetches a file whose SHA-256 (and, when the package says it, size) is known; the platform's resumable downloader. */
fun interface VerifiedModelDownload {
    suspend fun fetch(url: String, output: File, sha256: String, size: Long?): File
}

/**
 * Installs the model packages of the Store on this device, the same way on a phone and on a computer: every file is downloaded and its digest
 * checked, or taken from the package, in a folder of its own; each is checked to be what its type says; and only then does the folder take the
 * place of the version before it, which comes back when anything after that fails.
 */
class LocalModelPackageInstaller(
    /** Holds a folder for each package, and in it one for its version. */
    private val root: File,
    private val records: InstalledModelRecords,
    private val download: VerifiedModelDownload,
    /** Ends each runtime's name where the models are registered: `android`, `desktop`. */
    private val platform: String,
    override val supportedAssetTypes: Set<String>,
    /** Opens an ONNX model to see that it loads; null where the app runs none from the Store. */
    private val checkOnnx: ((File) -> Unit)? = null,
    /** Whether a `model` asset that names this runtime (null when it names none) can be run here. */
    private val hasRuntime: (String?) -> Boolean = { true },
    /** Lets go of a package's model where it is loaded or running, before its files are replaced or removed (Windows deletes no file that is in use). */
    private val release: suspend (packageId: String) -> Unit,
    private val inferenceState: SettingsInferenceStateStore = SettingsInferenceStateStore.createDurable(),
) : AzphaltModelPackageInstaller {
    private val installMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun installed(): List<InstalledAzphaltModelPackage> = withContext(Dispatchers.IO) {
        readInstalled()
    }

    override suspend fun install(
        prepared: AzphaltPreparedModelInstall,
        nowEpochMillis: Long,
    ): InstalledAzphaltModelPackage = installMutex.withLock { withContext(Dispatchers.IO) {
        // Said before anything is downloaded.
        require(prepared.assets.none { it.type.equals("model", ignoreCase = true) && !hasRuntime(declaredRuntime(it)) }) { NO_RUNTIME }
        val packageId = prepared.detail.id
        val packageSegment = safeSegment(packageId)
        val versionSegment = safeSegment(prepared.version)
        val packageRoot = File(root, packageSegment)
        val finalDir = File(packageRoot, versionSegment)
        val backupDir = File(packageRoot, "$versionSegment.previous")
        val staging = File(File(root, ".staging"), "$packageSegment-$versionSegment")
        staging.deleteRecursively()
        check(staging.mkdirs() || staging.isDirectory) { "Could not create model staging directory" }
        roomProblem(downloadBytes(prepared.assets), staging.usableSpace)?.let { problem ->
            staging.deleteRecursively()
            throw IllegalStateException(problem)
        }

        val previous = readInstalled().firstOrNull { it.packageId == packageId }
        val previousDescriptors = previous?.files.orEmpty().mapNotNull { inferenceState.model(it.logicalModelId) }
        val installedArtifacts = mutableListOf<InstalledAzphaltModelFile>()
        val descriptors = mutableListOf<InferenceModelDescriptor>()

        var backedUp = false
        var touchedFinal = false
        try {
            prepared.assets.forEachIndexed { index, asset ->
                val assetDir = File(staging, "asset-$index")
                check(assetDir.mkdirs() || assetDir.isDirectory) { "Could not create model asset directory" }
                val files = materializeAsset(prepared, asset, assetDir)
                val backend = validateAndResolveBackend(asset, files)
                val logicalModelId = buildLogicalModelId(packageId, asset, index)
                val artifactTarget = when {
                    backend == backendId(SHERPA) || backend == backendId(VOSK) -> assetDir
                    (backend == GENERIC || backend == GGUF) && files.size > 1 -> assetDir
                    else -> choosePrimaryFile(asset, files)
                }
                val releaseDigest = aggregateDigest(files)
                val relativePath = when {
                    artifactTarget == assetDir -> "$packageSegment/$versionSegment/asset-$index"
                    else -> "$packageSegment/$versionSegment/asset-$index/${artifactTarget.name}"
                }

                installedArtifacts += InstalledAzphaltModelFile(
                    logicalModelId = logicalModelId,
                    type = asset.type.lowercase(),
                    role = asset.role,
                    relativePath = relativePath,
                    sha256 = releaseDigest,
                    byteSize = files.sumOf { it.file.length() },
                )

                val finalArtifactPath = File(root, relativePath).absolutePath
                descriptors += InferenceModelDescriptor(
                    logicalModelId = logicalModelId,
                    baseModelId = packageId,
                    backend = backend,
                    artifactPath = finalArtifactPath,
                    metadataJson = json.encodeToString(AzphaltAssetEntry.serializer(), asset),
                    capabilities = buildSet {
                        add("local-model")
                        add("azphalt")
                        add("azphalt-package:$packageId")
                        add("azphalt-version:${prepared.version}")
                        add("asset-type:${asset.type.lowercase()}")
                        asset.role?.takeIf(String::isNotBlank)?.let { add("role:$it") }
                        asset.requirements?.jsonObject?.get("runtime")?.jsonPrimitive?.content
                            ?.takeIf(String::isNotBlank)?.let { add("runtime:$it") }
                        asset.requirements?.jsonObject?.get("quantization")?.jsonPrimitive?.content
                            ?.takeIf(String::isNotBlank)?.let { add("quantization:$it") }
                    },
                    releaseDigest = releaseDigest,
                )
            }

            packageRoot.mkdirs()
            backupDir.deleteRecursively()
            release(packageId)
            if (finalDir.exists()) {
                check(finalDir.renameTo(backupDir)) { "Could not stage previous installed model version for replacement" }
                backedUp = true
            }
            // From here finalDir is this run's own (new or replacing), so a failure may remove it.
            touchedFinal = true
            finalizeDirectory(staging, finalDir)
            descriptors.forEach { inferenceState.registerModel(it) }

            val installed = InstalledAzphaltModelPackage(
                packageId = packageId,
                version = prepared.version,
                repositoryUrl = prepared.repositoryUrl,
                files = installedArtifacts,
                signed = prepared.verification.packageContents.signed,
                signerPublicKey = prepared.verification.packageContents.signerPublicKey,
                installedAtEpochMillis = nowEpochMillis,
            )
            val next = readInstalled().filterNot { it.packageId == packageId } + installed
            check(writeInstalled(next)) { "Could not persist installed Azphalt model package" }
            // A model in a chat format the app writes can be a creature's mind (providers/lfm); list it where providers are chosen.
            InstalledLocalLlms.remove(packageId)
            prepared.assets.forEachIndexed { index, asset ->
                val profile = LfmModelProfile.fromAsset(asset) ?: return@forEachIndexed
                val descriptor = descriptors.getOrNull(index)?.takeIf { it.backend == backendId(LITERTLM) } ?: return@forEachIndexed
                val path = descriptor.artifactPath ?: return@forEachIndexed
                InstalledLocalLlms.put(InstalledLocalLlm(packageId, prepared.detail.name, path, profile))
            }

            previous?.files.orEmpty()
                .filterNot { old -> installedArtifacts.any { it.logicalModelId == old.logicalModelId } }
                .forEach { inferenceState.removeModel(it.logicalModelId) }

            backupDir.deleteRecursively()
            packageRoot.listFiles()
                ?.filter { it.isDirectory && it.name != versionSegment && it.name != backupDir.name }
                ?.forEach(File::deleteRecursively)
            installed
        } catch (failure: Throwable) {
            staging.deleteRecursively()
            descriptors.forEach { inferenceState.removeModel(it.logicalModelId) }
            previousDescriptors.forEach { inferenceState.registerModel(it) }
            restoreAfterFailedSwap(finalDir, backupDir, touchedFinal = touchedFinal, backedUp = backedUp)
            throw failure
        }
    } }

    override suspend fun remove(packageId: String): Unit = installMutex.withLock { withContext(Dispatchers.IO) {
        val installed = readInstalled()
        val target = installed.firstOrNull { it.packageId == packageId } ?: return@withContext
        target.files.forEach { inferenceState.removeModel(it.logicalModelId) }
        InstalledLocalLlms.remove(packageId)
        release(packageId)
        File(root, safeSegment(packageId)).deleteRecursively()
        check(writeInstalled(installed.filterNot { it.packageId == packageId })) {
            "Could not persist Azphalt model removal"
        }
    } }

    private suspend fun materializeAsset(
        prepared: AzphaltPreparedModelInstall,
        asset: AzphaltAssetEntry,
        destination: File,
    ): List<MaterializedModelFile> {
        val pkg = prepared.verification.packageContents
        if (asset.files.isNotEmpty()) {
            return asset.files.map { member ->
                val output = File(destination, safeRelativePath(member.name))
                output.parentFile?.mkdirs()
                val bundledPath = member.path?.takeIf(String::isNotBlank)
                if (bundledPath != null) {
                    val bytes = requireNotNull(pkg.payload[bundledPath]) { "Bundled model member $bundledPath is missing" }
                    writeBundled(bytes, output)
                    MaterializedModelFile(output, sha256(output))
                } else {
                    val url = requireNotNull(member.remoteUrl) { "Model member ${member.name} has no source" }
                    val digest = normalizeChecksum(requireNotNull(member.checksum) {
                        "Remote model member ${member.name} has no checksum"
                    })
                    MaterializedModelFile(
                        download.fetch(url, output, digest, member.byteSize),
                        digest,
                    )
                }
            }
        }

        val bundledPath = asset.path.takeIf(String::isNotBlank)
        if (bundledPath != null) {
            val output = File(destination, safeSegment(File(bundledPath).name))
            val bytes = requireNotNull(pkg.payload[bundledPath]) { "Bundled model asset $bundledPath is missing" }
            writeBundled(bytes, output)
            return listOf(MaterializedModelFile(output, sha256(output)))
        }

        val url = requireNotNull(asset.remoteUrl) { "Model asset ${asset.role ?: asset.type} has no source" }
        val fileName = url.substringBefore('?').substringAfterLast('/').takeIf(String::isNotBlank)
            ?: "${asset.role ?: asset.type}.${asset.type}"
        val output = File(destination, safeSegment(fileName))
        val digest = normalizeChecksum(requireNotNull(asset.checksum) {
            "Remote model asset ${asset.role ?: asset.type} has no checksum"
        })
        return listOf(
            MaterializedModelFile(
                download.fetch(url, output, digest, asset.byteSize),
                digest,
            ),
        )
    }

    private fun validateAndResolveBackend(
        asset: AzphaltAssetEntry,
        files: List<MaterializedModelFile>,
    ): String = when (asset.type.lowercase()) {
        "onnx" -> validateOnnx(files).let { backendId(ONNX) }
        "tflite" -> validateTflite(choosePrimaryFile(asset, files)).let { backendId(TFLITE) }
        "litert" -> validateTflite(choosePrimaryFile(asset, files)).let { backendId(LITERT) }
        "task" -> validateTask(choosePrimaryFile(asset, files)).let { backendId(TASK) }
        "gguf" -> validateGguf(files).let { GGUF }
        "sherpa-bundle" -> validateSherpa(files).let { backendId(SHERPA) }
        "vosk-bundle" -> validateVosk(files).let { backendId(VOSK) }
        "model" -> routeGenericModel(asset, files)
        else -> error("Unsupported Azphalt model type ${asset.type}")
    }

    private fun validateOnnx(files: List<MaterializedModelFile>) {
        val models = files.filter { it.file.extension.equals("onnx", ignoreCase = true) }
            .ifEmpty { if (files.size == 1) files else emptyList() }
        require(models.isNotEmpty()) { "ONNX asset contains no identifiable ONNX model file" }
        val opens = checkNotNull(checkOnnx) { NO_RUNTIME }
        models.forEach { opens(it.file) }
    }

    private fun validateTflite(file: File) {
        require(file.isFile && file.length() >= 8L) { "${file.name} is not a valid model file" }
        FileInputStream(file).use { input ->
            val header = ByteArray(8)
            require(input.read(header) == header.size) { "${file.name} is truncated" }
            require(header.copyOfRange(4, 8).decodeToString() == "TFL3") {
                "${file.name} is not a TFLite/LiteRT flatbuffer"
            }
        }
    }

    /** A `.litertlm` is the LiteRT-LM container (starts with `LITERTLM`), not a TFLite flatbuffer. */
    private fun validateLiteRtLm(file: File) {
        require(file.isFile && file.length() >= 8L) { "${file.name} is not a valid model file" }
        val header = ByteArray(8)
        FileInputStream(file).use { input -> require(input.read(header) == header.size) { "${file.name} is truncated" } }
        require(LiteRtLmContainer.looksLikeContainer(header)) { "${file.name} is not a LiteRT-LM (.litertlm) model" }
    }

    /**
     * A GGUF package is one or more `.gguf` files (a model, and for a multimodal one its projector, tokenizer or vocoder). Each must start
     * with the format's magic bytes, so a page of HTML saved under a model's name is refused here, not when an engine tries to load it.
     * llama.cpp runs it, from where it is kept ([com.hereliesaz.geministrator.providers.gguf.LlamaServerRunner], docs/Local-GGUF.md).
     */
    private fun validateGguf(files: List<MaterializedModelFile>) {
        val ggufs = files.filter { it.file.extension.equals("gguf", ignoreCase = true) }
        require(ggufs.isNotEmpty()) { "GGUF package contains no .gguf file" }
        ggufs.forEach { member ->
            val magic = ByteArray(4)
            val read = runCatching { FileInputStream(member.file).use { it.read(magic) } }.getOrDefault(-1)
            require(read == 4 && magic.decodeToString() == "GGUF") { "${member.file.name} is not a GGUF file" }
        }
    }

    private fun validateTask(file: File) {
        if (isTflite(file)) return
        require(file.isFile && file.length() > 0L) { "${file.name} is an empty task bundle" }
        runCatching {
            ZipFile(file).use { zip ->
                require(
                    zip.entries().asSequence().any { entry ->
                        !entry.isDirectory &&
                            (entry.name.endsWith(".tflite", ignoreCase = true) ||
                                entry.name.endsWith(".lite", ignoreCase = true))
                    },
                ) { "${file.name} task bundle contains no TFLite model" }
            }
        }.getOrElse {
            throw IllegalArgumentException("${file.name} is not a recognized MediaPipe/TFLite task bundle", it)
        }
    }

    private fun validateSherpa(files: List<MaterializedModelFile>) {
        val onnx = files.filter { it.file.extension.equals("onnx", ignoreCase = true) }
        require(onnx.isNotEmpty()) { "Sherpa bundle contains no ONNX graph" }
        require(files.any {
            it.file.name.equals("tokens.txt", ignoreCase = true) ||
                it.file.name.contains("tokens", ignoreCase = true)
        }) { "Sherpa bundle contains no token table" }
        validateOnnx(onnx)
    }

    private fun validateVosk(files: List<MaterializedModelFile>) {
        require(files.any { it.file.name.equals("final.mdl", ignoreCase = true) }) {
            "Vosk bundle contains no final.mdl"
        }
        require(files.any {
            it.file.name.equals("HCLG.fst", ignoreCase = true) ||
                it.file.name.equals("Gr.fst", ignoreCase = true)
        }) { "Vosk bundle contains no decoding graph" }
    }

    private fun declaredRuntime(asset: AzphaltAssetEntry): String? = runCatching {
        asset.requirements?.jsonObject?.get("runtime")?.jsonPrimitive?.content?.lowercase()
    }.getOrNull()

    private fun routeGenericModel(
        asset: AzphaltAssetEntry,
        files: List<MaterializedModelFile>,
    ): String {
        val declaredRuntime = declaredRuntime(asset)
        if (LiteRtLmContainer.isRuntime(declaredRuntime)) {
            validateLiteRtLm(choosePrimaryFile(asset, files))
            return backendId(LITERTLM)
        }
        when (declaredRuntime) {
            "onnxruntime" -> {
                validateOnnx(files)
                return backendId(ONNX)
            }
            "tflite" -> {
                validateTflite(choosePrimaryFile(asset, files))
                return backendId(TFLITE)
            }
            "litert" -> {
                validateTflite(choosePrimaryFile(asset, files))
                return backendId(LITERT)
            }
            "sherpa-onnx" -> {
                validateSherpa(files)
                return backendId(SHERPA)
            }
            "vosk" -> {
                validateVosk(files)
                return backendId(VOSK)
            }
        }

        val names = files.map { it.file.name.lowercase() }
        return when {
            names.any { it.endsWith(".${LiteRtLmContainer.FILE_EXTENSION}") } -> {
                validateLiteRtLm(files.first { it.file.extension.equals(LiteRtLmContainer.FILE_EXTENSION, true) }.file)
                backendId(LITERTLM)
            }
            names.count { it.endsWith(".onnx") } > 1 && names.any { it.contains("tokens") } -> {
                validateSherpa(files)
                backendId(SHERPA)
            }
            names.any { it.endsWith(".onnx") } -> {
                validateOnnx(files)
                backendId(ONNX)
            }
            names.any { it.endsWith(".tflite") || it.endsWith(".lite") } -> {
                validateTflite(files.first {
                    it.file.extension.equals("tflite", true) || it.file.extension.equals("lite", true)
                }.file)
                backendId(TFLITE)
            }
            names.any { it.endsWith(".task") } -> {
                validateTask(files.first { it.file.extension.equals("task", true) }.file)
                backendId(TASK)
            }
            names.any { it == "final.mdl" } -> {
                validateVosk(files)
                backendId(VOSK)
            }
            else -> GENERIC
        }
    }

    private fun choosePrimaryFile(asset: AzphaltAssetEntry, files: List<MaterializedModelFile>): File {
        require(files.isNotEmpty()) { "Model asset ${asset.role ?: asset.type} materialized no files" }
        val preferredExtensions = when (asset.type.lowercase()) {
            "onnx" -> listOf("onnx")
            "tflite", "litert" -> listOf("tflite", "lite")
            "task" -> listOf("task", "tflite")
            // The model itself, never its projector, tokenizer or vocoder, which are named for what they are.
            "gguf" -> listOf("gguf")
            "model" -> listOf(LiteRtLmContainer.FILE_EXTENSION, "onnx", "tflite", "lite", "task")
            else -> emptyList()
        }
        if (asset.type.equals("gguf", ignoreCase = true)) {
            files.firstOrNull { member ->
                member.file.extension.equals("gguf", ignoreCase = true) &&
                    listOf("mmproj", "tokenizer", "vocoder").none { member.file.name.startsWith(it, ignoreCase = true) }
            }?.let { return it.file }
        }
        preferredExtensions.forEach { extension ->
            files.firstOrNull { it.file.extension.equals(extension, ignoreCase = true) }?.let { return it.file }
        }
        return files.first().file
    }

    private fun buildLogicalModelId(packageId: String, asset: AzphaltAssetEntry, index: Int): String {
        val suffix = asset.role?.trim()?.takeIf(String::isNotEmpty)
            ?: asset.type.trim().takeIf(String::isNotEmpty)
            ?: "model-$index"
        return "azphalt:$packageId:$suffix:$index"
    }

    private fun isTflite(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 8L) return@runCatching false
        FileInputStream(file).use { input ->
            val header = ByteArray(8)
            input.read(header) == header.size && header.copyOfRange(4, 8).decodeToString() == "TFL3"
        }
    }.getOrDefault(false)

    private fun writeBundled(bytes: ByteArray, output: File) {
        output.parentFile?.mkdirs()
        FileOutputStream(output).use { it.write(bytes) }
    }

    private fun finalizeDirectory(staging: File, destination: File) {
        destination.parentFile?.mkdirs()
        if (staging.renameTo(destination)) return
        staging.copyRecursively(destination, overwrite = true)
        check(staging.deleteRecursively()) { "Could not remove model staging directory" }
        check(destination.isDirectory) { "Could not finalize installed model directory" }
    }

    private fun aggregateDigest(files: List<MaterializedModelFile>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        files.sortedBy { it.file.path }.forEach { item ->
            digest.update(item.file.name.encodeToByteArray())
            digest.update(0.toByte())
            digest.update(item.sha256.encodeToByteArray())
            digest.update(0.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun normalizeChecksum(value: String): String =
        // The store requires sha256-<hex>; sha256:<hex> and a bare digest are accepted too.
        (com.hereliesaz.geministrator.azphalt.azphaltSha256Hex(value) ?: value.trim().lowercase()).also {
            require(it.matches(Regex("[0-9a-f]{64}"))) { "Invalid model SHA-256 checksum" }
        }

    private fun safeSegment(value: String): String {
        // Belt and braces behind the verifier: "." / ".." must never name a directory (remove() deletes recursively).
        require(value.isNotBlank() && value.trim('.').isNotEmpty()) { "Unsafe model package segment" }
        return value.replace(Regex("[^A-Za-z0-9._-]"), "_").take(180).trim('.').ifBlank { "model" }
    }

    private fun safeRelativePath(value: String): String {
        val normalized = value.replace('\\', '/').trimStart('/')
        require(normalized.isNotBlank()) { "Model member name is blank" }
        require(normalized.split('/').none { it.isBlank() || it == "." || it == ".." }) {
            "Unsafe model member path $value"
        }
        return normalized
    }

    private fun readInstalled(): List<InstalledAzphaltModelPackage> {
        val encoded = records.read() ?: return emptyList()
        return runCatching { json.decodeFromString(ListSerializer(InstalledAzphaltModelPackage.serializer()), encoded) }.getOrElse {
            records.setAside(encoded)
            emptyList()
        }
    }

    private fun writeInstalled(value: List<InstalledAzphaltModelPackage>): Boolean {
        val existing = records.read()
        if (existing != null && runCatching {
                json.decodeFromString(ListSerializer(InstalledAzphaltModelPackage.serializer()), existing)
            }.isFailure
        ) {
            return false
        }
        return records.write(json.encodeToString(ListSerializer(InstalledAzphaltModelPackage.serializer()), value))
    }

    private data class MaterializedModelFile(
        val file: File,
        val sha256: String,
    )

    /** The name a runtime is registered under on this platform. */
    private fun backendId(runtime: String): String = "$runtime-$platform"

    companion object {
        private const val ONNX = "onnxruntime"
        private const val TFLITE = "tflite"
        private const val LITERT = "litert"
        private const val LITERTLM = "litertlm"
        private const val TASK = "mediapipe-task"
        private const val SHERPA = "sherpa-onnx"
        private const val VOSK = "vosk"
        private const val GGUF = "gguf-llama-cpp"
        private const val GENERIC = "generic-local-model"
        private const val NO_RUNTIME = "The app has no runtime for this kind of model on this device."
        private const val SPARE_BYTES = 256L * 1024 * 1024

        /** What [assets] will download. */
        internal fun downloadBytes(assets: List<AzphaltAssetEntry>): Long = assets.sumOf { asset ->
            if (asset.files.isEmpty()) asset.byteSize.takeIf { asset.path.isBlank() } ?: 0L
            else asset.files.sumOf { member -> member.byteSize.takeIf { member.path.isNullOrBlank() } ?: 0L }
        }

        /** Said before a download of gigabytes starts that the disk cannot hold, or null. */
        internal fun roomProblem(neededBytes: Long, freeBytes: Long): String? {
            if (neededBytes <= 0L || freeBytes >= neededBytes + SPARE_BYTES) return null
            return "This model needs ${gigabytes(neededBytes + SPARE_BYTES)} of free storage and this device has ${gigabytes(freeBytes)}. Make room and try again."
        }
    }
}

/**
 * Undoes a failed install of one package version. The installed directory is removed only when
 * this run created or replaced it ([touchedFinal]); the previous version is put back only when this
 * run moved it aside ([backedUp]). A failure before the swap leaves a working install untouched.
 */
internal fun restoreAfterFailedSwap(finalDir: File, backupDir: File, touchedFinal: Boolean, backedUp: Boolean) {
    if (touchedFinal) finalDir.deleteRecursively()
    if (backedUp && backupDir.exists()) {
        check(backupDir.renameTo(finalDir)) { "Could not restore previous model version after failed update" }
    }
}

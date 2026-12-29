package com.hereliesaz.aive

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.hereliesaz.geministrator.loggingExceptionHandler
import com.hereliesaz.geministrator.memory.HostedMemoryGenerativeRuntime
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLocalModelManager
import com.hereliesaz.geministrator.memory.MemoryLocalModelStatus
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryMicroAgentPlatform
import com.hereliesaz.geministrator.memory.MemoryStageEngine
import com.hereliesaz.geministrator.memory.androidSqlMemoryBanks
import com.hereliesaz.geministrator.memory.AndroidOrtEmbeddingInferenceRuntime
import com.hereliesaz.geministrator.memory.AndroidOrtEmbeddingModelAdapter
import com.hereliesaz.geministrator.memory.AndroidOrtMemorySessionManager
import com.hereliesaz.geministrator.memory.EmbeddingAssociationLinkerMicroAgent
import com.hereliesaz.geministrator.memory.MemoryComputePreference
import com.hereliesaz.geministrator.memory.MemoryEmbeddingInferenceRequest
import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import com.hereliesaz.geministrator.memory.MemoryEngineKind
import com.hereliesaz.geministrator.memory.MemoryMicroAgent
import com.hereliesaz.geministrator.memory.MemoryMicroAgentArtifact
import com.hereliesaz.geministrator.memory.MemoryMicroAgentRole
import com.hereliesaz.geministrator.inference.LiteRtLmModelCatalog
import com.hereliesaz.geministrator.inference.LiteRtLmModelSelection
import com.hereliesaz.geministrator.providers.AppIntegrationAdapterSelector
import com.hereliesaz.geministrator.providers.LiteRtLmTextGenerator
import com.hereliesaz.geministrator.providers.lfm.LocalLiteRtLmHost
import com.hereliesaz.geministrator.providers.lfm.LocalLiteRtLmRuntime
import com.hereliesaz.geministrator.providers.OnDeviceTextRuntime
import com.hereliesaz.geministrator.providers.SelectingOnDeviceTextGenerator
import io.ktor.client.HttpClient
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.LongBuffer
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import kotlin.math.sqrt

internal class InstalledMemoryModel(val root: File, val onnxModel: File, val tokenizerJson: File)

/**
 * The memory layer's vector model ([MemoryEmbeddingModel]) under files/aive/memory. Only [install] downloads: reading what is
 * installed, and inference, never do. A directory without its [INSTALLED_MARKER] is an install that did not finish.
 */
internal class AndroidMemoryModelInstaller(
    context: Context,
    httpClient: HttpClient,
) {
    private val installRoot = File(context.filesDir, "aive/memory")
    private val directory = File(installRoot, "${MemoryEmbeddingModel.RELEASE_TAG}/${MemoryEmbeddingModel.ROLE.name.lowercase()}")
    private val downloader = AndroidResumableFileDownloader(httpClient)
    private val mutex = Mutex()

    /** The installed, complete model, or null. */
    fun installed(): InstalledMemoryModel? {
        val marker = File(directory, INSTALLED_MARKER)
        if (!marker.isFile || marker.readText().trim() != MemoryEmbeddingModel.artifact.sha256) return null
        return runCatching { locate(directory) }.getOrNull()
    }

    suspend fun install(): InstalledMemoryModel = mutex.withLock {
        installed()?.let { return@withLock it }
        val artifact = MemoryEmbeddingModel.artifact
        val staging = File(installRoot, ".staging/${directory.name}").apply { mkdirs() }
        // Verified parts and .download partials stay in staging on failure, so a retry resumes.
        val archive = File(staging, artifact.assetName)
        downloader.downloadVerified(artifact.downloadUrl, archive, artifact.sha256)
        val extracted = File(staging, "extracted")
        extracted.deleteRecursively()
        extracted.mkdirs()
        extractTarGzSafely(archive, extracted)
        locate(extracted)

        directory.parentFile?.mkdirs()
        directory.deleteRecursively()
        if (!extracted.renameTo(directory)) extracted.copyRecursively(directory, overwrite = true)
        // Written last: a copy cut short has no marker, so it is installed again rather than loaded.
        File(directory, INSTALLED_MARKER).writeText(artifact.sha256 + "\n")
        staging.deleteRecursively()
        installed() ?: error("${artifact.assetName} did not install")
    }

    /**
     * Deletes what earlier versions of the app left here: other releases, models of clerks that are gone, and their unfinished
     * downloads. Nothing reads them any more. Only the present model and its own staging are kept.
     */
    suspend fun removeOutdated() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val staging = File(installRoot, ".staging")
            val kept = setOf(directory, directory.parentFile, staging, File(staging, directory.name))
            listOf(installRoot, directory.parentFile, staging).forEach { parent ->
                parent.listFiles().orEmpty().filter { it !in kept }.forEach(File::deleteRecursively)
            }
        }
    }

    suspend fun remove() = mutex.withLock {
        directory.deleteRecursively()
        File(installRoot, ".staging/${directory.name}").deleteRecursively()
        Unit
    }

    private fun extractTarGzSafely(archive: File, destination: File) {
        val root = destination.canonicalFile
        TarArchiveInputStream(
            GzipCompressorInputStream(BufferedInputStream(FileInputStream(archive))),
        ).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val output = File(root, entry.name).canonicalFile
                check(output.path == root.path || output.path.startsWith(root.path + File.separator)) {
                    "Unsafe archive entry: ${entry.name}"
                }
                when {
                    entry.isDirectory -> output.mkdirs()
                    entry.isFile -> {
                        output.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(output)).use { stream -> tar.copyTo(stream) }
                    }
                }
            }
        }
    }

    private fun locate(root: File): InstalledMemoryModel {
        val files = root.walkTopDown().filter(File::isFile).toList()
        val onnx = files.firstOrNull { it.name == "model.onnx" }
            ?: files.firstOrNull { it.extension.equals("onnx", ignoreCase = true) }
            ?: error("${MemoryEmbeddingModel.artifact.assetName} has no ONNX model")
        val tokenizer = files.firstOrNull { it.name == "tokenizer.json" }
            ?: error("${MemoryEmbeddingModel.artifact.assetName} has no tokenizer.json")
        return InstalledMemoryModel(root, onnx, tokenizer)
    }

    private companion object {
        const val INSTALLED_MARKER = ".installed-sha256"
    }
}

private class InstalledAndroidMemoryArtifactResolver(
    private val installer: AndroidMemoryModelInstaller,
) : com.hereliesaz.geministrator.memory.AndroidOrtArtifactResolver {
    override suspend fun isAvailable(artifact: MemoryMicroAgentArtifact): Boolean = installer.installed() != null

    override suspend fun resolvePath(artifact: MemoryMicroAgentArtifact): String =
        installer.installed()?.onnxModel?.absolutePath ?: error("The local model for ${artifact.artifactId} is not installed")
}

/** Mean-pooled, L2-normalized sentence embeddings. */
private class AndroidMemoryEmbeddingAdapter(
    private val installer: AndroidMemoryModelInstaller,
) : AndroidOrtEmbeddingModelAdapter {
    private val environment by lazy { OrtEnvironment.getEnvironment() }

    override suspend fun embed(session: OrtSession, request: MemoryEmbeddingInferenceRequest): List<List<Float>> {
        val installed = installer.installed() ?: error("The local model for ${request.artifact.artifactId} is not installed")
        HuggingFaceTokenizer.newInstance(installed.tokenizerJson.parentFile!!.toPath()).use { tokenizer ->
            val encodings = request.texts.map { text -> tokenizer.encode(text) }
            val maxLength = encodings.maxOf { it.ids.size }
            require(maxLength > 0) { "Embedding tokenizer returned no tokens" }
            val batch = encodings.size
            val inputIds = LongArray(batch * maxLength)
            val attentionMask = LongArray(batch * maxLength)
            encodings.forEachIndexed { row, encoding ->
                encoding.ids.forEachIndexed { column, token ->
                    inputIds[row * maxLength + column] = token
                    attentionMask[row * maxLength + column] = 1L
                }
            }

            val inputs = linkedMapOf<String, OnnxTensor>()
            val shape = longArrayOf(batch.toLong(), maxLength.toLong())
            val result = try {
                session.inputInfo.keys.forEach { name ->
                    inputs[name] = when (name) {
                        "input_ids" -> longTensor(inputIds, shape)
                        "attention_mask" -> longTensor(attentionMask, shape)
                        "token_type_ids" -> longTensor(LongArray(batch * maxLength), shape)
                        else -> error("Unsupported memory embedding model input $name")
                    }
                }
                session.run(inputs)
            } finally {
                inputs.values.forEach(OnnxTensor::close)
            }
            result.use { output ->
                val preferred = output.get("sentence_embedding").orElse(null)
                    ?: output.get("last_hidden_state").orElse(null)
                    ?: output.iterator().asSequence().map { it.value }.filterIsInstance<OnnxTensor>().firstOrNull()
                    ?: error("Embedding model produced no tensor output")
                val tensor = preferred as? OnnxTensor ?: error("Embedding output is not a tensor")
                return extractEmbeddings(tensor, attentionMask, batch, maxLength)
            }
        }
    }

    private fun extractEmbeddings(
        tensor: OnnxTensor,
        attentionMask: LongArray,
        batch: Int,
        sequenceLength: Int,
    ): List<List<Float>> {
        val shape = tensor.info.shape
        val values = tensor.floatBuffer ?: error("Embedding output cannot be represented as floats")
        return when (shape.size) {
            2 -> {
                require(shape[0].toInt() == batch)
                val dimension = shape[1].toInt()
                List(batch) { row ->
                    normalize(List(dimension) { column -> values.get(row * dimension + column) })
                }
            }
            3 -> {
                require(shape[0].toInt() == batch)
                val modelSequence = shape[1].toInt()
                val dimension = shape[2].toInt()
                require(modelSequence == sequenceLength)
                List(batch) { row ->
                    val pooled = FloatArray(dimension)
                    var tokenCount = 0
                    for (token in 0 until sequenceLength) {
                        if (attentionMask[row * sequenceLength + token] == 0L) continue
                        tokenCount++
                        val offset = (row * sequenceLength + token) * dimension
                        for (dimensionIndex in 0 until dimension) {
                            pooled[dimensionIndex] += values.get(offset + dimensionIndex)
                        }
                    }
                    require(tokenCount > 0)
                    normalize(pooled.map { it / tokenCount.toFloat() })
                }
            }
            else -> error("Unexpected embedding output shape ${shape.contentToString()}")
        }
    }

    private fun normalize(vector: List<Float>): List<Float> {
        val norm = sqrt(vector.sumOf { value -> (value * value).toDouble() }).toFloat()
        if (norm == 0f) return vector
        return vector.map { it / norm }
    }

    private fun longTensor(values: LongArray, shape: LongArray): OnnxTensor =
        OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape)
}

/** On-device models: the memory layer's vector model and the LiteRT-LM small-task model; what is installed, and installs/removals on request. */
private class AndroidMemoryLocalModels(
    private val installer: AndroidMemoryModelInstaller,
    private val liteRtInstaller: AndroidLiteRtLmModelInstaller,
    /** Called after the LiteRT-LM model is installed or removed, so a loaded engine is dropped. */
    private val onLiteRtLmChanged: suspend () -> Unit,
    scope: CoroutineScope,
    /** The merged app-integration model, pinned in [LiteRtLmModelCatalog.adapterModel] from the app-integration-v1 release. */
    private val adapterInstaller: AndroidLiteRtLmModelInstaller? = null,
) : MemoryLocalModelManager {
    private val mutableModels = MutableStateFlow(emptyList<MemoryLocalModelStatus>())
    override val models: StateFlow<List<MemoryLocalModelStatus>> = mutableModels.asStateFlow()

    init {
        scope.launch {
            refresh()
            installer.removeOutdated()
        }
    }

    // Downloading, unpacking and loading take minutes: on the UI thread they freeze the app until Android kills it.
    override suspend fun install(id: String): Unit = withContext(Dispatchers.IO) {
        mark(id) { it.copy(installing = true, error = null) }
        val failure = runCatching {
            if (adapterInstaller != null && id == adapterInstaller.artifact.id) {
                adapterInstaller.install()
                onLiteRtLmChanged()
            } else if (id == liteRtInstaller.artifact.id) {
                liteRtInstaller.install()
                onLiteRtLmChanged()
            } else {
                requireMemoryModel(id)
                installer.install()
            }
        }.exceptionOrNull()
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        refresh()
        failure?.let { error -> mark(id) { it.copy(error = error.message ?: error::class.simpleName) } }
    }

    override suspend fun remove(id: String): Unit = withContext(Dispatchers.IO) {
        if (adapterInstaller != null && id == adapterInstaller.artifact.id) {
            onLiteRtLmChanged()
            adapterInstaller.remove()
        } else if (id == liteRtInstaller.artifact.id) {
            onLiteRtLmChanged()
            liteRtInstaller.remove()
        } else {
            requireMemoryModel(id)
            installer.remove()
        }
        refresh()
    }

    private fun refresh() {
        mutableModels.value = listOf(
            MemoryLocalModelStatus(
                id = MemoryEmbeddingModel.ROLE.name,
                eyebrow = MemoryEmbeddingModel.ROLE.name,
                name = MemoryEmbeddingModel.artifact.assetName,
                installed = installer.installed() != null,
            ),
        ) + MemoryLocalModelStatus(
            id = liteRtInstaller.artifact.id,
            eyebrow = "LiteRT-LM",
            name = liteRtInstaller.artifact.displayName,
            installed = liteRtInstaller.modelFile() != null,
        ) + listOfNotNull(
            adapterInstaller?.let {
                MemoryLocalModelStatus(
                    id = it.artifact.id,
                    eyebrow = "LiteRT-LM",
                    name = it.artifact.displayName,
                    installed = it.modelFile() != null,
                )
            },
        )
    }

    private fun requireMemoryModel(id: String) = require(id == MemoryEmbeddingModel.ROLE.name) { "Unknown local model $id" }

    private fun mark(id: String, change: (MemoryLocalModelStatus) -> MemoryLocalModelStatus) {
        mutableModels.value = mutableModels.value.map { if (it.id == id) change(it) else it }
    }
}

/**
 * Android's memory: the shared [MemoryLayerController] over the SQLite store, with the vector
 * model as the local engine and the app's providers as the hosted engine.
 */
internal class AndroidMemoryLayerRuntime(
    private val context: Context,
    httpClient: HttpClient,
    cacheDirectory: File,
    /** Where the released app-integration adapter and its base are installed (Settings, Local orchestration). */
    orchestrationInstaller: AndroidOrchestrationSpecialistInstaller,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + loggingExceptionHandler("AndroidMemory"))
    private val installer = AndroidMemoryModelInstaller(context, httpClient)
    private val resolver = InstalledAndroidMemoryArtifactResolver(installer)
    private val sessionManager = AndroidOrtMemorySessionManager(
        computePreference = MemoryComputePreference.AUTO,
        profileDirectory = File(cacheDirectory, "memory-ort-profile"),
    )
    private val embeddingRuntime = AndroidOrtEmbeddingInferenceRuntime(
        sessionManager = sessionManager,
        artifactResolver = resolver,
        modelAdapter = AndroidMemoryEmbeddingAdapter(installer),
    )

    /** Small text tasks (see AndroidOnDeviceTextGenerator). */
    private val liteRtInstaller = AndroidLiteRtLmModelInstaller(context, httpClient, LiteRtLmModelCatalog.qwen25Instruct05b)
    private val resourceProbe = AndroidOnDeviceResourceProbe(context)
    /** The merged app-integration model, pinned from the app-integration-v1 release; it is preferred when installed. */
    private val liteRtAdapterInstaller = LiteRtLmModelCatalog.adapterModel?.let { AndroidLiteRtLmModelInstaller(context, httpClient, it) }
    private val liteRtGenerator = LiteRtLmTextGenerator(
        modelPath = {
            if (!liteRtLmAbiSupported()) {
                null
            } else {
                LiteRtLmModelSelection.choose(
                    adapterModel = LiteRtLmModelCatalog.adapterModel,
                    adapterModelPath = { liteRtAdapterInstaller?.modelFile()?.absolutePath },
                    stockModelPath = { liteRtInstaller.modelFile()?.absolutePath },
                )?.path
            }
        },
        loader = AndroidLiteRtLmEngineLoader(File(cacheDirectory, "litertlm")),
        resources = resourceProbe,
        scope = scope,
    )

    init {
        // Store-installed LFM3 models run on the same native runtime, each through its own generator (providers/llm LocalLfmModels).
        if (liteRtLmAbiSupported()) {
            LocalLiteRtLmHost.runtime = LocalLiteRtLmRuntime(AndroidLiteRtLmEngineLoader(File(cacheDirectory, "litertlm")), resourceProbe, scope)
        }
    }

    /** Owns the loaded adapter's tensors (tens of MB), so it is closed with this. */
    private val appIntegration = AppIntegrationAdapterSelector<File, AndroidLoraAdapter>(
        release = orchestrationInstaller::appIntegrationRelease,
        runtime = AndroidOrchestrationSpecialists.runtimeCapabilities,
        installedAdapter = orchestrationInstaller::installed,
        installedBase = orchestrationInstaller::installed,
        load = { file -> AndroidLoraAdapter.load(file) },
        trainedFor = { adapter -> adapter.metadata["base"] },
    )

    /** LiteRT-LM first, the ONNX app-integration adapter second; a hot phone declines both. */
    val onDeviceTextGenerator: SelectingOnDeviceTextGenerator = SelectingOnDeviceTextGenerator(
        candidates = listOf(
            SelectingOnDeviceTextGenerator.Candidate(OnDeviceTextRuntime.LiteRtLm, liteRtGenerator),
            SelectingOnDeviceTextGenerator.Candidate(
                OnDeviceTextRuntime.OnnxRuntime,
                AndroidOnDeviceTextGenerator(
                    sessionManager,
                    appIntegration = appIntegration,
                ),
            ),
        ),
        resources = resourceProbe,
    )

    /**
     * Answers hosted memory stages: (providerId or null for the default, model or null, prompt) to
     * text. Set by the activity once provider credentials are known; unset means hosted stages fail
     * visibly in the queue rather than silently.
     */
    @Volatile
    var hostedTextGenerator: (suspend (providerId: String?, model: String?, prompt: String) -> String)? = null

    private val engineProvider = object : MemoryEngineProvider {
        /** The vector model is used as soon as it is installed; every other clerk stays programmatic until the keeper picks one. */
        override fun defaultEngine(role: MemoryMicroAgentRole): MemoryEngineKind? =
            MemoryEngineKind.LocalModel.takeIf { role == MemoryEmbeddingModel.ROLE && installer.installed() != null }

        override fun localAgent(role: MemoryMicroAgentRole): MemoryMicroAgent? =
            if (role == MemoryEmbeddingModel.ROLE) EmbeddingAssociationLinkerMicroAgent(MemoryEmbeddingModel.spec, embeddingRuntime) else null

        override fun hostedAgent(role: MemoryMicroAgentRole, engine: MemoryStageEngine): MemoryMicroAgent =
            HostedMemoryGenerativeRuntime.agent(role, engine, MemoryMicroAgentPlatform.Android) { prompt ->
                val generate = hostedTextGenerator ?: error("No hosted provider is configured for memory")
                generate(engine.providerId, engine.model, prompt)
            }
    }

    /** The workflow lineage DAG and project membership (add-only). */
    private val memoryLineage = com.hereliesaz.geministrator.memory.MemoryLineage.createDefault()

    /**
     * One SQLite database per workflow run's memory bank. Built on the IO dispatcher (see
     * MainActivity).
     */
    private val banks = androidSqlMemoryBanks(context)

    /** The memory layer the Memory screen controls. */
    val controller = MemoryLayerController(
        banks = banks,
        settingsStore = MemoryLayerSettingsStore.createDefault(),
        lineage = memoryLineage,
        procedureCatalog = com.hereliesaz.geministrator.memory.procedural.androidSqlProcedureCatalog(context, memoryLineage),
        engineProvider = engineProvider,
        scope = scope,
        localModels = AndroidMemoryLocalModels(installer, liteRtInstaller, { liteRtGenerator.release() }, scope, liteRtAdapterInstaller),
    )

    fun attach() = controller.attach()

    /** When the app is left: if processing is left, schedule deep REM's background process (docs/architecture/SLEEP.md); otherwise cancel any. */
    fun scheduleDeepRemIfNeeded() {
        scope.launch {
            val schedule = runCatching { controller.pendingSleepWork().schedule() }.getOrNull()
            if (schedule == null) DeepRemScheduler.cancel(context) else DeepRemScheduler.schedule(context, schedule)
        }
    }

    fun detach() = controller.detach()

    override fun close() {
        detach()
        scope.cancel()
        sessionManager.close()
        appIntegration.close()
    }
}

package com.hereliesaz.geministrator

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.hereliesaz.geministrator.memory.DesktopOrtArtifactResolver
import com.hereliesaz.geministrator.memory.DesktopOrtEmbeddingInferenceRuntime
import com.hereliesaz.geministrator.memory.DesktopOrtEmbeddingModelAdapter
import com.hereliesaz.geministrator.memory.DesktopOrtMemorySessionManager
import com.hereliesaz.geministrator.memory.EmbeddingAssociationLinkerMicroAgent
import com.hereliesaz.geministrator.memory.HostedMemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryEmbeddingInferenceRequest
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryEngineKind
import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import com.hereliesaz.geministrator.memory.MemoryLocalModelManager
import com.hereliesaz.geministrator.memory.MemoryLocalModelStatus
import com.hereliesaz.geministrator.memory.MemoryMicroAgent
import com.hereliesaz.geministrator.memory.MemoryMicroAgentArtifact
import com.hereliesaz.geministrator.memory.MemoryMicroAgentRole
import io.ktor.client.HttpClient
import java.io.File
import java.nio.LongBuffer
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The memory layer's vector model ([MemoryEmbeddingModel]) under ~/.aive/models/memory. Only [install] downloads: reading what
 * is installed, and inference, never do. A directory without its [INSTALLED_MARKER] is an install that did not finish.
 */
internal class DesktopMemoryModelInstaller(
    httpClient: HttpClient,
    private val installRoot: File = File(System.getProperty("user.home"), ".aive/models/memory"),
) {
    private val directory = File(installRoot, "${MemoryEmbeddingModel.RELEASE_TAG}/${MemoryEmbeddingModel.ROLE.name.lowercase()}")
    private val downloader = DesktopResumableFileDownloader(httpClient)
    private val mutex = Mutex()

    /** The installed, complete model's directory, or null. */
    fun installed(): File? = directory.takeIf {
        val marker = File(it, INSTALLED_MARKER)
        marker.isFile && marker.readText().trim() == MemoryEmbeddingModel.artifact.sha256 && modelFile(it) != null && tokenizerRoot(it) != null
    }

    suspend fun install(): File = mutex.withLock {
        installed()?.let { return@withLock it }
        withContext(Dispatchers.IO) {
            val artifact = MemoryEmbeddingModel.artifact
            val staging = File(installRoot, ".staging/${directory.name}").apply { mkdirs() }
            // Verified parts and .download partials stay in staging on failure, so a retry resumes.
            val archive = downloader.downloadVerified(
                url = artifact.downloadUrl,
                output = File(staging, artifact.assetName),
                expectedSha256 = artifact.sha256,
            )
            val extracted = File(staging, "extracted").apply {
                deleteRecursively()
                mkdirs()
            }
            extractTarGzSafely(archive, extracted)
            checkNotNull(modelFile(extracted)) { "${artifact.assetName} has no ONNX model" }
            checkNotNull(tokenizerRoot(extracted)) { "${artifact.assetName} has no tokenizer.json" }
            directory.deleteRecursively()
            directory.parentFile?.mkdirs()
            if (!extracted.renameTo(directory)) extracted.copyRecursively(directory, overwrite = true)
            // Written last: a copy cut short has no marker, so it is installed again rather than loaded.
            File(directory, INSTALLED_MARKER).writeText(artifact.sha256 + "\n")
            staging.deleteRecursively()
            installed() ?: error("${artifact.assetName} did not install")
        }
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
        withContext(Dispatchers.IO) {
            directory.deleteRecursively()
            File(installRoot, ".staging/${directory.name}").deleteRecursively()
        }
    }

    fun modelFile(root: File): File? {
        val files = root.walkTopDown().filter(File::isFile).toList()
        return files.firstOrNull { it.name == "model.onnx" }
            ?: files.firstOrNull { it.extension.equals("onnx", ignoreCase = true) }
    }

    /** The directory holding tokenizer.json (and config.json), which may be nested in the archive. */
    fun tokenizerRoot(root: File): File? =
        root.walkTopDown().firstOrNull { it.isFile && it.name == "tokenizer.json" }?.parentFile

    private companion object {
        const val INSTALLED_MARKER = ".installed-sha256"
    }
}

private class InstalledDesktopMemoryArtifactResolver(
    private val installer: DesktopMemoryModelInstaller,
) : DesktopOrtArtifactResolver {
    override suspend fun isAvailable(artifact: MemoryMicroAgentArtifact): Boolean = installer.installed() != null

    override suspend fun resolvePath(artifact: MemoryMicroAgentArtifact): String =
        installer.installed()?.let(installer::modelFile)?.absolutePath
            ?: error("The local model for ${artifact.artifactId} is not installed")
}

/** Mean-pooled, L2-normalized sentence embeddings; ported from the Android adapter. */
private class DesktopMemoryEmbeddingAdapter(
    private val installer: DesktopMemoryModelInstaller,
) : DesktopOrtEmbeddingModelAdapter {
    private val environment = OrtEnvironment.getEnvironment()

    override suspend fun embed(session: OrtSession, request: MemoryEmbeddingInferenceRequest): List<List<Float>> {
        val root = installer.installed()?.let(installer::tokenizerRoot)
            ?: error("The local model for ${request.artifact.artifactId} is not installed")
        return HuggingFaceTokenizer.newInstance(root.toPath()).use { tokenizer ->
            val encodings = request.texts.map(tokenizer::encode)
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
            val shape = longArrayOf(batch.toLong(), maxLength.toLong())
            val inputs = linkedMapOf<String, OnnxTensor>()
            try {
                session.inputInfo.keys.forEach { name ->
                    inputs[name] = when (name) {
                        "input_ids" -> longTensor(inputIds, shape)
                        "attention_mask" -> longTensor(attentionMask, shape)
                        "token_type_ids" -> longTensor(LongArray(batch * maxLength), shape)
                        else -> error("Unsupported memory embedding model input $name")
                    }
                }
                session.run(inputs).use { output ->
                    val tensor = (
                        output.get("sentence_embedding").orElse(null)
                            ?: output.get("last_hidden_state").orElse(null)
                            ?: output.iterator().asSequence().map { it.value }.filterIsInstance<OnnxTensor>().firstOrNull()
                        ) as? OnnxTensor ?: error("Embedding model produced no tensor output")
                    extractEmbeddings(tensor, attentionMask, batch, maxLength)
                }
            } finally {
                inputs.values.forEach(OnnxTensor::close)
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
        require(shape.isNotEmpty() && shape[0].toInt() == batch) { "Unexpected embedding batch ${shape.contentToString()}" }
        return when (shape.size) {
            2 -> {
                val dimension = shape[1].toInt()
                List(batch) { row -> normalize(List(dimension) { values.get(row * dimension + it) }) }
            }
            3 -> {
                require(shape[1].toInt() == sequenceLength) { "Unexpected embedding sequence ${shape.contentToString()}" }
                val dimension = shape[2].toInt()
                List(batch) { row ->
                    val pooled = FloatArray(dimension)
                    var tokens = 0
                    for (token in 0 until sequenceLength) {
                        if (attentionMask[row * sequenceLength + token] == 0L) continue
                        tokens++
                        val offset = (row * sequenceLength + token) * dimension
                        for (index in 0 until dimension) pooled[index] += values.get(offset + index)
                    }
                    require(tokens > 0)
                    normalize(pooled.map { it / tokens })
                }
            }
            else -> error("Unexpected embedding output shape ${shape.contentToString()}")
        }
    }

    private fun normalize(vector: List<Float>): List<Float> {
        val norm = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
        return if (norm == 0f) vector else vector.map { it / norm }
    }

    private fun longTensor(values: LongArray, shape: LongArray): OnnxTensor =
        OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape)
}

/** What is installed (the memory layer's vector model and the LiteRT-LM small-task model), and installs/removals on request from the Memory screen. */
internal class DesktopMemoryLocalModels(
    private val installer: DesktopMemoryModelInstaller,
    private val liteRtInstaller: DesktopLiteRtLmModelInstaller,
    /** Called after the LiteRT-LM model is installed or removed, so a loaded engine is dropped. */
    private val onLiteRtLmChanged: suspend () -> Unit,
    scope: CoroutineScope,
    /** The merged app-integration model, pinned in `LiteRtLmModelCatalog.adapterModel` from the app-integration-v1 release. */
    private val adapterInstaller: DesktopLiteRtLmModelInstaller? = null,
) : MemoryLocalModelManager {
    private val mutableModels = MutableStateFlow(emptyList<MemoryLocalModelStatus>())
    override val models: StateFlow<List<MemoryLocalModelStatus>> = mutableModels.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            refresh()
            installer.removeOutdated()
        }
    }

    // Asked for from the UI: walking the model files and dropping a loaded engine must not run on its thread.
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
 * Desktop memory engines: the vector model with ONNX Runtime as the local engine, and [hosted]
 * (the app's providers) as the hosted engine.
 */
internal class DesktopMemoryEngineProvider(
    private val hosted: HostedMemoryEngineProvider,
    private val installer: DesktopMemoryModelInstaller,
    sessions: DesktopOrtMemorySessionManager,
) : MemoryEngineProvider by hosted {
    private val resolver = InstalledDesktopMemoryArtifactResolver(installer)
    private val embeddingRuntime = DesktopOrtEmbeddingInferenceRuntime(sessions, resolver, DesktopMemoryEmbeddingAdapter(installer))

    /** The vector model is used as soon as it is installed; every other clerk stays programmatic until the keeper picks one. */
    override fun defaultEngine(role: MemoryMicroAgentRole): MemoryEngineKind? =
        MemoryEngineKind.LocalModel.takeIf { role == MemoryEmbeddingModel.ROLE && installer.installed() != null }

    override fun localAgent(role: MemoryMicroAgentRole): MemoryMicroAgent? =
        if (role == MemoryEmbeddingModel.ROLE) EmbeddingAssociationLinkerMicroAgent(MemoryEmbeddingModel.spec, embeddingRuntime) else null
}

package com.hereliesaz.geministrator.memory

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The installed vector model's files. */
class InstalledMemoryModel(val onnxModel: File, val tokenizerDirectory: File)

/**
 * The memory layer's vector model ([MemoryEmbeddingModel]) under [installRoot], on Android and desktop alike. Only [install] downloads:
 * reading what is installed, and inference, never do. A directory without its [INSTALLED_MARKER] is an install that did not finish.
 */
class MemoryModelInstaller(
    private val installRoot: File,
    /** Downloads `url` to `output`, resuming what is there, and fails unless its SHA-256 is `sha256`. */
    private val download: suspend (url: String, output: File, sha256: String) -> Unit,
    /** Unpacks a tar.gz, refusing an entry that would land outside the directory. */
    private val extract: (archive: File, directory: File) -> Unit,
) {
    private val directory = File(installRoot, "${MemoryEmbeddingModel.RELEASE_TAG}/${MemoryEmbeddingModel.ROLE.name.lowercase()}")
    private val mutex = Mutex()

    /** The installed, complete model, or null. */
    fun installed(): InstalledMemoryModel? {
        val marker = File(directory, INSTALLED_MARKER)
        if (!marker.isFile || marker.readText().trim() != MemoryEmbeddingModel.artifact.sha256) return null
        return runCatching { locate(directory) }.getOrNull()
    }

    suspend fun install(): InstalledMemoryModel = mutex.withLock {
        installed()?.let { return@withLock it }
        withContext(Dispatchers.IO) {
            val artifact = MemoryEmbeddingModel.artifact
            val staging = File(installRoot, ".staging/${directory.name}").apply { mkdirs() }
            // Verified parts and .download partials stay in staging on failure, so a retry resumes.
            val archive = File(staging, artifact.assetName)
            download(artifact.downloadUrl, archive, artifact.sha256)
            val extracted = File(staging, "extracted").apply {
                deleteRecursively()
                mkdirs()
            }
            extract(archive, extracted)
            locate(extracted)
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
    suspend fun removeOutdated(): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            val staging = File(installRoot, ".staging")
            val kept = setOf(directory, directory.parentFile, staging, File(staging, directory.name))
            listOf(installRoot, directory.parentFile, staging).forEach { parent ->
                parent.listFiles().orEmpty().filter { it !in kept }.forEach { it.deleteRecursively() }
            }
        }
    }

    suspend fun remove(): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            directory.deleteRecursively()
            File(installRoot, ".staging/${directory.name}").deleteRecursively()
            Unit
        }
    }

    /** The model and its tokenizer (with config.json beside it), either of which may be nested in the archive. */
    private fun locate(root: File): InstalledMemoryModel {
        val files = root.walkTopDown().filter { it.isFile }.toList()
        val onnx = files.firstOrNull { it.name == "model.onnx" }
            ?: files.firstOrNull { it.extension.equals("onnx", ignoreCase = true) }
            ?: error("${MemoryEmbeddingModel.artifact.assetName} has no ONNX model")
        val tokenizer = files.firstOrNull { it.name == "tokenizer.json" }?.parentFile
            ?: error("${MemoryEmbeddingModel.artifact.assetName} has no tokenizer.json")
        return InstalledMemoryModel(onnx, tokenizer)
    }

    private companion object {
        const val INSTALLED_MARKER = ".installed-sha256"
    }
}

/** One model the Memory screen can install and remove. */
class InstallableModel(
    val id: String,
    val eyebrow: String,
    val name: String,
    val isInstalled: () -> Boolean,
    val install: suspend () -> Unit,
    val remove: suspend () -> Unit,
)

/** The vector model as the Memory screen lists it. */
fun MemoryModelInstaller.asInstallable(): InstallableModel = InstallableModel(
    id = MemoryEmbeddingModel.ROLE.name,
    eyebrow = MemoryEmbeddingModel.ROLE.name,
    name = MemoryEmbeddingModel.artifact.assetName,
    isInstalled = { installed() != null },
    install = { install() },
    remove = { remove() },
)

/** What is installed of [installables], and installs and removals on request from the Memory screen. [atStart] runs once, off the UI thread. */
class LocalModels(
    private val installables: List<InstallableModel>,
    scope: CoroutineScope,
    atStart: suspend () -> Unit,
) : MemoryLocalModelManager {
    private val mutableModels = MutableStateFlow(emptyList<MemoryLocalModelStatus>())
    override val models: StateFlow<List<MemoryLocalModelStatus>> = mutableModels.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            refresh()
            atStart()
        }
    }

    // Asked for from the UI: downloading, unpacking and loading take minutes, and on its thread they freeze the app until Android kills it.
    override suspend fun install(id: String): Unit = withContext(Dispatchers.IO) {
        mark(id) { it.copy(installing = true, error = null) }
        val failure = runCatching { installable(id).install() }.exceptionOrNull()
        if (failure is CancellationException) throw failure
        refresh()
        failure?.let { error -> mark(id) { it.copy(error = error.message ?: error::class.simpleName) } }
    }

    override suspend fun remove(id: String): Unit = withContext(Dispatchers.IO) {
        installable(id).remove()
        refresh()
    }

    private fun installable(id: String): InstallableModel = requireNotNull(installables.firstOrNull { it.id == id }) { "Unknown local model $id" }

    private fun refresh() {
        mutableModels.value = installables.map { MemoryLocalModelStatus(id = it.id, eyebrow = it.eyebrow, name = it.name, installed = it.isInstalled()) }
    }

    private fun mark(id: String, change: (MemoryLocalModelStatus) -> MemoryLocalModelStatus) {
        mutableModels.value = mutableModels.value.map { if (it.id == id) change(it) else it }
    }
}

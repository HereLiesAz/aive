package com.hereliesaz.aive

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import android.content.Context
import com.hereliesaz.geministrator.inference.LiteRtLmModelCatalog
import com.hereliesaz.geministrator.inference.LiteRtLmModelSelection
import com.hereliesaz.geministrator.loggingExceptionHandler
import com.hereliesaz.geministrator.memory.AndroidOrtMemorySessionManager
import com.hereliesaz.geministrator.memory.EmbeddingAssociationLinkerMicroAgent
import com.hereliesaz.geministrator.memory.EmbeddingBatch
import com.hereliesaz.geministrator.memory.HostedMemoryGenerativeRuntime
import com.hereliesaz.geministrator.memory.InstallableModel
import com.hereliesaz.geministrator.memory.LocalModels
import com.hereliesaz.geministrator.memory.MemoryComputePreference
import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import com.hereliesaz.geministrator.memory.MemoryEngineKind
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryMicroAgent
import com.hereliesaz.geministrator.memory.MemoryMicroAgentPlatform
import com.hereliesaz.geministrator.memory.MemoryMicroAgentRole
import com.hereliesaz.geministrator.memory.MemoryModelInstaller
import com.hereliesaz.geministrator.memory.MemoryStageEngine
import com.hereliesaz.geministrator.memory.OrtEmbeddingInferenceRuntime
import com.hereliesaz.geministrator.memory.OrtLoraAdapter
import com.hereliesaz.geministrator.memory.androidSqlMemoryBanks
import com.hereliesaz.geministrator.memory.asInstallable
import com.hereliesaz.geministrator.providers.AppIntegrationAdapterSelector
import com.hereliesaz.geministrator.providers.LiteRtLmTextGenerator
import com.hereliesaz.geministrator.providers.OnDeviceTextRuntime
import com.hereliesaz.geministrator.providers.SelectingOnDeviceTextGenerator
import com.hereliesaz.geministrator.providers.lfm.LocalLiteRtLmHost
import com.hereliesaz.geministrator.providers.lfm.LocalLiteRtLmRuntime
import io.ktor.client.HttpClient
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The memory layer's vector model under files/aive/memory. */
private fun memoryModelInstaller(context: Context, httpClient: HttpClient): MemoryModelInstaller {
    val downloader = AndroidResumableFileDownloader(httpClient)
    return MemoryModelInstaller(
        installRoot = File(context.filesDir, "aive/memory"),
        download = { url, output, sha256 -> downloader.downloadVerified(url, output, sha256) },
        extract = ::extractTarGzSafely,
    )
}

/** A LiteRT-LM small-task model as the Memory screen lists it. [onChanged] drops a loaded engine. */
private fun AndroidLiteRtLmModelInstaller.asInstallable(onChanged: suspend () -> Unit) = InstallableModel(
    id = artifact.id,
    eyebrow = "LiteRT-LM",
    name = artifact.displayName,
    isInstalled = { modelFile() != null },
    install = {
        install()
        onChanged()
    },
    remove = {
        onChanged()
        remove()
    },
)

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
    private val installer = memoryModelInstaller(context, httpClient)
    private val sessionManager = AndroidOrtMemorySessionManager(
        computePreference = MemoryComputePreference.AUTO,
        profileDirectory = File(cacheDirectory, "memory-ort-profile"),
    )
    private val embeddingRuntime = OrtEmbeddingInferenceRuntime(sessionManager, installer) { tokenizer, texts ->
        HuggingFaceTokenizer.newInstance(tokenizer.toPath(), EmbeddingBatch.TOKENIZER_OPTIONS).use { all -> texts.map { all.encode(it).ids } }
    }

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
        // Store-installed models run on the same native runtime, each through its own generator (providers/llm LocalLfmModels).
        if (liteRtLmAbiSupported()) {
            LocalLiteRtLmHost.runtime = LocalLiteRtLmRuntime(AndroidLiteRtLmEngineLoader(File(cacheDirectory, "litertlm")), resourceProbe, scope)
        }
    }

    /** Owns the loaded adapter's tensors (tens of MB), so it is closed with this. */
    private val appIntegration = AppIntegrationAdapterSelector<File, OrtLoraAdapter>(
        release = orchestrationInstaller::appIntegrationRelease,
        runtime = AndroidOrchestrationSpecialists.runtimeCapabilities,
        installedAdapter = orchestrationInstaller::installed,
        installedBase = orchestrationInstaller::installed,
        load = { file -> OrtLoraAdapter.load(file) },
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
        localModels = LocalModels(
            installables = listOf(installer.asInstallable()) +
                listOfNotNull(liteRtInstaller, liteRtAdapterInstaller).map { model -> model.asInstallable { liteRtGenerator.release() } },
            scope = scope,
            atStart = installer::removeOutdated,
        ),
    )

    fun attach() = controller.attach()

    /** When the app is left: if processing is left, schedule deep REM's background process (docs/architecture/SLEEP.md); otherwise cancel any. */
    fun scheduleDeepRemIfNeeded() {
        scope.launch { scheduleDeepRem() }
    }

    suspend fun scheduleDeepRem() {
        val schedule = runCatching { controller.pendingSleepWork().schedule() }.getOrNull()
        if (schedule == null) DeepRemScheduler.cancel(context) else DeepRemScheduler.schedule(context, schedule)
    }

    fun detach() = controller.detach()

    override fun close() {
        detach()
        scope.cancel()
        sessionManager.close()
        appIntegration.close()
    }
}

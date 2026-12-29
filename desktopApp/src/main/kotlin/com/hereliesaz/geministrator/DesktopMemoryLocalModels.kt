package com.hereliesaz.geministrator

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import com.hereliesaz.geministrator.memory.DesktopOrtMemorySessionManager
import com.hereliesaz.geministrator.memory.EmbeddingAssociationLinkerMicroAgent
import com.hereliesaz.geministrator.memory.EmbeddingBatch
import com.hereliesaz.geministrator.memory.HostedMemoryEngineProvider
import com.hereliesaz.geministrator.memory.InstallableModel
import com.hereliesaz.geministrator.memory.LocalModels
import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import com.hereliesaz.geministrator.memory.MemoryEngineKind
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryMicroAgent
import com.hereliesaz.geministrator.memory.MemoryMicroAgentRole
import com.hereliesaz.geministrator.memory.MemoryModelInstaller
import com.hereliesaz.geministrator.memory.OrtEmbeddingInferenceRuntime
import com.hereliesaz.geministrator.memory.asInstallable
import io.ktor.client.HttpClient
import java.io.File
import kotlinx.coroutines.CoroutineScope

/** The memory layer's vector model, by default under ~/.aive/models/memory. */
internal fun desktopMemoryModelInstaller(
    httpClient: HttpClient,
    installRoot: File = File(System.getProperty("user.home"), ".aive/models/memory"),
): MemoryModelInstaller {
    val downloader = DesktopResumableFileDownloader(httpClient)
    return MemoryModelInstaller(
        installRoot = installRoot,
        download = { url, output, sha256 -> downloader.downloadVerified(url, output, sha256) },
        extract = ::extractTarGzSafely,
    )
}

/** What the Memory screen lists: the vector model and the LiteRT-LM small-task models. [onLiteRtLmChanged] drops a loaded engine. */
internal fun desktopLocalModels(
    installer: MemoryModelInstaller,
    liteRtLm: List<DesktopLiteRtLmModelInstaller>,
    onLiteRtLmChanged: suspend () -> Unit,
    scope: CoroutineScope,
): LocalModels = LocalModels(
    installables = listOf(installer.asInstallable()) + liteRtLm.map { model ->
        InstallableModel(
            id = model.artifact.id,
            eyebrow = "LiteRT-LM",
            name = model.artifact.displayName,
            isInstalled = { model.modelFile() != null },
            install = {
                model.install()
                onLiteRtLmChanged()
            },
            remove = {
                onLiteRtLmChanged()
                model.remove()
            },
        )
    },
    scope = scope,
    atStart = installer::removeOutdated,
)

/**
 * Desktop memory engines: the vector model with ONNX Runtime as the local engine, and [hosted]
 * (the app's providers) as the hosted engine.
 */
internal class DesktopMemoryEngineProvider(
    private val hosted: HostedMemoryEngineProvider,
    private val installer: MemoryModelInstaller,
    sessions: DesktopOrtMemorySessionManager,
) : MemoryEngineProvider by hosted {
    private val embeddingRuntime = OrtEmbeddingInferenceRuntime(sessions, installer) { tokenizer, texts ->
        HuggingFaceTokenizer.newInstance(tokenizer.toPath(), EmbeddingBatch.TOKENIZER_OPTIONS).use { all -> texts.map { all.encode(it).ids } }
    }

    /** The vector model is used as soon as it is installed; every other clerk stays programmatic until the keeper picks one. */
    override fun defaultEngine(role: MemoryMicroAgentRole): MemoryEngineKind? =
        MemoryEngineKind.LocalModel.takeIf { role == MemoryEmbeddingModel.ROLE && installer.installed() != null }

    override fun localAgent(role: MemoryMicroAgentRole): MemoryMicroAgent? =
        if (role == MemoryEmbeddingModel.ROLE) EmbeddingAssociationLinkerMicroAgent(MemoryEmbeddingModel.spec, embeddingRuntime) else null
}

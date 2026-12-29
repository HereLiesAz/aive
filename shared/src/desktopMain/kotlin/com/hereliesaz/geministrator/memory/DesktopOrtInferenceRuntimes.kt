package com.hereliesaz.geministrator.memory

import ai.onnxruntime.OrtSession
import com.hereliesaz.geministrator.vector.HeldWhileUsed
import java.io.File
import java.util.concurrent.ConcurrentHashMap

interface DesktopOrtArtifactResolver {
    suspend fun isAvailable(artifact: MemoryMicroAgentArtifact): Boolean
    suspend fun resolvePath(artifact: MemoryMicroAgentArtifact): String
}

class DesktopFileOrtArtifactResolver(
    private val paths: Map<String, String>,
) : DesktopOrtArtifactResolver {
    override suspend fun isAvailable(artifact: MemoryMicroAgentArtifact): Boolean =
        paths[artifact.artifactId]?.let(::File)?.isFile == true

    override suspend fun resolvePath(artifact: MemoryMicroAgentArtifact): String =
        paths[artifact.artifactId]
            ?.takeIf { File(it).isFile }
            ?: error("No local ONNX artifact for ${artifact.artifactId}")
}

fun interface DesktopOrtEmbeddingModelAdapter {
    suspend fun embed(session: OrtSession, request: MemoryEmbeddingInferenceRequest): List<List<Float>>
}

class DesktopOrtEmbeddingInferenceRuntime(
    private val sessionManager: DesktopOrtMemorySessionManager,
    private val artifactResolver: DesktopOrtArtifactResolver,
    private val modelAdapter: DesktopOrtEmbeddingModelAdapter,
    private val providerOptions: (MemoryMicroAgentModelSpec) -> Map<String, String> = { emptyMap() },
) : MemoryEmbeddingInferenceRuntime {
    override val platform: MemoryMicroAgentPlatform get() = sessionManager.platform
    override val capabilityDetector: HardwareCapabilityDetector get() = sessionManager.capabilityDetector
    override val computePreference: MemoryComputePreference get() = sessionManager.computePreference
    private val reports = ConcurrentHashMap<String, MemoryExecutionReport>()

    /** The model is in RAM only while something is being embedded. */
    private val loaded = HeldWhileUsed { sessionManager.unload(MemoryInferenceWorkload.Embedding) }

    override suspend fun isAvailable(
        model: MemoryMicroAgentModelSpec,
        artifact: MemoryMicroAgentArtifact,
    ): Boolean = artifact.platform == runCatching { platform }.getOrNull() &&
        artifact.backend == MemoryInferenceBackend.OnnxRuntimeJvm &&
        artifactResolver.isAvailable(artifact) &&
        capabilityDetector.discover().any(MemoryComputeDevice::available)

    override suspend fun whileLoaded(work: suspend () -> Unit) = loaded.use(work)

    override suspend fun embed(request: MemoryEmbeddingInferenceRequest): MemoryEmbeddingInferenceResult = loaded.use { embedLoaded(request) }

    private suspend fun embedLoaded(request: MemoryEmbeddingInferenceRequest): MemoryEmbeddingInferenceResult {
        require(request.artifact.platform == platform)
        val path = artifactResolver.resolvePath(request.artifact)
        val prepared = sessionManager.sessionFor(path, request.model, providerOptions(request.model))
        val vectors = com.hereliesaz.geministrator.scheduling.ComputeScheduler.shared.run(prepared.selection.device.deviceType.lane()) {
            modelAdapter.embed(prepared.session, request)
        }
        val report = prepared.captureExecutionProfile()
        reports[request.model.modelId] = report
        return MemoryEmbeddingInferenceResult(vectors = vectors, execution = report)
    }

    override suspend fun executionReport(modelId: String): MemoryExecutionReport? = reports[modelId]
}

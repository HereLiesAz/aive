package com.hereliesaz.geministrator.memory

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.hereliesaz.geministrator.scheduling.ComputeScheduler
import com.hereliesaz.geministrator.vector.HeldWhileUsed
import java.io.File
import java.nio.LongBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * The memory layer's vector model, as [installer] put it on disk, run by ONNX Runtime on both Android and desktop: one L2-normalized vector
 * for each whole text, however long ([EmbeddingBatch]). [tokenize] gives each text's token ids by the tokenizer in the directory it is
 * handed; it must be told [EmbeddingBatch.TOKENIZER_OPTIONS].
 */
class OrtEmbeddingInferenceRuntime(
    private val sessionManager: OrtMemorySessionManager,
    private val installer: MemoryModelInstaller,
    private val tokenize: (tokenizerDirectory: File, texts: List<String>) -> List<LongArray>,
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
        artifact.backend == sessionManager.backend &&
        installer.installed() != null &&
        capabilityDetector.discover().any(MemoryComputeDevice::available)

    override suspend fun whileLoaded(work: suspend () -> Unit) = loaded.use(work)

    override suspend fun embed(request: MemoryEmbeddingInferenceRequest): MemoryEmbeddingInferenceResult = loaded.use { embedLoaded(request) }

    private suspend fun embedLoaded(request: MemoryEmbeddingInferenceRequest): MemoryEmbeddingInferenceResult {
        require(request.artifact.platform == platform)
        val files = installer.installed() ?: error("The local model for ${request.artifact.artifactId} is not installed")
        val prepared = sessionManager.sessionFor(files.onnxModel.absolutePath, request.model)
        val vectors = ComputeScheduler.shared.run(prepared.selection.device.deviceType.lane()) {
            embed(prepared.session, EmbeddingBatch(tokenize(files.tokenizerDirectory, request.texts)))
        }
        val report = prepared.captureExecutionProfile()
        reports[request.model.modelId] = report
        return MemoryEmbeddingInferenceResult(vectors = vectors, execution = report)
    }

    private fun embed(session: OrtSession, batch: EmbeddingBatch): List<List<Float>> {
        val environment = OrtEnvironment.getEnvironment()
        val inputs = linkedMapOf<String, OnnxTensor>()
        try {
            session.inputInfo.keys.forEach { name ->
                inputs[name] = OnnxTensor.createTensor(environment, LongBuffer.wrap(batch.input(name)), batch.shape)
            }
            session.run(inputs).use { output ->
                val tensor = (
                    output.get("sentence_embedding").orElse(null)
                        ?: output.get("last_hidden_state").orElse(null)
                        ?: output.iterator().asSequence().map { it.value }.filterIsInstance<OnnxTensor>().firstOrNull()
                    ) as? OnnxTensor ?: error("Embedding model produced no tensor output")
                val buffer = tensor.floatBuffer ?: error("Embedding output cannot be represented as floats")
                return batch.vectors(FloatArray(buffer.remaining()).also { buffer.get(it) }, tensor.info.shape)
            }
        } finally {
            inputs.values.forEach(OnnxTensor::close)
        }
    }

    override suspend fun executionReport(modelId: String): MemoryExecutionReport? = reports[modelId]
}

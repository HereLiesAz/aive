package com.hereliesaz.geministrator.memory

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File

class DesktopOrtHardwareCapabilityDetector(
    environment: OrtEnvironment = OrtEnvironment.getEnvironment(),
) : OrtHardwareCapabilityDetector(environment) {
    override fun providerType(backend: String): MemoryComputeDeviceType {
        val name = backend.lowercase()
        return when {
            "qnn" in name || "nnapi" in name || "npu" in name || "vitis" in name -> MemoryComputeDeviceType.NPU
            "cuda" in name || "tensorrt" in name || "rocm" in name || "migrafx" in name ||
                "directml" in name || "dml" in name || "webgpu" in name || "coreml" in name -> MemoryComputeDeviceType.GPU
            else -> MemoryComputeDeviceType.CPU
        }
    }
}

/** The desktop's model sessions: a model's first run is profiled in the temp directory. */
class DesktopOrtMemorySessionManager(
    computePreference: MemoryComputePreference = MemoryComputePreference.AUTO,
    capabilityDetector: OrtHardwareCapabilityDetector = DesktopOrtHardwareCapabilityDetector(),
    providerLibraries: Map<String, String> = emptyMap(),
) : OrtMemorySessionManager(computePreference, capabilityDetector, providerLibraries) {
    /** Resolved on first use, so an unsupported OS fails that use rather than constructing the manager. */
    override val platform: MemoryMicroAgentPlatform by lazy { currentDesktopPlatform() }
    override val backend = MemoryInferenceBackend.OnnxRuntimeJvm
    override val profileDirectory: File get() = File(System.getProperty("java.io.tmpdir"))

    override fun addProvider(
        options: OrtSession.SessionOptions,
        device: MemoryComputeDevice,
        providerOptions: Map<String, String>,
    ) {
        val backend = device.backend.lowercase()
        val id = device.deviceId ?: 0
        when {
            "cuda" in backend -> options.addCUDA(id)
            "tensorrt" in backend -> options.addTensorrt(id)
            "directml" in backend || "dml" in backend -> options.addDirectML(id)
            "coreml" in backend -> options.addCoreML(providerOptions)
            "webgpu" in backend -> options.addWebGPU(providerOptions)
            "qnn" in backend -> options.addQnn(providerOptions)
            "rocm" in backend -> options.addROCM(id)
            else -> error("ORT provider ${device.backend} cannot be configured by this runtime")
        }
    }
}

private fun currentDesktopPlatform(): MemoryMicroAgentPlatform {
    val os = System.getProperty("os.name").lowercase()
    return when {
        "win" in os -> MemoryMicroAgentPlatform.Windows
        "mac" in os || "darwin" in os -> MemoryMicroAgentPlatform.MacOS
        "linux" in os -> MemoryMicroAgentPlatform.Linux
        else -> error("Unsupported desktop platform: $os")
    }
}

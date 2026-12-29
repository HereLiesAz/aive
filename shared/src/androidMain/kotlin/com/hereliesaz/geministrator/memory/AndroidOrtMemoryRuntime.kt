package com.hereliesaz.geministrator.memory

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.os.Build
import java.io.File
import java.util.EnumSet

/** Android ORT discovery. NNAPI is considered only on API levels where it exists. */
class AndroidOrtHardwareCapabilityDetector(
    environment: OrtEnvironment = OrtEnvironment.getEnvironment(),
) : OrtHardwareCapabilityDetector(environment) {
    override fun supports(backend: String): Boolean = "nnapi" !in backend.lowercase() || Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1

    override fun systemMetadata(): Map<String, String> = mapOf("androidApi" to Build.VERSION.SDK_INT.toString())

    override fun providerType(backend: String): MemoryComputeDeviceType {
        val name = backend.lowercase()
        return when {
            "qnn" in name || "nnapi" in name || "npu" in name -> MemoryComputeDeviceType.NPU
            "webgpu" in name || "vulkan" in name || "gpu" in name -> MemoryComputeDeviceType.GPU
            else -> MemoryComputeDeviceType.CPU
        }
    }
}

/** Android's model sessions. Pass app cacheDir as [profileDirectory] to enable post-run provider profiling. */
class AndroidOrtMemorySessionManager(
    computePreference: MemoryComputePreference = MemoryComputePreference.AUTO,
    capabilityDetector: OrtHardwareCapabilityDetector = AndroidOrtHardwareCapabilityDetector(),
    override val profileDirectory: File? = null,
    providerLibraries: Map<String, String> = emptyMap(),
) : OrtMemorySessionManager(computePreference, capabilityDetector, providerLibraries) {
    override val platform = MemoryMicroAgentPlatform.Android
    override val backend = MemoryInferenceBackend.OnnxRuntimeAndroid

    init {
        profileDirectory?.mkdirs()
    }

    override fun addProvider(
        options: OrtSession.SessionOptions,
        device: MemoryComputeDevice,
        providerOptions: Map<String, String>,
    ) {
        val backend = device.backend.lowercase()
        when {
            "nnapi" in backend -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) options.addNnapi(EnumSet.of(NNAPIFlags.CPU_DISABLED))
                else options.addNnapi()
            }
            "qnn" in backend -> options.addQnn(providerOptions)
            "webgpu" in backend -> options.addWebGPU(providerOptions)
            else -> error("ORT provider ${device.backend} cannot be configured by the Android runtime")
        }
    }
}

package com.hereliesaz.geministrator.providers

import kotlinx.coroutines.CancellationException

/**
 * The on-device generator the small-task provider uses: the first ready runtime in preference order
 * (LiteRT-LM before ONNX Runtime), with the device's thermal hold applied to every runtime. A
 * runtime that cannot serve a call ([OnDeviceRuntimeUnavailableException]) hands it to the next one;
 * a refusal, timeout or cancellation does not.
 */
class SelectingOnDeviceTextGenerator(
    private val candidates: List<Candidate>,
    private val resources: OnDeviceResourceProbe,
) : OnDeviceTextGenerator, OnDeviceTextRuntimeSource {
    class Candidate(val runtime: OnDeviceTextRuntime, val generator: OnDeviceTextGenerator)

    private fun readyCandidates(): List<Candidate> =
        candidates.filter { runCatching { it.generator.isReady() }.getOrDefault(false) }

    override fun activeRuntime(): OnDeviceTextRuntime? = readyCandidates().firstOrNull()?.runtime

    override fun activePrefixStats(): PromptPrefixStats? =
        readyCandidates().firstOrNull()?.let { runCatching { it.generator.prefixStats() }.getOrNull() }

    override fun activeAdapterNote(): String? =
        readyCandidates().firstOrNull()?.let { (it.generator as? OnDeviceAdapterNoteSource)?.adapterNote() }

    /** Ready while a model is installed and the device is not hot, so routing skips a hot device. */
    override fun isReady(): Boolean =
        OnDeviceResourceGate.thermalHold(resources.snapshot()) == null && readyCandidates().isNotEmpty()

    /** The heat hold, else the hold of the runtime that would run: a refusal never moves the work to the next one. */
    override fun holdReason(): String? =
        OnDeviceResourceGate.thermalHold(resources.snapshot()) ?: readyCandidates().firstOrNull()?.generator?.holdReason()

    override suspend fun generate(system: String, user: String, maxNewTokens: Int): OnDeviceTextGeneration {
        OnDeviceResourceGate.thermalHold(resources.snapshot())?.let { throw OnDeviceGenerationDeclined(it) }
        var unavailable: OnDeviceRuntimeUnavailableException? = null
        for (candidate in readyCandidates()) {
            try {
                return candidate.generator.generate(system, user, maxNewTokens)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (skipped: OnDeviceRuntimeUnavailableException) {
                unavailable = skipped
            }
        }
        throw unavailable ?: IllegalStateException("The on-device model is not installed")
    }

    override suspend fun generate(
        system: String,
        stablePrefix: String,
        dynamic: String,
        maxNewTokens: Int,
    ): OnDeviceTextGeneration {
        OnDeviceResourceGate.thermalHold(resources.snapshot())?.let { throw OnDeviceGenerationDeclined(it) }
        var unavailable: OnDeviceRuntimeUnavailableException? = null
        for (candidate in readyCandidates()) {
            try {
                return candidate.generator.generate(system, stablePrefix, dynamic, maxNewTokens)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (skipped: OnDeviceRuntimeUnavailableException) {
                unavailable = skipped
            }
        }
        throw unavailable ?: IllegalStateException("The on-device model is not installed")
    }

    companion object {
        /** The first runtime of [preference] that is in [ready], or null. */
        fun choose(preference: List<OnDeviceTextRuntime>, ready: Set<OnDeviceTextRuntime>): OnDeviceTextRuntime? =
            preference.firstOrNull { it in ready }
    }
}

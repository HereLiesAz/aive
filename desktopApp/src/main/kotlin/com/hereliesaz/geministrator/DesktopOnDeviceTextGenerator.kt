package com.hereliesaz.geministrator

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.hereliesaz.geministrator.memory.DesktopOrtMemorySessionManager
import com.hereliesaz.geministrator.memory.MemoryMicroAgentModelSpec
import com.hereliesaz.geministrator.memory.OrtLoraAdapter
import com.hereliesaz.geministrator.providers.AppIntegrationAdapterSelector
import com.hereliesaz.geministrator.providers.OnDeviceAdapterNoteSource
import com.hereliesaz.geministrator.providers.OnDeviceRuntimeUnavailableException
import com.hereliesaz.geministrator.providers.OnDeviceTextGeneration
import com.hereliesaz.geministrator.providers.OrtPrefixBackend
import com.hereliesaz.geministrator.providers.OrtPrefixReuse
import com.hereliesaz.geministrator.providers.OrtPrimedHead
import com.hereliesaz.geministrator.providers.PromptPrefixStats
import com.hereliesaz.geministrator.providers.PromptPrefixSwitch
import com.hereliesaz.geministrator.providers.QwenChatPrompt
import com.hereliesaz.geministrator.providers.OnDeviceTextGenerator
import java.io.File
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Small text tasks on desktop, on the released app-integration adapter and the shared base it was trained on, both installed
 * from Settings, Local orchestration. It runs on that base with the adapter's LoRA tensors, read by the same loader the
 * orchestration specialists use ([OrtLoraAdapter]). Nothing is downloaded here. If either is missing, the adapter is
 * unreadable, was built for another base or lacks inputs the graph needs, this runtime is not available: the next one in
 * line does the task, and [adapterNote] says why.
 */
internal class DesktopOnDeviceTextGenerator(
    private val sessions: DesktopOrtMemorySessionManager,
    private val generator: DesktopOrtCausalGenerator = DesktopOrtCausalGenerator(),
    /** The released app-integration adapter's selection. */
    private val appIntegration: AppIntegrationAdapterSelector<File, OrtLoraAdapter>,
) : OnDeviceTextGenerator, OnDeviceAdapterNoteSource {
    override fun isReady(): Boolean = appIntegration.available()

    override fun adapterNote(): String? = appIntegration.adapterNote()

    /** Where one generation runs: the session, the tokenizer directory, and the adapter tensors. */
    private class Target(
        val session: OrtSession,
        val tokenizerRoot: File,
        val modelKey: String,
        /** The released adapter's tensors, owned by the selector. */
        val adapterTensors: Map<String, OnnxTensor>,
    )

    /** The released adapter on its shared base, or null when it cannot run (the reason is in [adapterNote]). */
    private suspend fun adapterTarget(): Target? {
        val selector = appIntegration
        val chosen = selector.select()
        if (chosen !is AppIntegrationAdapterSelector.Selection.Adapter) return null
        val model = File(chosen.baseRoot, "model.onnx")
        val base = chosen.plan.base
        val prepared = try {
            sessions.sessionFor(
                model.absolutePath,
                MemoryMicroAgentModelSpec(modelId = base.logicalArtifactId, quantization = base.precision),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            selector.reject(
                chosen.plan.adapter,
                "The app-integration adapter's base model did not load (${failure.message ?: failure::class.simpleName}), " +
                    "so it is not used.",
            )
            return null
        }
        val missing = adapterInputNames(prepared.session) - chosen.adapter.tensors.keys
        if (missing.isNotEmpty()) {
            selector.reject(
                chosen.plan.adapter,
                "The app-integration adapter lacks ${missing.size} input(s) the base model needs, so it is not used.",
            )
            return null
        }
        return Target(prepared.session, chosen.baseRoot, chosen.cacheKey(model.absolutePath), chosen.adapter.tensors)
    }

    /** What one generation works on; the held head outlives it, so the backend reads it only during a call. */
    private class Call(
        val session: OrtSession,
        val tokenizer: HuggingFaceTokenizer,
        val tokenizerRoot: File,
        val extraInputs: Map<String, OnnxTensor>,
        val modelKey: String,
    )

    @Volatile
    private var call: Call? = null

    private fun current(): Call = checkNotNull(call) { "No generation is running" }

    private fun generation(call: Call, text: String, inputTokens: Long): OnDeviceTextGeneration =
        OnDeviceTextGeneration(
            text = text,
            inputTokens = inputTokens,
            outputTokens = call.tokenizer.encode(text).ids.size.toLong(),
        )

    private inner class HeldPrefix(private val held: DesktopOrtHeldHead) : OrtPrimedHead {
        override fun generate(tail: String, maxNewTokens: Int): OnDeviceTextGeneration {
            val c = current()
            val text = generator.generate(
                session = c.session,
                tokenizer = c.tokenizer,
                modelRoot = c.tokenizerRoot,
                prompt = tail,
                maxNewTokens = maxNewTokens,
                writingLabel = "Writing",
                extraInputs = c.extraInputs,
                heldHead = held,
            ).trim()
            return generation(c, text, held.length + c.tokenizer.encode(tail).ids.size.toLong())
        }

        override fun close() = held.close()
    }

    private val backend = object : OrtPrefixBackend {
        override fun encode(text: String): LongArray = current().tokenizer.encode(text).ids

        override fun prime(head: String): OrtPrimedHead {
            val c = current()
            return HeldPrefix(generator.prime(c.session, c.tokenizer, c.tokenizerRoot, head, c.extraInputs))
        }

        override fun generateWhole(prompt: String, maxNewTokens: Int): OnDeviceTextGeneration {
            val c = current()
            val text = generator.generate(
                session = c.session,
                tokenizer = c.tokenizer,
                modelRoot = c.tokenizerRoot,
                prompt = prompt,
                maxNewTokens = maxNewTokens,
                writingLabel = "Writing",
                extraInputs = c.extraInputs,
            ).trim()
            return generation(c, text, c.tokenizer.encode(prompt).ids.size.toLong())
        }
    }

    private val callLock = Mutex()
    private val reuse = OrtPrefixReuse(backend, adapterId = { call?.modelKey }, switch = PromptPrefixSwitch())

    override fun prefixStats(): PromptPrefixStats = reuse.stats()

    override suspend fun generate(system: String, user: String, maxNewTokens: Int): OnDeviceTextGeneration =
        generate(system, "", user, maxNewTokens)

    override suspend fun generate(
        system: String,
        stablePrefix: String,
        dynamic: String,
        maxNewTokens: Int,
    ): OnDeviceTextGeneration = withContext(Dispatchers.Default) {
        val split = QwenChatPrompt.formatSplit(system, stablePrefix, dynamic)
        callLock.withLock {
            val target = adapterTarget()
                ?: throw OnDeviceRuntimeUnavailableException(adapterNote() ?: "The app-integration adapter is not installed")
            HuggingFaceTokenizer.newInstance(target.tokenizerRoot.toPath()).use { tokenizer ->
                try {
                    call = Call(
                        target.session,
                        tokenizer,
                        target.tokenizerRoot,
                        target.adapterTensors,
                        target.modelKey,
                    )
                    if (stablePrefix.isEmpty()) {
                        backend.generateWhole(split.head + split.tail, maxNewTokens)
                    } else {
                        reuse.generate(split.head, split.tail, maxNewTokens)
                    }
                } finally {
                    call = null
                }
            }
        }
    }

    /** The base graph's LoRA inputs: every float input the generation loop does not feed itself. */
    private fun adapterInputNames(session: OrtSession): Set<String> =
        session.inputInfo.filter { (name, node) ->
            name !in GENERATOR_INPUTS && !name.startsWith("past_key_values.") &&
                (node.info as? TensorInfo)?.type == OnnxJavaType.FLOAT
        }.keys

    private companion object {
        val GENERATOR_INPUTS = setOf("input_ids", "attention_mask", "position_ids", "cache_position", "use_cache_branch")
    }
}

/** The Qwen chat template the local instruct models were trained on. */
internal fun onDeviceChatPrompt(system: String, user: String): String = buildString {
    append("<|im_start|>system\n").append(system).append("<|im_end|>\n")
    append("<|im_start|>user\n").append(user).append("<|im_end|>\n")
    append("<|im_start|>assistant\n")
}
